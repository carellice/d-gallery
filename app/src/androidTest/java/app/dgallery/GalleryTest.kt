package app.dgallery

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class GalleryTest {
    @get:Rule val compose = createComposeRule()

    private val photo = Media("i1", Uri.EMPTY, "Sole", false, 1704196800000L, "1",
        "Viaggi", 1000, 1000, 100, 0, "image/jpeg")
    private val video = photo.copy(key = "v1", video = true, name = "Mare", duration = 71000, mime = "video/mp4")
    private val old = photo.copy(key = "i2", date = photo.date - 86400000L, bucket = "Camera")
    private val list = listOf(photo, video, old)

    @Test fun guideCanBeSkippedOrCompleted() {
        var finished = false
        compose.setContent { Guide { finished = true } }
        compose.onNodeWithText("Salta").performClick()
        compose.runOnIdle { assertTrue(finished); finished = false }
        compose.onNodeWithText("Avanti").performClick()
        compose.onNodeWithText("Un tocco per aprire").assertIsDisplayed()
        compose.onNodeWithContentDescription("Indietro").performClick()
        compose.onNodeWithText("Ogni giorno, una storia").assertIsDisplayed()
        repeat(2) { compose.onNodeWithText("Avanti").performClick() }
        compose.onNodeWithText("Inizia").performClick()
        compose.runOnIdle { assertTrue(finished) }
    }

    @Test fun daysAndFilters() {
        assertEquals(listOf(2, 1), timeline(list, null, "", 0).sections.map { it.count })
        assertEquals(listOf(video), timeline(list, null, "viAGGi", 2).list)
        assertEquals(listOf(old), timeline(list, setOf("i2"), "gennaio", 1).list)
        assertTrue(timeline(list, null, "mare", 1).sections.isEmpty())
        val receipt = photo.copy(key = "i4", text = "PANIFICIO ROSSI Totale 13,30")
        assertEquals("Anche ciò che c'è scritto", listOf(receipt), timeline(list + receipt, null, " rossi totale", 0).list)
        assertEquals("1:11", MediaStoreRepo.duration(video.duration))
    }

    @Test fun dateHandleMovesToOlderDays() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val days = (0..60).map { photo.copy(key = "d$it", date = photo.date - it * 86400000L) }
        compose.setContent {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            val hub = androidx.compose.runtime.remember { Hub(context, scope).apply { gallery = days } }
            Timeline(hub, Route())
        }
        val first = MediaStoreRepo.dayLabel(photo.date)
        compose.waitUntil(5000) { compose.onAllNodesWithText(first).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Scorri per data").performTouchInput {
            swipe(center, center.copy(y = center.y + height * 6f), 500)
        }
        compose.onNodeWithText(first).assertDoesNotExist()
    }

    /** In Album chi entra scorrendo è già al suo posto, senza aspettare una dissolvenza. */
    @Test fun scrolledFacesAreAlreadyThere() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val face = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.asImageBitmap()
        val people = (1L..40).map { Group(Subject(it, false, "Volto $it", face, emptySet()), Album("${Subject.PREFIX}$it", "Volto $it", list)) }
        compose.setContent {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            Folders(androidx.compose.runtime.remember { Hub(context, scope).apply { groups = people } })
        }
        compose.onNodeWithText("Volto 1").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.onNode(hasScrollToIndexAction() and hasAnyChild(hasText("Volto 1"))).performScrollToIndex(29)
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        val shot = compose.onNodeWithText("Volto 30").captureToImage().asAndroidBitmap()
        assertEquals(Color.RED, shot.getPixel(shot.width / 2, shot.height / 4))
    }

    @Test fun doubleTapAndDismiss() {
        var closed = false
        compose.setContent { Photo(photo, true, {}, {}, { closed = true }) }
        compose.onNode(hasStateDescription("Intera")).performTouchInput { doubleClick() }
        compose.onNode(hasStateDescription("Ingrandita")).performTouchInput { doubleClick() }
        compose.onNode(hasStateDescription("Intera")).performTouchInput { swipeDown() }
        compose.runOnIdle { assertTrue(closed) }
    }
}
