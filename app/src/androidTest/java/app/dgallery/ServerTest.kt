package app.dgallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.JsonReader
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test

class ServerTest {
    private val tools = InstrumentationRegistry.getInstrumentation()
    private val ctx = tools.targetContext
    private val url = "https://nas.test"

    private fun phone(key: String, name: String, date: Long, size: Long = 100, bucket: String = "Camera") =
        Media(key, Uri.EMPTY, name, false, date, "7", bucket, 10, 10, size, 0, "image/jpeg", modified = 5)
    private fun nas(id: Long, name: String, date: Long, trashed: Long = 0, size: Long = 100, album: String = "Camera") =
        Item(id, "h$id", name, false, date, album, 10, 10, size, 0, "image/jpeg", false, trashed)
    private fun link(id: Long, modified: Long = 5) = Link(100, modified, "h$id", "")

    @Test fun everyPhotoOnce() {
        val phone = listOf(phone("i1", "a.jpg", 50), phone("i2", "b.jpg", 40), phone("i3", "c.jpg", 30, bucket = "camera"))
        val items = listOf(nas(1, "a.jpg", 55), nas(2, "vecchia.jpg", 45), nas(3, "b.jpg", 40), nas(4, "z.jpg", 10, trashed = 99))
        val (all, bin) = Server.merge(phone, emptyList(), mapOf("i1" to link(1)), items, url)
        // i1 è la stessa del NAS; i2 non è ancora stata letta ma somiglia alla 3, quindi non si mostra doppia.
        assertEquals(listOf("i1", "s2", "i2", "i3"), all.map { it.key })
        assertEquals("Solo il contenuto dice che è al sicuro", listOf(1L, 2L, 0L, 0L), all.map { it.server })
        assertEquals("La data è quella del server", 55L, all[0].date)
        assertEquals("Un album solo", 1, MediaStoreRepo.albums(all).size)
        assertEquals("$url/api/media/2/thumb?v=h2", all[1].tile.toString())
        assertEquals(listOf("s4"), bin.map { it.key })
        assertEquals(99 + 30 * 86_400_000L, bin[0].expires)
    }

    @Test fun changedFileIsNotTheOneOnTheServer() {
        val edited = phone("i1", "a.jpg", 50).copy(modified = 6)
        assertEquals(0L, Server.merge(listOf(edited), emptyList(), mapOf("i1" to link(1)), listOf(nas(1, "a.jpg", 50)), url).first[0].server)
        // Se sparisce dal telefono, resta quella del NAS.
        assertEquals(listOf("s1"), Server.merge(emptyList(), emptyList(), emptyMap(), listOf(nas(1, "a.jpg", 50)), url).first.map { it.key })
        // Nel cestino di tutti e due compare una volta.
        val bin = Server.merge(emptyList(), listOf(phone("i1", "a.jpg", 50)), mapOf("i1" to link(1)), listOf(nas(1, "a.jpg", 50, trashed = 9)), url).second
        assertEquals(listOf("i1" to 1L), bin.map { it.key to it.server })
    }

    @Test fun backupPicksWhatIsMissing() {
        val phone = listOf(phone("i1", "a.jpg", 1), phone("i2", "b.jpg", 2), phone("i3", "c.jpg", 3, bucket = "WhatsApp Images"),
            phone("i4", "d.jpg", 4), phone("i5", "e.jpg", 5), phone("i6", "f.jpg", 6, size = 777, bucket = "Altro"))
        val links = mapOf("i1" to link(1), "i2" to link(2, modified = 1), "i4" to link(9), "i5" to link(8).copy(state = Link.ERASED))
        val items = listOf(nas(1, "a.jpg", 1), nas(6, "F.jpg", 6, size = 777))
        val todo = Backup.todo(phone, links, items) { it.bucket == "Camera" }
        // Cambiata, sparita dal server, e una che sembra già lì. Non quella eliminata dal NAS né la cartella non scelta.
        assertEquals(listOf("i2", "i4", "i6"), todo.map { it.key })
        assertEquals("Tutte le cartelle", listOf("i2", "i3", "i4", "i6"), Backup.todo(phone, links, items) { true }.map { it.key })
    }

    @Test fun libraryArrivesInPieces() {
        Store(ctx, null).use { store ->
            fun apply(json: String) = store.apply(JsonReader(json.reader())) { folder, free, _, _ -> assertEquals("/DATA/x" to 5L, folder to free) }
            fun item(id: Int, name: String) = """{"id":$id,"hash":"h$id","name":"$name","video":false,"date":1721296419000,"album":"Mare","width":1,"height":2,"size":3,"duration":0,"mime":"image/jpeg","favorite":true,"trashedAt":0,"text":"scritto in $name","nuovo":[1,{}]}"""
            val tail = ""","scanning":false,"folder":"/DATA/x","free":5}"""
            assertTrue(apply("""{"revision":"e-2","reset":true,"items":[${item(1, "a")},${item(2, "b")}],"gone":[]$tail"""))
            assertEquals(listOf("a", "b"), store.items().map { it.name })
            assertTrue(apply("""{"revision":"e-4","reset":false,"items":[${item(2, "c")}],"gone":[1]$tail"""))
            assertEquals(listOf("c" to "scritto in c"), store.items().map { it.name to it.text })
            assertFalse(apply("""{"revision":"e-4","reset":false,"items":[],"gone":[]$tail"""))
            assertEquals("e-4", store.revision)
            // Una risposta interrotta non lascia la libreria a metà.
            assertThrows(Exception::class.java) { apply("""{"revision":"e-9","reset":true,"items":[${item(5, "z")}""") }
            assertEquals("e-4", store.revision)
            store.heart(2, true); store.hearted(2, false)
            assertEquals(mapOf(2L to true), store.hearts())
        }
    }

    @Test fun screenshotsByNameFolderOrServer() {
        assertTrue(MediaStoreRepo.looksLikeScreenshot("Screenshot_20260101.png", "Altro"))
        assertTrue(MediaStoreRepo.looksLikeScreenshot("1.png", "Screenshots"))
        assertFalse(MediaStoreRepo.looksLikeScreenshot("IMG_1.jpg", "Camera"))
        val merged = Server.merge(listOf(phone("i1", "a.jpg", 50)), emptyList(), mapOf("i1" to link(1)), listOf(nas(1, "a.jpg", 50).copy(screenshot = true), nas(2, "b.jpg", 40)), url).first
        assertEquals("Quello che dice il server vale anche per la copia del telefono", listOf(true, false), merged.map { it.screenshot })
    }

    @Test fun olderLibraryIsKeptAndAskedAgain() {
        val file = java.io.File(ctx.cacheDir, "vecchio.db")
        android.database.sqlite.SQLiteDatabase.deleteDatabase(file)
        try {
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                db.execSQL("CREATE TABLE item(id INTEGER PRIMARY KEY, hash TEXT NOT NULL, name TEXT NOT NULL, video INTEGER NOT NULL, date INTEGER NOT NULL, album TEXT NOT NULL, " +
                    "width INTEGER NOT NULL, height INTEGER NOT NULL, size INTEGER NOT NULL, duration INTEGER NOT NULL, mime TEXT NOT NULL, favorite INTEGER NOT NULL, trashedAt INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE meta(name TEXT PRIMARY KEY, value TEXT NOT NULL)")
                db.execSQL("INSERT INTO item VALUES(1, 'h1', 'a', 0, 5, 'Mare', 1, 2, 3, 0, 'image/jpeg', 1, 0)")
                db.execSQL("INSERT INTO meta VALUES('revision', 'e-2')")
                db.version = 1
            }
            Store(ctx, file.path).use { store ->
                assertEquals(listOf("a"), store.items().map { it.name })
                assertNull(store.revision)
            }
            // Dalla 4.5.0 manca solo il testo.
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                db.execSQL("ALTER TABLE item RENAME COLUMN text TO vecchio")
                db.execSQL("INSERT INTO meta VALUES('revision', 'e-3')")
                db.version = 2
            }
            Store(ctx, file.path).use { store ->
                assertEquals(listOf("a" to ""), store.items().map { it.name to it.text })
                assertNull(store.revision)
            }
        } finally { android.database.sqlite.SQLiteDatabase.deleteDatabase(file) }
    }

    @Test fun facesFollowThePhotoToTheNas() {
        val box = android.graphics.RectF(10f, 10f, 60f, 60f)
        val photo = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        FaceStore(ctx, null).use { faces ->
            val people = faces.groups(false); val animals = faces.groups(true)
            listOf("i1", "i2").forEach { faces.save(it, photo, listOf(Found(false, box, floatArrayOf(1f, 0f))), people, animals) }
            faces.rekey(listOf("i1" to "s7", "i9" to "s9"))
            assertEquals(setOf("s7", "i2"), faces.subjects().single().keys)
            assertEquals(setOf("s7", "i2"), faces.scanned())
        }
    }

    @Test fun addresses() {
        assertEquals("https://casaos.tail1234.ts.net:10000", Server.normalizeUrl(" casaos.tail1234.ts.net:10000/ "))
        assertEquals("http://192.168.1.5:8098", Server.normalizeUrl("http://192.168.1.5:8098"))
    }

    /**
     * Giro completo con un server vero, quello di PWA/server avviato sul computer:
     * -e server http://10.0.2.2:8099 -e invite casa. Senza argomenti si salta.
     */
    @Test fun phoneToNasAndBack() {
        val arguments = InstrumentationRegistry.getArguments()
        val address = arguments.getString("server")
        assumeNotNull(address)
        val server = Server.get(ctx)
        val resolver = ctx.contentResolver
        fun insert(name: String, color: Int): Uri {
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put("_display_name", name); put("mime_type", "image/jpeg"); put("relative_path", "DCIM/Camera")
            })!!
            resolver.openOutputStream(uri)!!.use { out -> Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888).apply {
                eraseColor(color)
                android.graphics.Canvas(this).apply {
                    drawRect(50f, 100f, 550f, 300f, android.graphics.Paint().apply { this.color = android.graphics.Color.WHITE })
                    drawText("Codice 4471", 90f, 225f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 70f })
                }
            }.compress(Bitmap.CompressFormat.JPEG, 90, out) }
            return uri
        }
        val stamp = System.currentTimeMillis()
        val uris = listOf(insert("prova-$stamp-a.jpg", stamp.toInt() or 0xFF000000.toInt()), insert("prova-$stamp-b.jpg", (stamp / 7).toInt() or 0xFF000000.toInt()))
        fun mine() = MediaStoreRepo.load(ctx, true, true).filter { it.uri in uris }
        try {
            runBlocking {
                server.connect(address!!, "prova$stamp", "provaprova", arguments.getString("invite"))
                val (a, b) = mine().sortedBy { it.name }
                assertTrue("Prima del backup nulla è al sicuro", Backup.safe(ctx, listOf(a, b)).isEmpty())
                Backup.run(ctx)
                assertNull(server.problem, server.problem)
                assertEquals(setOf(a.key, b.key), Backup.safe(ctx, listOf(a, b)).map { it.key }.toSet())
                val merged = { Server.merge(mine(), emptyList(), server.store.links(), server.store.items(), server.config!!.url).first }
                assertEquals("Sul telefono e sul NAS: una volta sola", 0, merged().count { it.remote && it.name.startsWith("prova-$stamp") })

                // Cosa c'è scritto lo legge il server, un po' alla volta: poi si trova anche da qui.
                kotlinx.coroutines.withTimeout(60_000) {
                    while (merged().count { it.name.startsWith("prova-$stamp") && it.text == "Codice 4471" } < 2) { kotlinx.coroutines.delay(500); server.sync() }
                }

                // Chi si riconosce qui lo sanno tutti i dispositivi.
                val face = Seen(false, "", floatArrayOf(.2f, .2f, .3f, .3f), FloatArray(128) { if (it == 3) 1f else 0f })
                val ids = merged().filter { it.name.startsWith("prova-$stamp") }.map { it.server }
                assertTrue(server.people()!!.subjects.isEmpty())
                server.teach(ids.map { it to listOf(face) })
                server.sync()
                val someone = server.people()!!.subjects.single()
                assertEquals(ids.toSet(), someone.items.toSet())
                assertTrue(server.people()!!.looked.containsAll(ids))
                assertArrayEquals(FloatArray(128) { if (it == 3) 2f else 0f }, someone.sum, 1e-6f)
                assertEquals(someone.id, server.rename(someone.id, "Anna"))
                assertEquals("Anna", server.people()!!.subjects.single().name)
                server.clearFaces()
                assertTrue(server.people()!!.run { subjects.isEmpty() && looked.isEmpty() })

                // Tolta dal telefono, si vede ancora dal NAS e si riscarica identica.
                val bytes = resolver.openInputStream(a.uri)!!.use { it.readBytes() }
                assertEquals(1, resolver.delete(a.uri, null, null))
                val far = merged().single { it.name == a.name }
                assertTrue(far.remote)
                val out = java.io.ByteArrayOutputStream()
                server.download(far, out)
                assertArrayEquals(bytes, out.toByteArray())

                // Eliminata dal NAS mentre sul telefono c'è ancora: non è più al sicuro, e il backup non la rimanda.
                val id = merged().single { it.name == b.name }.server
                server.act("/api/trash", listOf(id))
                assertTrue(Backup.safe(ctx, listOf(b)).isEmpty())
                server.act("/api/erase", listOf(id))
                Backup.run(ctx)
                assertEquals(0L, merged().single { it.name == b.name }.server)
                // Finché non lo si chiede apposta.
                Backup.run(ctx, listOf(b))
                assertEquals(listOf(b.key), Backup.safe(ctx, listOf(b)).map { it.key })
            }
        } finally {
            uris.forEach { runCatching { resolver.delete(it, null, null) } } // una non c’è già più
            runBlocking { server.disconnect() }
        }
    }
}
