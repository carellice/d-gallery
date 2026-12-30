package app.dgallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** Foto di prova di pubblico dominio: Eileen Collins (NASA), Grace Hopper (US Navy) e il gatto Chelsea, dritte e ruotate. */
class FacesTest {
    private val tools = InstrumentationRegistry.getInstrumentation()
    private fun photo(name: String): Bitmap = tools.context.assets.open("soggetti/$name.jpg").use { BitmapFactory.decodeStream(it)!! }

    @Test fun groupsSameSubjects() {
        val names = listOf("astro0", "astro2", "hopper0", "cat0", "cat2", "coffee0")
        FaceStore(tools.targetContext, null).use { store ->
            val people = store.groups(false); val animals = store.groups(true)
            Detector(tools.targetContext).use { detector ->
                names.forEach { name ->
                    val photo = photo(name)
                    val start = System.nanoTime()
                    val found = detector.find(photo)
                    Log.i("FacesTest", "$name: ${found.map { "${if (it.animal) "animale" else "volto"} ${it.box}" }} in ${(System.nanoTime() - start) / 1_000_000} ms")
                    assertEquals(name, if (name == "coffee0") 0 else 1, found.size)
                    if (found.isNotEmpty()) assertEquals(name, name.startsWith("cat"), found[0].animal)
                    store.save(name, photo, found, people, animals)
                }
            }
            assertEquals(names.toSet(), store.scanned())
            // Hopper compare una volta sola: resta nascosta finché non ha un nome.
            val groups = store.subjects()
            assertEquals(setOf("astro0", "astro2"), groups.single { !it.animal }.keys)
            assertEquals(setOf("cat0", "cat2"), groups.single { it.animal }.keys)
            assertNotNull(groups[0].cover)

            store.clear()
            assertTrue(store.subjects().isEmpty() && store.scanned().isEmpty())
        }
    }

    @Test fun sameNameMerges() {
        val a = floatArrayOf(1f, 0f); val b = floatArrayOf(0f, 1f)
        val box = android.graphics.RectF(10f, 10f, 60f, 60f)
        val photo = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        FaceStore(tools.targetContext, null).use { store ->
            val people = store.groups(false); val animals = store.groups(true)
            store.save("i1", photo, listOf(Found(false, box, a), Found(false, box, a)), people, animals)
            assertEquals("Nella stessa foto sono due persone", 2, people.let { g -> listOfNotNull(g.nearest(a, emptySet()), g.nearest(a, setOf(g.nearest(a, emptySet())!!))).toSet().size })
            store.save("i2", photo, listOf(Found(false, box, a), Found(false, box, b)), people, animals)
            store.save("i3", photo, listOf(Found(false, box, b)), people, animals)
            val (first, second) = store.subjects()
            assertEquals(first.id, store.rename(first.id, "Anna"))
            assertEquals(first.id, store.rename(second.id, "anna"))
            assertEquals(setOf("i1", "i2", "i3"), store.subjects().single().keys)
        }
    }

    /** Un volto dato a chi non è: va a quello giusto, che se è già nella foto prende il suo posto. */
    @Test fun wrongFacesMove() {
        val a = floatArrayOf(1f, 0f); val b = floatArrayOf(0f, 1f)
        val left = android.graphics.RectF(10f, 10f, 30f, 30f); val right = android.graphics.RectF(50f, 10f, 70f, 30f)
        val photo = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        FaceStore(tools.targetContext, null).use { store ->
            val people = store.groups(false); val animals = store.groups(true)
            store.save("i1", photo, listOf(Found(false, right, b), Found(false, left, a)), people, animals)
            store.save("i2", photo, listOf(Found(false, left, a), Found(true, right, a)), people, animals)
            fun names(media: String) = store.spotted(media).map { it.name }
            val (anna, bice) = store.spotted("i1").map { it.id }
            store.rename(anna, "Anna"); store.rename(bice, "Bice")
            assertEquals("Da sinistra a destra", listOf("Anna", "Bice"), names("i1"))
            assertArrayEquals(floatArrayOf(.125f, .125f, .25f, .25f), store.spotted("i1")[0].box, 1e-6f)

            // Tutte e due nella foto: si scambiano, e a tutte e due serve un altro ritratto.
            assertEquals(bice to setOf(anna, bice), store.move(store.spotted("i1")[0].row, bice, ""))
            assertEquals(listOf("Bice", "Anna"), names("i1"))
            // Per nome: chi ce l'ha già. Bice ha il suo ritratto, Anna ne perde uno.
            assertEquals(bice to setOf(anna), store.move(store.spotted("i2")[0].row, null, "bice"))
            assertEquals(listOf("Bice", ""), names("i2"))
            assertEquals("È già suo", bice to emptySet<Long>(), store.move(store.spotted("i2")[0].row, null, "Bice"))
            // Nessuno con quel nome: qualcuno di nuovo. Chi resta senza foto sparisce. Un animale resta un animale.
            val (carla, redo) = store.move(store.spotted("i1")[1].row, null, "Carla")!!
            assertEquals(setOf(carla), redo)
            assertEquals(setOf("Bice", "Carla", ""), store.subjects(all = true).mapTo(HashSet()) { it.name })
            val pet = store.spotted("i2")[1]
            store.move(pet.row, null, "Carla")
            assertEquals(2, store.subjects().count { it.name == "Carla" })
            assertTrue(store.spotted("i2")[1].animal)
            assertNull(store.move(999, bice, ""))
        }
    }

    /** Dalla versione 1 i volti non hanno il riquadro: rivedendo la foto lo prendono, e restano di chi erano. */
    @Test fun oldFacesKeepTheirOwner() {
        val file = java.io.File(tools.targetContext.cacheDir, "volti-prova.db").apply { delete() }
        val a = floatArrayOf(1f, 0f)
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE scanned(media TEXT PRIMARY KEY)")
            db.execSQL("CREATE TABLE subject(id INTEGER PRIMARY KEY AUTOINCREMENT, animal INTEGER NOT NULL, name TEXT NOT NULL DEFAULT '', cover BLOB NOT NULL)")
            db.execSQL("CREATE TABLE face(media TEXT NOT NULL, subject INTEGER NOT NULL, vector BLOB NOT NULL)")
            db.execSQL("CREATE INDEX face_subject ON face(subject)")
            db.execSQL("INSERT INTO scanned VALUES('i1'), ('i2')")
            db.execSQL("INSERT INTO subject(animal, name, cover) VALUES(0, 'Anna', x'00')")
            db.execSQL("INSERT INTO face VALUES('i1', 1, ?)", arrayOf(java.nio.ByteBuffer.allocate(8).putFloat(1f).putFloat(0f).array()))
            db.version = 1
        }
        FaceStore(tools.targetContext, file.path).use { store ->
            assertEquals("Si riguarda solo dove c'erano volti", setOf("i2"), store.scanned())
            assertEquals("Anna", store.subjects().single().name)
            assertTrue(store.seen("i1").isEmpty())
            val photo = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888)
            store.save("i1", photo, listOf(Found(false, android.graphics.RectF(50f, -5f, 75f, 25f), a)), store.groups(false), store.groups(true))
            val face = store.seen("i1").single()
            assertEquals("Anna", face.name)
            assertArrayEquals(floatArrayOf(.5f, 0f, .25f, .5f), face.box, 1e-6f)
        }
        file.delete()
    }

    /** I gruppi del server e quelli del telefono: stesso nome, o stesso aspetto se uno dei due non ha nome. */
    @Test fun matchesTheServer() {
        val sum = { n: Int -> FloatArray(3) { if (it == n) 2f else 0f } }
        val known = People.parse(org.json.JSONObject().put("revision", "4").put("looked", org.json.JSONArray(listOf(7, 8))).put("subjects", org.json.JSONArray(
            listOf(Triple(1, "Anna", 0), Triple(2, "", 1)).map { (id, name, n) -> org.json.JSONObject().put("id", id).put("animal", false).put("name", name)
                .put("cover", 7).put("items", org.json.JSONArray(listOf(7, 8))).put("sum", People.pack(sum(n))) })).toString())
        assertEquals(setOf(7L, 8L), known.looked)
        assertArrayEquals(sum(0), known.subjects[0].sum, 0f)
        val groups = known.groups(false)
        val mine = { name: String, n: Int -> known.match(Subject(9, false, name, null, emptySet()), sum(n), groups)?.id }
        assertEquals(1L, mine("", 0))
        assertEquals("Il nome vale più dell'aspetto", 1L, mine("anna", 1))
        assertEquals("Due nomi diversi sono due persone", null, mine("Bice", 0))
        assertEquals(2L, mine("Bice", 1))
        assertEquals(null, mine("", 2))
        assertEquals("Un animale non è una persona", null, known.match(Subject(9, true, "Anna", null, emptySet()), sum(0), known.groups(true))?.id)
    }

    @Test fun namesPlaces() {
        val places = Places(tools.targetContext)
        assertEquals("Roma", places.at(41.8902, 12.4922))
        assertEquals("Saturnia (GR)", places.at(42.6480, 11.5120))
        assertEquals("Parigi (Francia)", places.at(48.8584, 2.2945))
        assertEquals("Città del Vaticano", places.at(41.9022, 12.4533))
        assertEquals("", places.at(0.0, 0.0))
        assertEquals("", places.at(30.0, -40.0))
        assertEquals(41.8902 to 12.4922, Places.iso6709("+41.8902+012.4922/"))
        assertEquals(-33.8 to 151.2, Places.iso6709("-33.8+151.2+10.0/"))
        assertNull(Places.iso6709(""))
    }

    /** Le stesse regole provate in PWA/server/test/server.test.ts. */
    @Test fun groupsSimilarPhotos() {
        val a = "0123456789abcdef0f1e2d3c4b5a6978808080"; val b = "fedcba9876543210f0e1d2c3b4a59687808080"
        fun flip(look: String, bits: Int): String {
            var n = java.math.BigInteger(look.take(32), 16)
            for (i in 0 until bits) n = n.flipBit(i * 37 % 128)
            return n.toString(16).padStart(32, '0') + look.drop(32)
        }
        fun shot(id: Int, look: String, minute: Long, quality: Float = 1f, w: Int = 4000, h: Int = 3000, video: Boolean = false) =
            Media("i$id", android.net.Uri.EMPTY, "$id", video, minute * 60_000, "", "", w, h, 5, 0, "", look = look, quality = quality)
        fun ids(vararg items: Media, favorites: Set<String> = emptySet()) = Similar.groups(items.toList(), favorites).map { g -> g.map { it.name.toInt() } }
        assertEquals(listOf(listOf(2, 1, 4)), ids(shot(1, a, 0), shot(2, flip(a, 20), 1, 3f), shot(3, b, 2), shot(4, flip(a, 5), 3)))
        assertEquals(listOf(listOf(1, 2)), ids(shot(1, a, 0), shot(2, a, 1, 3f), favorites = setOf("i1")))
        assertTrue(ids(shot(1, a, 0), shot(2, flip(a, 20), 60)).isEmpty())
        assertEquals("Una copia ha qualsiasi data", listOf(listOf(1, 2)), ids(shot(1, a, 0), shot(2, flip(a, 5), 9999, .4f, 1200, 1600)))
        assertTrue("Un ritaglio non è una copia", ids(shot(1, a, 0), shot(2, a, 9999, w = 3000)).isEmpty())
        assertTrue("Colori diversi", ids(shot(1, a, 0), shot(2, a.take(32) + "ff8080", 9999)).isEmpty())
        assertTrue(ids(shot(1, a, 0), shot(2, "", 0), shot(3, "", 0), shot(4, a, 0, video = true)).isEmpty())
        assertEquals(listOf(listOf(3, 4), listOf(1, 2)), ids(*listOf(0, 20, 40, 60).mapIndexed { i, bits -> shot(i + 1, flip(a, bits), i.toLong()) }.toTypedArray()))
    }

    /** L'impronta calcolata qui e quella del server (PWA/server/src/look.ts, sulla stessa foto) sono la stessa foto. */
    @Test fun looksLikeOnTheServer() {
        val photo = photo("cat0")
        val (look, quality) = Similar.look(photo, photo.width * photo.height / 1e6)
        val server = "abeba325649630682350baac6904a508946f57"
        val different = (0 until 32).sumOf { (look[it].digitToInt(16) xor server[it].digitToInt(16)).countOneBits() }
        assertTrue("$look: $different bit", different <= 2)
        assertEquals(7.35f, quality, .3f)
        val blurred = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(photo, photo.width / 4, photo.height / 4, true), photo.width, photo.height, true)
        assertTrue("Sfocata vale meno", Similar.look(blurred, photo.width * photo.height / 1e6).second < quality / 2)
    }

    @Test fun trashCountsDaysLeft() {
        val day = 86_400_000L
        assertEquals(30, MediaStoreRepo.daysLeft(30 * day, 0))
        assertEquals(1, MediaStoreRepo.daysLeft(1, 0))
        assertEquals(0, MediaStoreRepo.daysLeft(0, day))
    }
}
