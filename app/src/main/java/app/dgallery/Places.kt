package app.dgallery

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Il nome del posto in cui è stata fatta una foto, da un elenco dentro l'app: a nessuno in rete si dice dove sono state
 * scattate. Stesso elenco e stesse regole di PWA/server/src/places.ts. Occupa memoria: si apre per una lettura e poi si lascia.
 */
class Places(context: Context) {
    private val rows = GZIPInputStream(context.assets.open("luoghi.bin")).bufferedReader().use { it.readLines() }
    private val lat = FloatArray(rows.size)
    private val lon = FloatArray(rows.size)
    /** Km: una città è grande quanto serve ai suoi abitanti. */
    private val reach = FloatArray(rows.size)

    init {
        rows.forEachIndexed { i, row ->
            val (_, _, north, east, people) = row.split('\t')
            lat[i] = north.toFloat()
            lon[i] = east.toFloat()
            reach[i] = sqrt(people.toDouble() / (PI * 4000)).coerceAtLeast(1.0).toFloat()
        }
    }

    /** "Roma", "Saturnia (GR)", "Parigi (Francia)", o vuoto se intorno non c'è niente. */
    fun at(north: Double, east: Double): String {
        if (abs(north) > 90 || abs(east) > 180 || north == 0.0 && east == 0.0) return "" // senza segnale alcune fotocamere scrivono zeri
        // L'elenco è in ordine di latitudine.
        var i = lat.binarySearch((north - FAR / KM).toFloat()).let { if (it < 0) -it - 1 else it }
        val narrow = cos(north * PI / 180)
        var best = -1
        var score = Double.MAX_VALUE
        while (i < lat.size && lat[i] <= north + FAR / KM) {
            var side = abs(lon[i] - east)
            if (side > 180) side = 360 - side
            val km = hypot(lat[i] - north, side * narrow) * KM
            if (km <= FAR && km / reach[i] < score) { score = km / reach[i]; best = i }
            i++
        }
        if (best < 0) return ""
        val (name, region) = rows[best].split('\t')
        val around = if (region.startsWith("IT-")) region.drop(3) else Locale("", region).getDisplayCountry(Locale.ITALIAN)
        return if (region == "IT" || around == name) name else "$name ($around)"
    }

    companion object {
        /** Più lontano di così da tutto non c'è un nome da dare: in mare, in un deserto. */
        private const val FAR = 60.0
        private const val KM = 111.2

        /** Latitudine e longitudine scritte dentro il file; null se non ci sono. Serve il permesso di leggere il luogo. */
        fun spot(context: Context, m: Media): Pair<Double, Double>? = runCatching {
            context.contentResolver.openFileDescriptor(Backup.original(m), "r")!!.use { file ->
                if (!m.video) ExifInterface(file.fileDescriptor).latLong?.let { it[0] to it[1] }
                else MediaMetadataRetriever().run {
                    try {
                        setDataSource(file.fileDescriptor)
                        extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)?.let(::iso6709)
                    } finally { release() }
                }
            }
        }.getOrNull()

        /** "+41.8902+012.4922/" */
        internal fun iso6709(text: String) = Regex("^([+-][\\d.]+)([+-][\\d.]+)").find(text)?.destructured?.let { (north, east) -> north.toDouble() to east.toDouble() }
    }
}

/** Ciò che si è letto dentro un file del telefono, valido finché [size] e [modified] non cambiano. Null: non ancora guardato. */
data class Fact(val size: Long, val modified: Long, val place: String?, val look: String?, val quality: Float, val text: String?) {
    fun of(m: Media) = size == m.size && modified == m.modified
}

/** Le stesse cose che il server sa delle sue foto, per quelle che stanno solo sul telefono. */
class Facts(context: Context, path: String? = File(context.noBackupFilesDir, "foto.db").path) : SQLiteOpenHelper(context, path, null, 2) {
    override fun onCreate(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE fact(media TEXT PRIMARY KEY, size INTEGER NOT NULL, modified INTEGER NOT NULL, place TEXT, look TEXT, quality REAL NOT NULL DEFAULT 0, text TEXT)")

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = db.execSQL("ALTER TABLE fact ADD COLUMN text TEXT")

    fun all(): Map<String, Fact> = readableDatabase.rawQuery("SELECT media, size, modified, place, look, quality, text FROM fact", null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), Fact(c.getLong(1), c.getLong(2), c.getString(3), c.getString(4), c.getFloat(5), c.getString(6))) }
    }

    fun place(m: Media, place: String) = put(m, ContentValues().apply { put("place", place) })
    fun look(m: Media, look: String, quality: Float) = put(m, ContentValues().apply { put("look", look); put("quality", quality) })
    fun text(m: Media, text: String) = put(m, ContentValues().apply { put("text", text) })

    fun forget(keys: Collection<String>) = keys.forEach { writableDatabase.delete("fact", "media = ?", arrayOf(it)) }

    private fun put(m: Media, values: ContentValues) {
        val db = writableDatabase
        db.execSQL("DELETE FROM fact WHERE media = ? AND (size <> ? OR modified <> ?)", arrayOf<Any>(m.key, m.size, m.modified))
        db.execSQL("INSERT OR IGNORE INTO fact(media, size, modified) VALUES(?, ?, ?)", arrayOf<Any>(m.key, m.size, m.modified))
        db.update("fact", values, "media = ?", arrayOf(m.key))
    }
}
