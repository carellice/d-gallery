package app.dgallery

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Una foto o un video della libreria del telefono. */
data class Media(
    val key: String,
    val uri: Uri,
    val name: String,
    val video: Boolean,
    val date: Long,
    val bucketId: String,
    val bucket: String,
    val width: Int,
    val height: Int,
    val size: Long,
    val duration: Long,
    val mime: String,
    /** Solo per ciò che sta nel cestino: quando Android lo elimina, in millisecondi. */
    val expires: Long = 0,
)

data class Album(val id: String, val name: String, val items: List<Media>)

object MediaStoreRepo {

    /** Foto e video, dal più recente. Le due tabelle si leggono separate: su Android 8-9 la tabella unica non ha gli album. */
    fun load(context: Context, photos: Boolean, clips: Boolean): List<Media> {
        val out = ArrayList<Media>()
        if (photos) query(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, video = false, out)
        if (clips) query(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, video = true, out)
        out.sortByDescending { it.date }
        return out
    }

    /** Il cestino di sistema, da Android 11. Ogni elemento ci resta 30 giorni, poi lo elimina Android. */
    fun trash(context: Context, photos: Boolean, clips: Boolean): List<Media> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        val out = ArrayList<Media>()
        if (photos) query(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, video = false, out, trashed = true)
        if (clips) query(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, video = true, out, trashed = true)
        out.sortByDescending { it.date }
        return out
    }

    @Suppress("DEPRECATION")
    private fun query(context: Context, base: Uri, video: Boolean, out: MutableList<Media>, trashed: Boolean = false) {
        val cols = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.Images.ImageColumns.DATE_TAKEN)
            add(MediaStore.Images.ImageColumns.BUCKET_ID)
            add(MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.MIME_TYPE)
            if (video) add(MediaStore.Video.VideoColumns.DURATION)
            if (trashed) add(MediaStore.MediaColumns.DATE_EXPIRES)
        }.toTypedArray()
        val cursor = (if (trashed) context.contentResolver.query(base, cols,
            Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY) }, null)
            else context.contentResolver.query(base, cols, null, null, null)) ?: error("Archivio non disponibile")
        cursor.use { c ->
            val id = c.getColumnIndexOrThrow(cols[0])
            val name = c.getColumnIndexOrThrow(cols[1])
            val added = c.getColumnIndexOrThrow(cols[2])
            val modified = c.getColumnIndexOrThrow(cols[3])
            val taken = c.getColumnIndexOrThrow(cols[4])
            val bucketId = c.getColumnIndexOrThrow(cols[5])
            val bucket = c.getColumnIndexOrThrow(cols[6])
            val w = c.getColumnIndexOrThrow(cols[7])
            val h = c.getColumnIndexOrThrow(cols[8])
            val size = c.getColumnIndexOrThrow(cols[9])
            val mime = c.getColumnIndexOrThrow(cols[10])
            val dur = if (video) c.getColumnIndexOrThrow(cols[11]) else -1
            while (c.moveToNext()) {
                val rowId = c.getLong(id)
                // La data dello scatto quando c'è, altrimenti quando il file è arrivato sul telefono.
                val date = c.getLong(taken).takeIf { it > 0 }
                    ?: (c.getLong(added).takeIf { it > 0 } ?: c.getLong(modified)) * 1000
                out += Media(
                    key = (if (video) "v" else "i") + rowId,
                    uri = ContentUris.withAppendedId(base, rowId),
                    name = c.getString(name) ?: "",
                    video = video,
                    date = date,
                    bucketId = c.getString(bucketId) ?: "?",
                    bucket = c.getString(bucket) ?: "Senza album",
                    width = c.getInt(w),
                    height = c.getInt(h),
                    size = c.getLong(size),
                    duration = if (dur >= 0) c.getLong(dur) else 0,
                    mime = c.getString(mime) ?: if (video) "video/*" else "image/*",
                    expires = if (trashed) c.getLong(cols.lastIndex) * 1000 else 0,
                )
            }
        }
    }

    fun albums(all: List<Media>): List<Album> =
        all.groupBy { it.bucketId }
            .map { (id, items) -> Album(id, items.first().bucket, items) }
            .sortedWith(compareByDescending<Album> { it.name.equals("Camera", true) }.thenByDescending { it.items.size })

    fun day(date: Long) = java.time.Instant.ofEpochMilli(date).atZone(java.time.ZoneId.systemDefault()).toLocalDate()

    fun dayLabel(date: Long, withYear: Boolean = false): String {
        val now = Calendar.getInstance()
        val d = Calendar.getInstance().apply { timeInMillis = date }
        val sameYear = now.get(Calendar.YEAR) == d.get(Calendar.YEAR)
        if (!withYear) {
            val diff = java.time.temporal.ChronoUnit.DAYS.between(day(date), java.time.LocalDate.now()).toInt()
            if (diff == 0) return "Oggi"
            if (diff == 1) return "Ieri"
        }
        val f = if (sameYear && !withYear) "EEEE d MMMM" else "d MMMM yyyy"
        return SimpleDateFormat(f, Locale.ITALIAN).format(date).replaceFirstChar { it.uppercase() }
    }

    /** Quanto resta nel cestino, arrotondato per eccesso. */
    fun daysLeft(expires: Long, now: Long = System.currentTimeMillis()): Int =
        ((expires - now + 86_399_999) / 86_400_000).coerceAtLeast(0).toInt()

    fun monthLabel(date: Long): String =
        SimpleDateFormat("LLLL yyyy", Locale.ITALIAN).format(date).replaceFirstChar { it.uppercase() }

    fun duration(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    fun bytes(n: Long): String = when {
        n >= 1L shl 30 -> "%.1f GB".format(n / (1L shl 30).toDouble())
        n >= 1L shl 20 -> "%.1f MB".format(n / (1L shl 20).toDouble())
        else -> "${n / 1024} KB"
    }
}
