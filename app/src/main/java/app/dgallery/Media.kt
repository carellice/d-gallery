package app.dgallery

import android.content.ContentUris
import android.content.Context
import android.net.Uri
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
)

data class Album(val id: String, val name: String, val items: List<Media>)

/** Un ricordo: le foto di oggi negli anni passati, o un mese da rivedere. */
data class Memory(val title: String, val subtitle: String, val items: List<Media>)

object MediaStoreRepo {

    /** Foto e video, dal più recente. Le due tabelle si leggono separate: su Android 8-9 la tabella unica non ha gli album. */
    fun load(context: Context): List<Media> {
        val out = ArrayList<Media>()
        query(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, video = false, out)
        query(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, video = true, out)
        out.sortByDescending { it.date }
        return out
    }

    @Suppress("DEPRECATION")
    private fun query(context: Context, base: Uri, video: Boolean, out: MutableList<Media>) {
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
        }.toTypedArray()
        val cursor = runCatching { context.contentResolver.query(base, cols, null, null, null) }.getOrNull() ?: return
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
                )
            }
        }
    }

    fun albums(all: List<Media>): List<Album> =
        all.groupBy { it.bucketId }
            .map { (id, items) -> Album(id, items.first().bucket, items) }
            .sortedWith(compareByDescending<Album> { it.name.equals("Camera", true) }.thenByDescending { it.items.size })

    /** Ricordi: "N anni fa" per i giorni vicini a oggi negli anni passati; se non ce ne sono, i mesi più ricchi. */
    fun memories(all: List<Media>, now: Long = System.currentTimeMillis()): List<Memory> {
        val photos = all.filter { !it.video }
        if (photos.isEmpty()) return emptyList()
        val today = Calendar.getInstance().apply { timeInMillis = now }
        val year = today.get(Calendar.YEAR)
        val doy = today.get(Calendar.DAY_OF_YEAR)
        val cal = Calendar.getInstance()
        val past = photos.filter {
            cal.timeInMillis = it.date
            val y = cal.get(Calendar.YEAR)
            y < year && kotlin.math.abs(cal.get(Calendar.DAY_OF_YEAR) - doy) <= 3
        }.groupBy { cal.timeInMillis = it.date; cal.get(Calendar.YEAR) }
            .toSortedMap(compareByDescending { it })
            .map { (y, items) ->
                val n = year - y
                Memory(if (n == 1) "Un anno fa" else "$n anni fa", dayLabel(items.first().date, withYear = true), items)
            }
        if (past.isNotEmpty()) return past
        val month = SimpleDateFormat("LLLL yyyy", Locale.ITALIAN)
        return photos.groupBy { month.format(it.date) }
            .entries.sortedByDescending { it.value.size }.take(6)
            .sortedByDescending { it.value.first().date }
            .map { (label, items) -> Memory(label.replaceFirstChar { it.uppercase() }, "${items.size} foto", items) }
    }

    fun dayLabel(date: Long, withYear: Boolean = false): String {
        val now = Calendar.getInstance()
        val d = Calendar.getInstance().apply { timeInMillis = date }
        val sameYear = now.get(Calendar.YEAR) == d.get(Calendar.YEAR)
        if (!withYear && sameYear) {
            val diff = now.get(Calendar.DAY_OF_YEAR) - d.get(Calendar.DAY_OF_YEAR)
            if (diff == 0) return "Oggi"
            if (diff == 1) return "Ieri"
        }
        val f = if (sameYear && !withYear) "EEEE d MMMM" else "d MMMM yyyy"
        return SimpleDateFormat(f, Locale.ITALIAN).format(date).replaceFirstChar { it.uppercase() }
    }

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
