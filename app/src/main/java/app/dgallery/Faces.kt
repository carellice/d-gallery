package app.dgallery

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.sqrt

/** Una persona o un animale riconosciuto, con le chiavi delle foto in cui compare. */
data class Subject(val id: Long, val animal: Boolean, val name: String, val cover: ImageBitmap?, val keys: Set<String>) {
    val folder get() = "$PREFIX$id"
    companion object { const val PREFIX = "soggetto:" }
}

/** Un volto (o un animale) trovato in una foto: [vector] ha lunghezza 1 e somiglia a quelli dello stesso soggetto. */
class Found(val animal: Boolean, val box: RectF, val vector: FloatArray)

/** Quanto due vettori si somigliano, da -1 a 1. */
internal fun likeness(a: FloatArray, b: FloatArray): Float {
    var s = 0f
    for (i in a.indices) s += a[i] * b[i]
    return s
}

internal fun unit(v: FloatArray): FloatArray {
    val n = sqrt(likeness(v, v)).coerceAtLeast(1e-9f)
    return FloatArray(v.size) { v[it] / n }
}

/** Raggruppa man mano: ogni vettore va al soggetto più simile, o ne apre uno nuovo se nessuno lo è abbastanza. */
internal class Groups(private val animal: Boolean) {
    private val sums = LinkedHashMap<Long, FloatArray>()

    fun add(id: Long, vector: FloatArray) {
        val sum = sums.getOrPut(id) { FloatArray(vector.size) }
        for (i in vector.indices) sum[i] += vector[i]
    }

    /** [taken]: i soggetti già presenti nella stessa foto. Nessuno compare due volte nello stesso scatto. */
    fun nearest(vector: FloatArray, taken: Set<Long>): Long? = sums.entries.filter { it.key !in taken }
        .map { it.key to likeness(unit(it.value), vector) }.maxByOrNull { it.second }
        ?.takeIf { it.second >= if (animal) ANIMAL else PERSON }?.first

    companion object {
        /** Soglia di SFace indicata da OpenCV (0,363), un po' più severa: meglio due gruppi da unire che due persone insieme. */
        const val PERSON = .42f
        const val ANIMAL = .6f
    }
}

/**
 * Trova volti e animali sul telefono, senza rete. Volti: YuNet e SFace (OpenCV Zoo). Animali: YOLOX e DINOv2.
 * Le sessioni occupano memoria: si apre per una scansione e poi si chiude.
 */
class Detector(context: Context) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val opened = ArrayList<OrtSession>()
    private val faceDetect = open(context, "face-detect")
    private val faceEmbed = open(context, "face-embed")
    private val animalDetect = open(context, "animal-detect")
    private val animalEmbed = open(context, "animal-embed")

    private fun open(context: Context, name: String): OrtSession = try {
        // Metà dei core: il telefono resta fluido mentre si cerca.
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads((Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4))
        }
        env.createSession(context.assets.open("models/$name.onnx").use { it.readBytes() }, options).also(opened::add)
    } catch (e: Exception) { close(); throw e }

    override fun close() { opened.forEach { it.close() }; opened.clear() }

    fun find(photo: Bitmap): List<Found> = faces(photo) + animals(photo)

    private class Hit(val score: Float, val box: RectF, val points: FloatArray)

    private fun faces(photo: Bitmap): List<Found> {
        val side = 640
        val scale = side / maxOf(photo.width, photo.height).toFloat()
        val hits = ArrayList<Hit>()
        run(faceDetect, pixels(fit(photo, side, scale, Color.BLACK), bgr = true), side) { out ->
            for (s in intArrayOf(8, 16, 32)) {
                val cls = out("cls_$s"); val obj = out("obj_$s"); val box = out("bbox_$s"); val kps = out("kps_$s")
                val cols = side / s
                for (i in cls.indices) {
                    val score = sqrt(cls[i].coerceIn(0f, 1f) * obj[i].coerceIn(0f, 1f))
                    if (score < .8f) continue
                    val c = i % cols; val r = i / cols
                    val x = (c + box[i * 4]) * s; val y = (r + box[i * 4 + 1]) * s
                    val w = exp(box[i * 4 + 2]) * s; val h = exp(box[i * 4 + 3]) * s
                    hits += Hit(score, RectF((x - w / 2) / scale, (y - h / 2) / scale, (x + w / 2) / scale, (y + h / 2) / scale),
                        FloatArray(10) { (kps[i * 10 + it] + if (it % 2 == 0) c else r) * s / scale })
                }
            }
        }
        // I volti minuscoli sullo sfondo non si riconoscono bene: creerebbero solo gruppi sbagliati.
        return distinct(hits).filter { it.box.width() * scale >= 28f }.map { hit ->
            val face = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
            Canvas(face).drawBitmap(photo, align(hit.points), smooth)
            Found(false, hit.box, run(faceEmbed, pixels(face, bgr = false), 112) { unit(it(null)) })
        }
    }

    private fun animals(photo: Bitmap): List<Found> {
        val side = 416
        val scale = side / maxOf(photo.width, photo.height).toFloat()
        val hits = ArrayList<Hit>()
        run(animalDetect, pixels(fit(photo, side, scale, Color.rgb(114, 114, 114)), bgr = true), side) { get ->
            val out = get(null)
            var row = 0
            for (s in intArrayOf(8, 16, 32)) for (r in 0 until side / s) for (c in 0 until side / s) {
                val at = row++ * 85
                // Classi COCO dalla 14 alla 23: uccello, gatto, cane, cavallo, pecora, mucca, elefante, orso, zebra, giraffa.
                val best = (14..23).maxOf { out[at + 5 + it] }
                val score = out[at + 4] * best
                // Un peluche o una persona non diventano un animale: la sua classe deve vincere su tutte.
                if (score < .4f || (0 until 80).any { out[at + 5 + it] > best }) continue
                val x = (out[at] + c) * s; val y = (out[at + 1] + r) * s
                val w = exp(out[at + 2]) * s; val h = exp(out[at + 3]) * s
                hits += Hit(score, RectF((x - w / 2) / scale, (y - h / 2) / scale, (x + w / 2) / scale, (y + h / 2) / scale), FloatArray(0))
            }
        }
        return distinct(hits).filter { it.box.width() * scale >= 32f && it.box.height() * scale >= 32f }.map { hit ->
            val input = pixels(square(photo, hit.box, 224), bgr = false)
            val mean = floatArrayOf(.485f, .456f, .406f); val std = floatArrayOf(.229f, .224f, .225f)
            for (i in 0 until input.capacity()) (i / (224 * 224)).let { input.put(i, (input[i] / 255f - mean[it]) / std[it]) }
            // Il primo dei vettori in uscita (CLS) riassume tutta l'immagine.
            Found(true, hit.box, run(animalEmbed, input, 224) { unit(it(null).copyOf(384)) })
        }
    }

    private fun <T> run(session: OrtSession, input: FloatBuffer, side: Int, read: ((String?) -> FloatArray) -> T): T =
        OnnxTensor.createTensor(env, input, longArrayOf(1, 3, side.toLong(), side.toLong())).use { tensor ->
            session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                read { name ->
                    val value = (if (name == null) result.get(0) else result.get(name).get()) as OnnxTensor
                    value.floatBuffer.let { b -> FloatArray(b.remaining()).also(b::get) }
                }
            }
        }

    /** Tra i riquadri sovrapposti tiene il più sicuro. */
    private fun distinct(hits: List<Hit>): List<Hit> {
        val kept = ArrayList<Hit>()
        for (h in hits.sortedByDescending { it.score }) if (kept.none { overlap(it.box, h.box) > .4f }) kept += h
        return kept
    }

    private fun overlap(a: RectF, b: RectF): Float {
        val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (w <= 0 || h <= 0) return 0f
        return w * h / (a.width() * a.height() + b.width() * b.height() - w * h)
    }

    /** Rotazione, scala e spostamento (minimi quadrati) che portano occhi, naso e bocca dove li aspetta SFace. */
    private fun align(p: FloatArray): Matrix {
        val mx = (0 until 5).sumOf { p[it * 2].toDouble() } / 5; val my = (0 until 5).sumOf { p[it * 2 + 1].toDouble() } / 5
        val tx = (0 until 5).sumOf { template[it * 2] } / 5; val ty = (0 until 5).sumOf { template[it * 2 + 1] } / 5
        var a = 0.0; var b = 0.0; var n = 0.0
        for (i in 0 until 5) {
            val x = p[i * 2] - mx; val y = p[i * 2 + 1] - my
            val u = template[i * 2] - tx; val v = template[i * 2 + 1] - ty
            a += x * u + y * v; b += x * v - y * u; n += x * x + y * y
        }
        a /= n; b /= n
        return Matrix().apply {
            setValues(floatArrayOf(a.toFloat(), (-b).toFloat(), (tx - a * mx + b * my).toFloat(),
                b.toFloat(), a.toFloat(), (ty - b * mx - a * my).toFloat(), 0f, 0f, 1f))
        }
    }

    companion object {
        private val template = doubleArrayOf(38.2946, 51.6963, 73.5318, 51.5014, 56.0252, 71.7366, 41.5493, 92.3655, 70.7299, 92.2041)
        private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

        private fun fit(photo: Bitmap, side: Int, scale: Float, fill: Int): Bitmap {
            val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            out.eraseColor(fill)
            Canvas(out).drawBitmap(photo, Matrix().apply { setScale(scale, scale) }, smooth)
            return out
        }

        /** Il riquadro [box] in un quadrato di [side] pixel, allargato di [grow] e tenuto dentro la foto. */
        fun square(photo: Bitmap, box: RectF, side: Int, grow: Float = 1f): Bitmap {
            val size = (maxOf(box.width(), box.height()) * grow).coerceIn(1f, minOf(photo.width, photo.height).toFloat())
            val left = (box.centerX() - size / 2).coerceIn(0f, photo.width - size)
            val top = (box.centerY() - size / 2).coerceIn(0f, photo.height - size)
            val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(photo, Matrix().apply { setTranslate(-left, -top); postScale(side / size, side / size) }, smooth)
            return out
        }

        /** I tre colori uno dopo l'altro, da 0 a 255. */
        private fun pixels(image: Bitmap, bgr: Boolean): FloatBuffer {
            val n = image.width * image.height
            val argb = IntArray(n).also { image.getPixels(it, 0, image.width, 0, 0, image.width, image.height) }
            val out = ByteBuffer.allocateDirect(n * 12).order(ByteOrder.nativeOrder()).asFloatBuffer()
            for (i in 0 until n) {
                val c = argb[i]
                out.put(i, Color.red(c).toFloat().let { r -> if (bgr) Color.blue(c).toFloat() else r })
                out.put(n + i, Color.green(c).toFloat())
                out.put(2 * n + i, if (bgr) Color.red(c).toFloat() else Color.blue(c).toFloat())
            }
            return out
        }
    }
}

/** Volti e nomi, in un archivio che non entra nei backup di Android: sono dati biometrici. */
class FaceStore(context: Context, path: String? = File(context.noBackupFilesDir, "volti.db").path) :
    SQLiteOpenHelper(context, path, null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE scanned(media TEXT PRIMARY KEY)")
        db.execSQL("CREATE TABLE subject(id INTEGER PRIMARY KEY AUTOINCREMENT, animal INTEGER NOT NULL, name TEXT NOT NULL DEFAULT '', cover BLOB NOT NULL)")
        db.execSQL("CREATE TABLE face(media TEXT NOT NULL, subject INTEGER NOT NULL, vector BLOB NOT NULL)")
        db.execSQL("CREATE INDEX face_subject ON face(subject)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit

    fun scanned(): Set<String> = readableDatabase.rawQuery("SELECT media FROM scanned", null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getString(0)) }
    }

    internal fun groups(animal: Boolean) = Groups(animal).also { groups ->
        readableDatabase.rawQuery("SELECT f.subject, f.vector FROM face f JOIN subject s ON s.id = f.subject WHERE s.animal = ?",
            arrayOf(if (animal) "1" else "0")).use { c -> while (c.moveToNext()) groups.add(c.getLong(0), floats(c.getBlob(1))) }
    }

    /** Assegna a un soggetto ciò che si è trovato in una foto e la segna come vista. */
    internal fun save(media: String, photo: Bitmap?, found: List<Found>, people: Groups, animals: Groups) {
        val db = writableDatabase
        val assigned = ArrayList<Triple<Groups, Long, FloatArray>>()
        db.beginTransaction()
        try {
            val taken = HashSet<Long>()
            for (f in found) {
                val groups = if (f.animal) animals else people
                val id = groups.nearest(f.vector, taken) ?: db.compileStatement("INSERT INTO subject(animal, cover) VALUES(?, ?)").use {
                    it.bindLong(1, if (f.animal) 1 else 0)
                    it.bindBlob(2, ByteArrayOutputStream().also { out ->
                        Detector.square(photo!!, f.box, 192, if (f.animal) 1f else 1.5f).compress(Bitmap.CompressFormat.JPEG, 88, out)
                    }.toByteArray())
                    it.executeInsert()
                }
                taken += id
                db.compileStatement("INSERT INTO face(media, subject, vector) VALUES(?, ?, ?)").use {
                    it.bindString(1, media); it.bindLong(2, id); it.bindBlob(3, bytes(f.vector)); it.executeInsert()
                }
                assigned += Triple(groups, id, f.vector)
            }
            db.execSQL("INSERT OR REPLACE INTO scanned(media) VALUES(?)", arrayOf(media))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        assigned.forEach { (groups, id, vector) -> groups.add(id, vector) }
    }

    fun subjects(): List<Subject> {
        val keys = HashMap<Long, HashSet<String>>()
        readableDatabase.rawQuery("SELECT subject, media FROM face", null).use { c ->
            while (c.moveToNext()) keys.getOrPut(c.getLong(0)) { HashSet() }.add(c.getString(1))
        }
        return readableDatabase.rawQuery("SELECT id, animal, name, cover FROM subject", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val media = keys[c.getLong(0)] ?: continue
                    // Con una foto sola è quasi sempre un passante: compare quando ce n'è un'altra, o se ha un nome.
                    if (media.size < 2 && c.getString(2).isEmpty()) continue
                    val cover = c.getBlob(3)
                    add(Subject(c.getLong(0), c.getInt(1) == 1, c.getString(2),
                        BitmapFactory.decodeByteArray(cover, 0, cover.size)?.asImageBitmap(), media))
                }
            }
        }
    }

    /** Dà un nome. Se un altro soggetto dello stesso tipo lo ha già, i due diventano uno: ritorna quello che resta. */
    fun rename(id: Long, name: String): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val same = if (name.isEmpty()) null else db.rawQuery(
                "SELECT id, name FROM subject WHERE id <> ? AND animal = (SELECT animal FROM subject WHERE id = ?)",
                arrayOf("$id", "$id")).use { c ->
                var match: Long? = null
                while (c.moveToNext()) if (c.getString(1).equals(name, ignoreCase = true)) match = c.getLong(0)
                match
            }
            if (same == null) db.execSQL("UPDATE subject SET name = ? WHERE id = ?", arrayOf<Any>(name, id))
            else {
                db.execSQL("UPDATE face SET subject = ? WHERE subject = ?", arrayOf<Any>(same, id))
                db.execSQL("DELETE FROM subject WHERE id = ?", arrayOf<Any>(id))
            }
            db.setTransactionSuccessful()
            return same ?: id
        } finally { db.endTransaction() }
    }

    /** Le foto cambiano chiave quando dal telefono restano solo sul NAS. */
    fun rekey(pairs: List<Pair<String, String>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            pairs.forEach { (old, new) ->
                // Se quella chiave era già stata vista, i suoi volti ci sono: niente doppioni.
                if (db.rawQuery("SELECT 1 FROM scanned WHERE media = ?", arrayOf(new)).use { it.moveToFirst() }) return@forEach
                db.execSQL("UPDATE face SET media = ? WHERE media = ?", arrayOf(new, old))
                db.execSQL("UPDATE scanned SET media = ? WHERE media = ?", arrayOf(new, old))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun clear() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            listOf("face", "subject", "scanned").forEach { db.delete(it, null, null) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        db.execSQL("VACUUM") // toglie i volti anche dallo spazio libero del file
    }

    private fun bytes(v: FloatArray) = ByteBuffer.allocate(v.size * 4).also { it.asFloatBuffer().put(v) }.array()
    private fun floats(b: ByteArray) = FloatArray(b.size / 4).also { ByteBuffer.wrap(b).asFloatBuffer().get(it) }
}
