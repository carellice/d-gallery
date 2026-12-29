package app.dgallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File

class VaultTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(ctx.cacheDir, "protetti-prova").apply { deleteRecursively() }
    private val stamp = System.currentTimeMillis()
    private val made = ArrayList<Uri>()
    private var now = 1_000_000L
    private val safe = PhoneSafe(ctx, dir) { now }

    /** Colori a caso: i suoi byte non si trovano da nessun'altra parte. */
    private fun photo(name: String): Media {
        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put("_display_name", "$name-$stamp.jpg"); put("mime_type", "image/jpeg"); put("relative_path", "DCIM/Camera")
        })!!
        made += uri
        val noise = java.util.Random(uri.hashCode().toLong())
        ctx.contentResolver.openOutputStream(uri)!!.use { Bitmap.createBitmap(IntArray(300 * 200) { noise.nextInt() or (0xFF shl 24) }, 300, 200, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return MediaStoreRepo.load(ctx, true, true).single { it.uri == uri }
    }
    private fun bytes(uri: Uri) = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
    private fun refused(message: String, run: suspend () -> Unit) {
        val e = assertThrows(VaultException::class.java) { runBlocking { run() } }
        assertTrue(e.message, message in e.message!!)
    }

    @After fun clean() {
        made.forEach { runCatching { ctx.contentResolver.delete(it, null, null) } }
        dir.deleteRecursively()
    }

    @Test fun onlyThePinOpensThePhone() = runBlocking {
        listOf("12345" to "da 6 a 12", "1234567" to "facile", "000000" to "facile", "987654" to "facile", "12a456" to "da 6 a 12").forEach { (pin, why) -> refused(why) { safe.create(pin) } }
        safe.create("271828")
        assertTrue(PhoneSafe(ctx, dir).set)
        val m = photo("segreta")
        val original = bytes(m.uri)
        val inside = HashSet<String>()
        safe.add(listOf(m, m), inside) {}
        assertEquals("La stessa foto entra una volta sola", 1, safe.items().size)
        assertEquals(inside, safe.holds(inside + "altro"))

        // Sul disco non c'è niente di leggibile, nemmeno il nome.
        val piece = original.copyOfRange(original.size / 2, original.size / 2 + 24)
        dir.listFiles()!!.forEach { f ->
            val text = f.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(f.name, piece.toString(Charsets.ISO_8859_1) in text || m.name in text || "271828" in text || inside.first() in text)
        }

        // Da aperta si legge da qualunque punto, e la miniatura c'è.
        val item = safe.items().single()
        assertEquals(m.name to m.date, item.name to item.date)
        val open = safe.serve(item.uri)
        ParcelFileDescriptor.AutoCloseInputStream(safe.serve(item.uri)).use { assertArrayEquals(original, it.readBytes()) }
        for (at in listOf(0, 1, 15, 16, 4097, original.size - 3)) {
            val part = ByteArray(minOf(5000, original.size - at))
            var got = 0
            while (got < part.size) got += android.system.Os.pread(open.fileDescriptor, part, got, part.size - got, at.toLong() + got).also { assertTrue(it > 0) }
            assertArrayEquals("da $at", original.copyOfRange(at, at + part.size), part)
        }
        ParcelFileDescriptor.AutoCloseInputStream(safe.serve(item.tile)).use { assertNotNull(android.graphics.BitmapFactory.decodeStream(it)) }

        // Da chiusa no, nemmeno con un file che era già aperto.
        open.close()
        val late = safe.serve(item.uri)
        val secret = safe.secret()
        safe.close()
        assertThrows(java.io.FileNotFoundException::class.java) { safe.serve(item.uri) }
        assertThrows(android.system.ErrnoException::class.java) { android.system.Os.pread(late.fileDescriptor, ByteArray(100), 0, 100, 0) }
        late.close()
        refused("chiusa") { safe.items() }
        safe.open(secret)
        assertEquals(1, safe.items().size)

        // Cambiato il PIN, quello di prima non vale più.
        safe.changePin("271828", "314159")
        safe.close()
        refused("sbagliato") { safe.open("271828") }
        safe.open("314159")

        // Torna in galleria identica, e da qui sparisce.
        ctx.contentResolver.delete(m.uri, null, null)
        val before = MediaStoreRepo.load(ctx, true, true).map { it.uri }.toSet()
        safe.restore(safe.items())
        val back = MediaStoreRepo.load(ctx, true, true).single { it.uri !in before }
        made += back.uri
        assertArrayEquals(original, bytes(back.uri))
        assertEquals("Camera" to m.name, back.bucket to back.name)
        assertEquals(0, safe.items().size)
        assertEquals(listOf("chiave.json"), dir.list()!!.toList())

        safe.destroy("")
        assertFalse(dir.exists() || safe.set)
    }

    @Test fun wrongPinsHaveToWait() = runBlocking {
        val start = System.nanoTime()
        safe.create("271828")
        println("PIN: ${(System.nanoTime() - start) / 1_000_000} ms")
        safe.close()
        repeat(5) { refused("sbagliato") { safe.open("111222") } }
        refused("30 secondi") { safe.open("271828") }
        now += 20_000
        refused("10 secondi") { PhoneSafe(ctx, dir) { now }.open("271828") }
        // Riavviando il telefono l'attesa ricomincia, ma poi finisce.
        now = 5_000
        refused("30 secondi") { safe.open("271828") }
        now += 31_000
        refused("sbagliato") { safe.open("111222") }
        refused("60 secondi") { safe.open("271828") }
        now += 61_000
        safe.open("271828")
        safe.close()
        refused("sbagliato") { safe.open("111222") }
        safe.open("271828")
    }

    @Test fun halfFinishedCopiesDisappear() = runBlocking {
        safe.create("271828")
        safe.add(listOf(photo("buona")), HashSet()) {}
        listOf("7.foto", "7.mini", "8.foto.part").forEach { File(dir, it).writeText("a metà") }
        safe.open("271828")
        assertEquals(1, safe.items().size)
        assertEquals(4, dir.list()!!.size)
    }

    @Test fun protectedPhotosLeaveNoFaces() {
        val box = android.graphics.RectF(10f, 10f, 60f, 60f)
        val photo = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        FaceStore(ctx, null).use { faces ->
            val people = faces.groups(false); val animals = faces.groups(true)
            fun see(key: String, vector: FloatArray) = faces.save(key, photo, listOf(Found(false, box, vector)), people, animals)
            see("i1", floatArrayOf(1f, 0f)); see("i2", floatArrayOf(1f, 0f)); see("i3", floatArrayOf(0f, 1f))
            val both = faces.subjects(all = true).single { it.keys.size == 2 }
            assertEquals("Chi c'era solo lì non resta", setOf(both.id), faces.forget(listOf("i1", "i3")))
            assertEquals(listOf(both.id), faces.subjects(all = true).map { it.id })
            assertEquals(setOf("i2"), faces.scanned())
            assertEquals("i2", faces.where(both.id).single().first)
            faces.portrait(both.id, null, null)
            assertNull(faces.subjects(all = true).single().cover)
            faces.portrait(both.id, photo, faces.where(both.id).single().second)
            assertNotNull(faces.subjects(all = true).single().cover)
        }
    }

    /** Con un server vero, come ServerTest: -e server http://10.0.2.2:8099 -e invite casa. */
    @Test fun phoneToTheProtectedNas() {
        val arguments = InstrumentationRegistry.getArguments()
        val address = arguments.getString("server")
        assumeNotNull(address)
        val server = Server.get(ctx)
        val nas = NasSafe(ctx, server)
        val (a, b) = listOf(photo("sul-nas"), photo("solo-qui"))
        val bytes = listOf(a, b).associate { it.name to bytes(it.uri) }
        try {
            runBlocking {
                server.connect(address!!, "prot$stamp", "provaprova", arguments.getString("invite"))
                Backup.run(ctx, listOf(a))
                assertEquals(false, server.vault)
                nas.create("271828")
                server.sync()
                assertEquals(true, server.vault)
                val known = server.store.items().single()
                val url = server.config!!.url
                // Le sue immagini sono nella cache: devono sparire.
                val cache = coil3.SingletonImageLoader.get(ctx).diskCache!!
                val tile = Server.media(known, url).tile
                coil3.SingletonImageLoader.get(ctx).execute(coil3.request.ImageRequest.Builder(ctx).data(tile).build())
                assertNotNull(cache.openSnapshot("$tile")?.also { it.close() })

                val inside = HashSet<String>()
                nas.add(listOf(a.copy(server = known.id), b), inside) {}
                assertEquals(setOf(Backup.print(ctx, a), Backup.print(ctx, b)), inside)
                server.sync()
                assertTrue(server.store.items().isEmpty())
                assertNull(cache.openSnapshot("$tile"))
                val links = server.store.links()
                assertEquals("Le copie sul telefono si nascondono da sole", listOf(Link.PROTECTED, Link.PROTECTED), listOf(a, b).map { links[it.key]!!.state })
                Backup.run(ctx)
                assertTrue("Il backup non le rimanda", server.store.items().none { it.name == a.name || it.name == b.name })

                val items = nas.items()
                assertEquals(bytes.keys, items.map { it.name }.toSet())
                items.forEach { m ->
                    assertTrue(m.remote && m.protected)
                    assertArrayEquals(bytes[m.name], server.stream(m.uri, null).inputStream.use { it.readBytes() })
                    val shown = coil3.SingletonImageLoader.get(ctx).execute(coil3.request.ImageRequest.Builder(ctx).data(m.tile).build())
                    assertTrue("$shown", shown is coil3.request.SuccessResult)
                    assertNull("Mai in chiaro sul telefono", cache.openSnapshot("${m.tile}"))
                }
                // Con l'impronta di questo telefono.
                val secret = nas.secret()
                nas.close()
                assertEquals(423, server.stream(items[0].uri, null).responseCode)
                assertEquals(423, assertThrows(ServerException::class.java) { runBlocking { nas.items() } }.status)
                assertEquals(403, assertThrows(ServerException::class.java) { runBlocking { nas.open("111222") } }.status)
                nas.open(secret)
                nas.restore(items.filter { it.name == a.name })
                server.sync()
                // Il backup di prima ha mandato anche le altre foto della fotocamera.
                assertEquals(1, server.store.items().count { it.name == a.name })
                assertEquals("Torna anche la copia sul telefono", "", server.store.links()[a.key]!!.state)
                nas.erase(nas.items())
                assertTrue(nas.items().isEmpty())
                nas.destroy("provaprova")
                assertEquals(false, server.vault)
            }
        } finally { runBlocking { server.disconnect() } }
    }
}
