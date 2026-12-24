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

    @Test fun trashCountsDaysLeft() {
        val day = 86_400_000L
        assertEquals(30, MediaStoreRepo.daysLeft(30 * day, 0))
        assertEquals(1, MediaStoreRepo.daysLeft(1, 0))
        assertEquals(0, MediaStoreRepo.daysLeft(0, day))
    }
}
