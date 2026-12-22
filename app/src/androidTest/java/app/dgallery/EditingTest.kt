package app.dgallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.geometry.Rect
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class EditingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ctx = instrumentation.targetContext

    private fun media(file: File, video: Boolean) = Media("test", Uri.fromFile(file), file.name, video,
        0, "test", "Test", 320, 240, file.length(), 3000, if (video) "video/mp4" else "image/png")

    @Test fun rotatedPhotoIsCroppedAfterRotation() {
        val file = File.createTempFile("original", ".png", ctx.cacheDir)
        try {
            file.outputStream().use { Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, it) }
            val original = file.readBytes()
            val uri = runBlocking { exportCopy(ctx, media(file, false), Edit(1, Rect(0f,0f,.5f,1f))) }
            try {
                val image = ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
                assertEquals(120, image.width)
                assertEquals(320, image.height)
                assertArrayEquals(original, file.readBytes())
            } finally { ctx.contentResolver.delete(uri, null, null) }
        } finally { file.delete() }
    }

    @Test fun slideRangeAndVideoExport() {
        val file = File.createTempFile("original", ".mp4", ctx.cacheDir)
        try {
            val original = instrumentation.context.assets.open("sample.mp4").use { it.readBytes() }
            file.writeBytes(original)
            val item = media(file, true)
            val response = SlideContent(ctx, Slides("Test", listOf(item))).stream(item, "bytes=40-99")
            assertEquals(206, response.statusCode)
            assertArrayEquals(original.copyOfRange(40,100), response.data.use { it.readBytes() })
            val uri = runBlocking { withTimeout(60000) {
                exportCopy(ctx, item, Edit(1, Rect(0f,.25f,1f,.75f), true, 500, 2000))
            } }
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(ctx, uri)
                val image = reader.getFrameAtTime(0)!!
                assertEquals(240, image.width)
                assertEquals(160, image.height)
                assertNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                assertTrue("duration = $duration", duration in 1350..1650)
                assertArrayEquals(original, file.readBytes())
            } finally {
                reader.release()
                ctx.contentResolver.delete(uri, null, null)
            }
        } finally { file.delete() }
    }
}
