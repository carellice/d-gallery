package app.dgallery

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.geometry.Rect
import androidx.exifinterface.media.ExifInterface
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.*
import kotlinx.coroutines.*
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

internal val whole = Rect(0f, 0f, 1f, 1f)
internal data class Edit(val turns: Int = 0, val crop: Rect = whole, val mute: Boolean = false,
                         val start: Long = 0, val end: Long = 0)

internal fun frame(ctx: Context, m: Media, time: Long, preview: Boolean): Bitmap {
    if (m.video) {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(ctx, m.uri)
            return checkNotNull(reader.getFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST))
        } finally { reader.release() }
    }
    val resolver = ctx.contentResolver
    val exif = runCatching { resolver.openInputStream(m.uri)!!.use { ExifInterface(it) } }.getOrNull()
    val options = BitmapFactory.Options().apply {
        if (preview) while (maxOf(m.width, m.height) / inSampleSize.coerceAtLeast(1) > 1800)
            inSampleSize = inSampleSize.coerceAtLeast(1) * 2
    }
    val src = resolver.openInputStream(m.uri)!!.use { checkNotNull(BitmapFactory.decodeStream(it, null, options)) }
    val matrix = Matrix().apply {
        if (exif?.isFlipped == true) postScale(-1f, 1f)
        postRotate(exif?.rotationDegrees?.toFloat() ?: 0f)
    }
    return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true).also { if (it !== src) src.recycle() }
}

internal fun Bitmap.rotated(turns: Int): Bitmap = Bitmap.createBitmap(this, 0, 0, width, height,
    Matrix().apply { setRotate(90f * turns) }, true)

private fun photo(ctx: Context, m: Media, edit: Edit, output: File) {
    val src = frame(ctx, m, 0, false)
    val image = src.rotated(edit.turns)
    if (src !== image) src.recycle()
    val crop = edit.crop
    val x = (image.width * crop.left).roundToInt().coerceIn(0, image.width - 1)
    val y = (image.height * crop.top).roundToInt().coerceIn(0, image.height - 1)
    val result = Bitmap.createBitmap(image, x, y,
        ((image.width * crop.right).roundToInt() - x).coerceIn(1, image.width - x),
        ((image.height * crop.bottom).roundToInt() - y).coerceIn(1, image.height - y))
    if (result !== image) image.recycle()
    try {
        output.outputStream().use {
            check(result.compress(if (output.extension == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 96, it))
        }
    } finally { result.recycle() }
}

@UnstableApi
private suspend fun video(ctx: Context, m: Media, edit: Edit, output: File) = withContext(Dispatchers.Main.immediate) {
    val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(edit.start)
    if (edit.end in 1 until m.duration) clip.setEndPositionMs(edit.end)
    val item = MediaItem.Builder().setUri(m.uri).setClippingConfiguration(clip.build()).build()
    val effects = buildList<Effect> {
        if (edit.turns != 0) add(ScaleAndRotateTransformation.Builder().setRotationDegrees(-90f * edit.turns).build())
        if (edit.crop != whole) with(edit.crop) {
            add(Crop(2 * left - 1, 2 * right - 1, 1 - 2 * bottom, 1 - 2 * top))
        }
    }
    val source = EditedMediaItem.Builder(item).setRemoveAudio(edit.mute)
        .setEffects(Effects(emptyList(), effects)).build()
    suspendCancellableCoroutine<Unit> { done ->
        val transformer = Transformer.Builder(ctx).addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) = done.resume(Unit)
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) =
                done.resumeWithException(exportException)
        }).build()
        done.invokeOnCancellation { android.os.Handler(ctx.mainLooper).post { transformer.cancel() } }
        transformer.start(source, output.absolutePath)
    }
}

/** Un originale del NAS torna sul telefono, nella cartella col nome del suo album e con la sua data. */
internal suspend fun saveCopy(ctx: Context, m: Media, write: suspend (java.io.OutputStream) -> Unit) = withContext(Dispatchers.IO) {
    val resolver = ctx.contentResolver
    val base = if (m.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val uri = checkNotNull(resolver.insert(base, ContentValues().apply {
        put("_display_name", m.name)
        put("mime_type", m.mime)
        put("datetaken", m.date)
        if (Build.VERSION.SDK_INT >= 29) {
            put("relative_path", (if (m.bucket.equals("Camera", true)) "DCIM/" else if (m.video) "Movies/" else "Pictures/") + m.bucket)
            put("is_pending", 1)
        }
    }))
    try {
        resolver.openOutputStream(uri)!!.use { write(it) }
        if (Build.VERSION.SDK_INT >= 29) check(resolver.update(uri, ContentValues().apply { put("is_pending", 0) }, null, null) > 0)
        // L'impronta si calcola adesso: così la galleria sa subito che è la stessa foto del NAS.
        val copy = MediaStoreRepo.load(ctx, true, true).find { it.uri == uri } ?: return@withContext
        Server.get(ctx).store.link(copy.key, Link(copy.size, copy.modified, Backup.hash(ctx, copy), ""))
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        throw e
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal suspend fun exportCopy(ctx: Context, m: Media, edit: Edit) = withContext(Dispatchers.IO) {
    val ext = when {
        m.video -> "mp4"
        m.mime in listOf("image/png", "image/webp", "image/gif") -> "png"
        else -> "jpg"
    }
    val temp = File.createTempFile("edit-", ".$ext", ctx.cacheDir)
    try {
        if (m.video) video(ctx, m, edit, temp) else photo(ctx, m, edit, temp)
        ensureActive()
        check(temp.length() > 0)
        val resolver = ctx.contentResolver
        val base = if (m.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put("_display_name", "DGallery_${System.currentTimeMillis()}.$ext")
            put("mime_type", when (ext) { "mp4" -> "video/mp4"; "png" -> "image/png"; else -> "image/jpeg" })
            if (Build.VERSION.SDK_INT >= 29) {
                put("relative_path", if (m.video) "Movies/D Gallery" else "Pictures/D Gallery")
                put("is_pending", 1)
            }
        }
        val uri = checkNotNull(resolver.insert(base, values))
        try {
            resolver.openOutputStream(uri)!!.use { out -> temp.inputStream().use { it.copyTo(out) } }
            if (Build.VERSION.SDK_INT >= 29)
                check(resolver.update(uri, ContentValues().apply { put("is_pending", 0) }, null, null) > 0)
            uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    } finally { temp.delete() }
}
