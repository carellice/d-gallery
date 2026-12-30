package app.dgallery

import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class WordsTest {
    @get:Rule val compose = createComposeRule()
    private val tools = InstrumentationRegistry.getInstrumentation()

    private fun sign(tilt: Float) = Bitmap.createBitmap(1200, 1200, Bitmap.Config.ARGB_8888).also {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 90f }
        Canvas(it).apply {
            drawColor(Color.WHITE)
            rotate(tilt, 600f, 600f)
            drawText("Farmacia Città", 200f, 500f, paint)
            drawText("aperta 24 ore", 200f, 650f, paint)
        }
    }

    @Test fun readsStraightAndTilted() {
        for (tilt in listOf(0f, 12f, 90f, 180f, 270f)) {
            val start = System.nanoTime()
            val words = words(sign(tilt))
            Log.i("WordsTest", "$tilt: ${words.text()} in ${(System.nanoTime() - start) / 1_000_000} ms")
            assertEquals("Inclinata di $tilt", "Farmacia Città\naperta 24 ore", words.text())
            assertEquals("Città\naperta", words.text(1..2))
            // Il centro della prima parola, ruotato con la scritta.
            val at = floatArrayOf(380f, 470f).also { android.graphics.Matrix().apply { setRotate(tilt, 600f, 600f) }.mapPoints(it) }
            val size = androidx.compose.ui.geometry.Size(1200f, 1200f)
            assertEquals(0f, words[0].distance(Offset(at[0], at[1]), size), 0f)
            assertTrue(words[3].distance(Offset(at[0], at[1]), size) > 50f)
        }
    }

    @Test fun noTextWhereThereIsNone() {
        for (name in listOf("cat0", "coffee0", "hopper0")) {
            val photo = tools.context.assets.open("soggetti/$name.jpg").use { BitmapFactory.decodeStream(it)!! }
            assertEquals(name, "", words(photo).text())
        }
    }

    /** Il testo letto resta finché il file non cambia. Chi arriva dalla 4.5.0 tiene i luoghi già trovati. */
    @Test fun textIsKeptForTheSearch() {
        val file = java.io.File(tools.targetContext.cacheDir, "vecchie-foto.db")
        android.database.sqlite.SQLiteDatabase.deleteDatabase(file)
        try {
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                db.execSQL("CREATE TABLE fact(media TEXT PRIMARY KEY, size INTEGER NOT NULL, modified INTEGER NOT NULL, place TEXT, look TEXT, quality REAL NOT NULL DEFAULT 0)")
                db.execSQL("INSERT INTO fact VALUES('i1', 100, 5, 'Roma', 'aa', 1)")
                db.version = 1
            }
            val photo = Media("i1", Uri.EMPTY, "Cartello", false, 0, "1", "Prova", 1000, 1000, 100, 0, "image/jpeg", modified = 5)
            Facts(tools.targetContext, file.path).use { facts ->
                assertEquals(Fact(100, 5, "Roma", "aa", 1f, null), facts.all()["i1"])
                facts.text(photo, "Farmacia Città")
                assertEquals(Fact(100, 5, "Roma", "aa", 1f, "Farmacia Città"), facts.all()["i1"])
                facts.place(photo.copy(modified = 6), "")
                assertNull(facts.all()["i1"]!!.text)
            }
        } finally { android.database.sqlite.SQLiteDatabase.deleteDatabase(file) }
    }

    /** Il lettore del testo non ha modo di mandare statistiche. */
    @Test fun nothingLeavesThePhone() {
        val exit = ComponentName(tools.targetContext, "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery")
        assertThrows(PackageManager.NameNotFoundException::class.java) { tools.targetContext.packageManager.getServiceInfo(exit, 0) }
    }

    /** Sul testo si sceglie, fuori la foto si comporta come sempre. */
    @Test fun dragChoosesWords() {
        // Due righe da due parole, nella metà alta di una foto quadrata.
        fun word(text: String, after: String, x: Float, y: Float) =
            Word(text, after, listOf(Offset(x, y), Offset(x + .3f, y), Offset(x + .3f, y + .1f), Offset(x, y + .1f)))
        val list = listOf(word("uno", " ", .1f, .1f), word("due", "\n", .6f, .1f), word("tre", " ", .1f, .3f), word("quattro", "\n", .6f, .3f))
        val photo = Media("i1", Uri.EMPTY, "Cartello", false, 0, "1", "Prova", 1000, 1000, 100, 0, "image/jpeg")
        var chosen by mutableStateOf<IntRange?>(null)
        var closed = false
        var taps = 0
        compose.setContent { Photo(photo, true, { taps++ }, {}, { closed = true }, words = list, chosen = chosen) { chosen = it } }
        fun TouchInjectionScope.at(x: Float, y: Float) = minOf(width, height).let { Offset((width - it) / 2f + it * x, (height - it) / 2f + it * y) }
        val view = compose.onNode(hasStateDescription("Intera"))
        view.performTouchInput { click(at(.7f, .15f)) }
        compose.runOnIdle { assertEquals(1..1, chosen) }
        view.performTouchInput { swipe(at(.7f, .35f), at(.7f, .15f)) }
        compose.runOnIdle { assertEquals("due\ntre quattro", list.text(chosen)) }
        view.performTouchInput { swipe(at(.2f, .15f), at(.2f, 1f)) }
        compose.runOnIdle { assertEquals("Trascinare sul testo non chiude", 0..2, chosen); assertFalse(closed) }
        view.performTouchInput { click(at(.5f, .8f)) }
        compose.mainClock.advanceTimeBy(1000)
        compose.runOnIdle { assertNull("Un tocco fuori toglie la scelta", chosen); assertEquals(0, taps) }
        view.performTouchInput { click(at(.5f, .8f)) }
        compose.mainClock.advanceTimeBy(1000)
        compose.runOnIdle { assertEquals("Senza scelta è un tocco sulla foto", 1, taps) }
        view.performTouchInput { swipe(at(.5f, .6f), at(.5f, 1f)) }
        compose.runOnIdle { assertTrue(closed) }
        view.performTouchInput { pinch(at(.2f, .15f), at(.1f, .05f), at(.7f, .35f), at(.95f, .6f)) }
        compose.onNode(hasStateDescription("Ingrandita")).assertExists()
        compose.runOnIdle { assertNull("Due dita ingrandiscono e non scelgono", chosen) }
    }
}
