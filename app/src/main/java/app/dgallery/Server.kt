package app.dgallery

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Il server D Gallery (la PWA su CasaOS) a cui è collegata l'app, con l'account entrato. */
data class ServerConfig(val url: String, val username: String, val token: String)

class ServerException(message: String, val status: Int = 0, val body: JSONObject? = null) : Exception(message)

/** Il file sul telefono non si legge più: colpa del telefono, non della rete. */
class UnreadableException(cause: Exception) : Exception(cause)

/** Cifra piccoli segreti con una chiave AES che non esce mai dall'Android Keystore. */
internal object SecretBox {
    private const val ALIAS = "dgallery_server_secret"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }

    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.doFinal(plain.toByteArray())
        return b64(cipher.iv) + ":" + b64(data)
    }

    fun decrypt(value: String): String? = runCatching {
        val (iv, data) = value.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(data))
    }.getOrNull()

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
}

/** Una foto come la conosce il server (Item in PWA/shared/media.ts). */
data class Item(val id: Long, val hash: String, val name: String, val video: Boolean, val date: Long, val album: String,
    val width: Int, val height: Int, val size: Long, val duration: Long, val mime: String, val favorite: Boolean, val trashedAt: Long,
    val screenshot: Boolean = false, val place: String = "", val look: String = "", val quality: Float = 0f, val text: String = "")

/** L'impronta di un file del telefono, valida finché [size] e [modified] non cambiano. */
data class Link(val size: Long, val modified: Long, val hash: String, val state: String) {
    fun of(m: Media) = size == m.size && modified == m.modified
    companion object {
        /** Eliminato per sempre dal NAS: il backup non lo rimanda. */
        const val ERASED = "erased"
        /** Un formato che il server non accetta. */
        const val REFUSED = "refused"
        /** Sta nella sezione protetta: la copia ancora sul telefono non si mostra e non si salva. */
        const val PROTECTED = "protected"
    }
}

/** Copia della libreria del server e impronte dei file del telefono. Fuori dal backup di Android: su un altro telefono non varrebbe. */
class Store(context: Context, path: String? = File(context.noBackupFilesDir, "server.db").path) : SQLiteOpenHelper(context, path, null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE item(id INTEGER PRIMARY KEY, hash TEXT NOT NULL, name TEXT NOT NULL, video INTEGER NOT NULL, date INTEGER NOT NULL, album TEXT NOT NULL, " +
            "width INTEGER NOT NULL, height INTEGER NOT NULL, size INTEGER NOT NULL, duration INTEGER NOT NULL, mime TEXT NOT NULL, favorite INTEGER NOT NULL, trashedAt INTEGER NOT NULL, screenshot INTEGER NOT NULL DEFAULT 0, place TEXT NOT NULL DEFAULT '', look TEXT NOT NULL DEFAULT '', quality REAL NOT NULL DEFAULT 0, text TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE link(media TEXT PRIMARY KEY, size INTEGER NOT NULL, modified INTEGER NOT NULL, hash TEXT NOT NULL, state TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE heart(id INTEGER PRIMARY KEY, favorite INTEGER NOT NULL)") // preferiti ancora da dire al server
        db.execSQL("CREATE TABLE meta(name TEXT PRIMARY KEY, value TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            db.execSQL("ALTER TABLE item ADD COLUMN screenshot INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE item ADD COLUMN place TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE item ADD COLUMN look TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE item ADD COLUMN quality REAL NOT NULL DEFAULT 0")
        }
        db.execSQL("ALTER TABLE item ADD COLUMN text TEXT NOT NULL DEFAULT ''")
        // Senza revisione il server rimanda tutto, con i campi nuovi; fino ad allora la galleria resta com'era.
        db.execSQL("DELETE FROM meta WHERE name = 'revision'")
    }

    /** Cambia quando la galleria va ricomposta. */
    val version = MutableStateFlow(0)
    @Volatile private var cached: List<Item>? = null

    fun changed() { version.value++ }

    @Synchronized fun items(): List<Item> = cached ?: readableDatabase.rawQuery(
        "SELECT id, hash, name, video, date, album, width, height, size, duration, mime, favorite, trashedAt, screenshot, place, look, quality, text FROM item", null).use { c ->
        buildList(c.count) {
            while (c.moveToNext()) add(Item(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3) == 1, c.getLong(4), c.getString(5), c.getInt(6), c.getInt(7),
                c.getLong(8), c.getLong(9), c.getString(10), c.getInt(11) == 1, c.getLong(12), c.getInt(13) == 1, c.getString(14), c.getString(15), c.getFloat(16), c.getString(17)))
        }
    }.also { cached = it }

    val revision: String? get() = readableDatabase.rawQuery("SELECT value FROM meta WHERE name = 'revision'", null).use { if (it.moveToFirst()) it.getString(0) else null }

    /** Applica la risposta di /api/state, tutta o niente. Ritorna se è cambiato qualcosa. */
    @Synchronized fun apply(json: JsonReader, about: (folder: String, free: Long, faces: String, vault: Boolean?) -> Unit): Boolean {
        var revision = ""
        var folder = ""
        var free = 0L
        var faces = ""
        var vault: Boolean? = null
        var count = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            json.beginObject()
            while (json.hasNext()) when (json.nextName()) {
                "revision" -> revision = json.nextString()
                "folder" -> folder = json.nextString()
                "free" -> free = json.nextLong()
                "faces" -> faces = json.nextString()
                "vault" -> vault = json.nextBoolean()
                // Il server lo scrive prima degli elementi.
                "reset" -> if (json.nextBoolean()) { db.delete("item", null, null); count++ }
                "items" -> json.each { db.insertWithOnConflict("item", null, item(json), SQLiteDatabase.CONFLICT_REPLACE); count++ }
                "gone" -> json.each { db.delete("item", "id = ?", arrayOf(json.nextLong().toString())); count++ }
                else -> json.skipValue()
            }
            json.endObject()
            db.insertWithOnConflict("meta", null, ContentValues().apply { put("name", "revision"); put("value", revision) }, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        about(folder, free, faces, vault)
        if (count > 0) cached = null
        return count > 0
    }

    private inline fun JsonReader.each(block: () -> Unit) {
        beginArray()
        while (hasNext()) block()
        endArray()
    }

    private fun item(json: JsonReader) = ContentValues().apply {
        json.beginObject()
        while (json.hasNext()) {
            val name = json.nextName()
            when (name) {
                "id", "date", "width", "height", "size", "duration", "trashedAt" -> put(name, json.nextLong())
                "quality" -> put(name, json.nextDouble())
                "video", "favorite", "screenshot" -> put(name, if (json.nextBoolean()) 1 else 0)
                "hash", "name", "album", "mime", "place", "look", "text" -> put(name, if (json.peek() == JsonToken.NULL) { json.nextNull(); "" } else json.nextString())
                else -> json.skipValue()
            }
        }
        json.endObject()
    }

    fun links(): Map<String, Link> = readableDatabase.rawQuery("SELECT media, size, modified, hash, state FROM link", null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), Link(c.getLong(1), c.getLong(2), c.getString(3), c.getString(4))) }
    }

    fun link(key: String, link: Link) {
        writableDatabase.insertWithOnConflict("link", null, ContentValues().apply {
            put("media", key); put("size", link.size); put("modified", link.modified); put("hash", link.hash); put("state", link.state)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun unlink(keys: Collection<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            keys.forEach { db.delete("link", "media = ?", arrayOf(it)) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun hearts(): Map<Long, Boolean> = readableDatabase.rawQuery("SELECT id, favorite FROM heart", null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getLong(0), c.getInt(1) == 1) }
    }

    fun heart(id: Long, on: Boolean) {
        writableDatabase.insertWithOnConflict("heart", null, ContentValues().apply { put("id", id); put("favorite", if (on) 1 else 0) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Il server lo sa: si toglie dall'attesa, a meno che nel frattempo non sia cambiato di nuovo. */
    fun hearted(id: Long, on: Boolean) { writableDatabase.delete("heart", "id = ? AND favorite = ?", arrayOf("$id", if (on) "1" else "0")) }

    @Synchronized fun clear() {
        listOf("item", "heart", "meta").forEach { writableDatabase.delete(it, null, null) }
        // Ciò che è protetto resta nascosto anche senza server, o con un altro account.
        writableDatabase.delete("link", "state <> ?", arrayOf(Link.PROTECTED))
        cached = null
        changed()
    }
}

/**
 * Il server di casa: foto e video salvati lì, da qualunque telefono. Una sola istanza per processo:
 * la usano la galleria, il backup in background e il caricatore delle immagini.
 */
class Server private constructor(private val context: Context) {
    private val sp = context.getSharedPreferences("server", Context.MODE_PRIVATE)
    val store = Store(context)
    private val syncing = Mutex()
    /** Le copie di ciò che è protetto sono state cercate fino in fondo. */
    @Volatile private var settled = false

    /** Null quando l'app mostra solo il telefono. */
    var config by mutableStateOf(load())
        private set
    /** Ultimo problema col server; null se tutto bene. */
    var problem by mutableStateOf<String?>(null)
    /** Cartella dell'account sul server e spazio libero, per le opzioni. */
    var folder by mutableStateOf("")
        private set
    var free by mutableStateOf(0L)
        private set
    /** Sul server la sezione protetta è attiva; null se è di una versione che non la conosce. */
    var vault by mutableStateOf(sp.getString("vault", null)?.toBoolean())
        private set
    /** Fa leggere nella sezione protetta mentre è aperta. Solo in memoria. */
    @Volatile private var pass: String? = null

    fun knowVault(on: Boolean?) {
        if (vault == on) return
        vault = on
        sp.edit().putString("vault", on?.toString()).apply()
    }

    val lastUrl: String get() = sp.getString("url", "").orEmpty()
    val lastUsername: String get() = sp.getString("username", "").orEmpty()

    /** Cartelle del telefono da salvare, per nome in minuscolo. La fotocamera c'è sempre. */
    var folders by mutableStateOf(sp.getStringSet("folders", emptySet())!! + CAMERA)
        private set
    /** Tutte le cartelle del telefono, anche quelle che nasceranno dopo. La scelta in [folders] resta per quando si toglie. */
    var everything by mutableStateOf(sp.getBoolean("everything", false))
        private set
    /** Il backup automatico è in pausa finché non lo si riprende. */
    var paused by mutableStateOf(sp.getBoolean("paused", false))
        private set
    /** Backup anche con i dati mobili. */
    var mobile by mutableStateOf(sp.getBoolean("mobile", false))
        private set

    fun chooseFolders(names: Set<String>, all: Boolean) {
        folders = names + CAMERA
        everything = all
        sp.edit().putStringSet("folders", folders).putBoolean("everything", all).apply()
    }

    /** La cartella di [m] è tra quelle da salvare. */
    fun saves(m: Media) = everything || m.bucket.lowercase() in folders

    fun pause(on: Boolean) {
        paused = on
        sp.edit().putBoolean("paused", on).apply()
    }

    fun allowMobile(on: Boolean) {
        mobile = on
        sp.edit().putBoolean("mobile", on).apply()
    }

    /** Entra, o crea l'account quando c'è [invite], e ricomincia da zero con la libreria di quell'account. */
    suspend fun connect(input: String, username: String, password: String, invite: String?) {
        val url = normalizeUrl(input)
        val body = JSONObject().put("username", username.trim()).put("password", password)
        if (invite != null) body.put("invite", invite.trim())
        val token = withContext(Dispatchers.IO) {
            http(url, if (invite != null) "/api/register" else "/api/login", "POST", null) { c ->
                c.send(body)
                c.check()
                c.given(SESSION) ?: throw ServerException("Il server non ha aperto la sessione: è davvero D Gallery?")
            }
        }
        withContext(Dispatchers.IO) { store.clear(); forgetPeople() }
        problem = null
        knowVault(null)
        sp.edit().putString("url", url).putString("username", username.trim()).putString("token", SecretBox.encrypt(token)).apply()
        config = load()
    }

    /** La galleria torna solo quella del telefono. Sul NAS resta tutto. */
    suspend fun disconnect() {
        runCatching { post("/api/logout", JSONObject()) }
        sp.edit().remove("token").apply()
        pause(false)
        config = null
        pass = null
        problem = null
        knowVault(null)
        withContext(Dispatchers.IO) { forgetPeople(); store.clear() }
    }

    // ---------- libreria ----------

    /** Manda i preferiti in attesa, poi chiede cosa è cambiato. */
    suspend fun sync() = syncing.withLock {
        val c = config ?: return@withLock
        withContext(Dispatchers.IO) {
            try {
                store.hearts().entries.groupBy({ it.value }, { it.key }).forEach { (on, ids) ->
                    ids.chunked(1000).forEach { part ->
                        post("/api/favorite", JSONObject().put("ids", JSONArray(part)).put("on", on))
                        part.forEach { store.hearted(it, on) }
                    }
                }
                val since = store.revision?.let { "?since=$it" }.orEmpty()
                var faces = ""
                val before = store.items()
                var changed = http(c.url, "/api/state$since", "GET", c.token) { conn ->
                    conn.check()
                    JsonReader(conn.inputStream.bufferedReader()).use { json -> store.apply(json) { f, n, r, v -> folder = f; free = n; faces = r; knowVault(v) } }
                }
                // Un server più vecchio non dice nulla: ogni telefono tiene i suoi gruppi.
                if (faces.isNotEmpty() && faces != people()?.revision) {
                    val text = http(c.url, "/api/faces?phone=1", "GET", c.token) { conn -> conn.check(); conn.inputStream.bufferedReader().use { it.readText() } }
                    val fresh = People.parse(text)
                    if (config == c) { peopleFile.writeText(text); known = fresh; changed = true }
                }
                problem = null
                if (config == c && changed) store.changed()
                if (config == c && (changed || !settled)) leftovers(before, c.url)
            } catch (e: Exception) {
                if (e !is ServerException && e !is IllegalStateException && e !is org.json.JSONException) throw e
                val told = e as? ServerException ?: ServerException("Risposta non valida: è davvero un server D Gallery?")
                problem = told.message
                throw told
            }
        }
    }

    /** Ciò che la libreria non ha più sparisce anche da questo telefono: le immagini in cache, e se è stato protetto le copie nella galleria. */
    private suspend fun leftovers(before: List<Item>, url: String) {
        settled = false
        val now = store.items()
        val ids = now.mapTo(HashSet()) { it.id }
        val gone = before.filter { it.id !in ids }
        if (gone.isNotEmpty()) SingletonImageLoader.get(context).run {
            gone.forEach { i -> media(i, url).run { listOf("$tile", "$screen", "$screen&large=1", "$uri").forEach { diskCache?.remove(it) } } }
            memoryCache?.clear()
        }
        val here = now.mapTo(HashSet()) { it.hash }
        val links = store.links()
        links.forEach { (key, link) -> if (link.state == Link.PROTECTED && link.hash in here) store.link(key, link.copy(state = "")) }
        // Quelle in attesa del backup si chiedono di nuovo: sono poche, e un altro dispositivo può averle protette.
        val unknown = links.filterValues { it.state.isEmpty() && it.hash !in here }
        if (unknown.isEmpty() || vault != true) { settled = true; return }
        val states = check(unknown.values.map { it.hash })
        val hidden = unknown.filterValues { states.optJSONObject(it.hash)?.optBoolean("protected") == true }
        hidden.forEach { (key, link) -> store.link(key, link.copy(state = Link.PROTECTED)) }
        if (hidden.isNotEmpty()) store.changed()
        settled = true
    }

    // ---------- sezione protetta ----------

    suspend fun vaultItems(): List<Media> = withContext(Dispatchers.IO) {
        val c = config ?: throw ServerException("Non collegato")
        val items = http(c.url, "/api/vault/items", "GET", c.token) { conn -> conn.check(); JSONObject(conn.inputStream.bufferedReader().use { it.readText() }) }.getJSONArray("items")
        List(items.length()) { n ->
            items.getJSONObject(n).run {
                // Gli id della sezione protetta sono negativi: non si confondono mai con quelli della libreria.
                val id = getLong("id")
                Media("p${-id}", Uri.parse("${c.url}/api/vault/${-id}/file?v=${getString("hash").take(12)}"), getString("name"), getBoolean("video"), getLong("date"), "", getString("album"),
                    getInt("width"), getInt("height"), getLong("size"), getLong("duration"), getString("mime"), server = id, remote = true, place = if (isNull("place")) "" else getString("place"))
            }
        }.sortedByDescending { it.date }
    }

    /** Da subito qui non si legge più niente, anche se il server non risponde. */
    suspend fun leaveVault() {
        val c = config
        val old = pass ?: return
        pass = null
        if (c != null) withContext(Dispatchers.IO) {
            runCatching { http(c.url, "/api/vault/lock", "POST", c.token) { conn -> conn.setRequestProperty("Cookie", "$SESSION=${c.token}; $VAULT_PASS=$old"); conn.send(JSONObject()); conn.check() } }
        }
    }

    // ---------- persone e animali ----------

    /** Fuori dai backup di Android, come i volti trovati dal telefono. */
    private val peopleFile = File(context.noBackupFilesDir, "persone.json")
    @Volatile private var known: People? = null

    /** Le persone e gli animali come li sa il server; null senza server, o se è di una versione che non li tiene. */
    @Synchronized fun people(): People? = if (config == null) null
        else known ?: peopleFile.takeIf { it.exists() }?.let { f -> runCatching { People.parse(f.readText()) }.getOrNull() }?.also { known = it }

    private fun forgetPeople() { known = null; peopleFile.delete() }

    /** Quello che questo telefono ha visto nelle foto con questi id. */
    suspend fun teach(photos: List<Pair<Long, List<Seen>>>) {
        post("/api/faces", JSONObject().put("photos", JSONArray(photos.map { (id, faces) ->
            JSONObject().put("id", id).put("faces", JSONArray(faces.map {
                JSONObject().put("animal", it.animal).put("name", it.name).put("box", JSONArray(it.box.map(Float::toDouble))).put("vector", People.pack(it.vector))
            }))
        })))
    }

    /** Ritorna l'id che resta: due gruppi con lo stesso nome diventano uno. */
    suspend fun rename(subject: Long, name: String): Long = post("/api/faces/$subject/name", JSONObject().put("name", name)).getLong("id").also { sync() }

    /** Chi c'è in questa foto e dove, da sinistra a destra. */
    suspend fun spotted(media: Long): List<Spotted> = withContext(Dispatchers.IO) {
        val c = config ?: return@withContext emptyList()
        val found = http(c.url, "/api/media/$media/faces", "GET", c.token) { conn -> conn.check(); JSONArray(conn.inputStream.bufferedReader().use { it.readText() }) }
        List(found.length()) { found.getJSONObject(it) }.map { f ->
            val box = f.getJSONArray("box")
            Spotted(-f.getLong("subject"), f.getBoolean("animal"), f.getString("name"), FloatArray(4) { box.getDouble(it).toFloat() })
        }
    }

    /** In questa foto non è [from] ma [to], o chi ha questo nome, o qualcuno di nuovo. Ritorna di chi è ora il volto. */
    suspend fun move(media: Long, from: Long, to: Long?, name: String): Long =
        post("/api/media/$media/faces", JSONObject().put("from", from).apply { if (to != null) put("to", to) else put("name", name) }).getLong("id").also { sync() }

    suspend fun clearFaces() { post("/api/faces/clear", JSONObject()); sync() }

    /** Cestino, ripristino o eliminazione sul server. */
    suspend fun act(path: String, ids: List<Long>) {
        if (ids.isEmpty()) return
        ids.chunked(1000).forEach { post(path, JSONObject().put("ids", JSONArray(it))) }
        sync()
    }

    /** Cosa ha il server di questi file, per impronta. "ok" vuol dire che il file è sul disco adesso. */
    suspend fun check(hashes: Collection<String>): JSONObject {
        val all = JSONObject()
        hashes.distinct().chunked(200).forEach { part ->
            val found = post("/api/check", JSONObject().put("hashes", JSONArray(part)))
            found.keys().forEach { all.put(it, found.get(it)) }
        }
        return all
    }

    /**
     * Manda un file, da dove il server era arrivato. Il server lo accetta solo se il contenuto ha proprio [hash].
     * [progress] riceve i byte mandati e può interrompere lanciando un'eccezione.
     */
    suspend fun upload(m: Media, hash: String, size: Long, from: Long, favorite: Boolean, open: () -> InputStream, path: String = "/api/upload", progress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val c = config ?: throw ServerException("Non collegato")
        var offset = from
        repeat(3) { attempt ->
            val query = listOf("name" to m.name, "album" to m.bucket, "size" to size, "date" to m.date, "hash" to hash, "offset" to offset, "favorite" to if (favorite) 1 else 0)
                .joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v.toString(), "UTF-8") }
            try {
                return@withContext http(c.url, "$path?$query", "POST", c.token) { conn ->
                    // Alla fine il server rilegge il file dal disco: per un video lungo serve tempo.
                    conn.readTimeout = 600_000
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/octet-stream")
                    conn.setFixedLengthStreamingMode(size - offset)
                    val input = try { open().also { it.skipAll(offset) } } catch (e: Exception) { throw UnreadableException(e) }
                    input.use {
                        val out = conn.outputStream
                        val buffer = ByteArray(256 * 1024)
                        var sent = offset
                        while (sent < size) {
                            val n = try { it.read(buffer, 0, minOf(buffer.size.toLong(), size - sent).toInt()) } catch (e: IOException) { throw UnreadableException(e) }
                            if (n < 0) throw UnreadableException(IOException("file accorciato"))
                            out.write(buffer, 0, n)
                            sent += n
                            progress(sent)
                        }
                        out.close()
                    }
                    conn.check()
                }
            } catch (e: ServerException) {
                // Un invio di prima è arrivato più avanti, o più indietro, di quanto sapevamo.
                if (e.status != 409 || attempt == 2) throw e
                offset = e.body?.optLong("offset") ?: 0
            }
        }
    }

    /** L'originale dal server. */
    suspend fun download(m: Media, out: java.io.OutputStream) = withContext(Dispatchers.IO) {
        open(m.uri, null) { conn -> conn.check(); conn.inputStream.use { it.copyTo(out, 256 * 1024) } }
    }

    /** Una richiesta aperta verso un file del server, per la presentazione: chi la riceve la chiude leggendola fino in fondo. */
    fun stream(uri: Uri, range: String?): HttpURLConnection {
        val c = config ?: throw ServerException("Non collegato")
        require(uri.toString().startsWith(c.url + "/"))
        return connection(c.url, uri.toString().removePrefix(c.url), "GET", c.token).apply {
            setRequestProperty("Accept-Encoding", "identity")
            if (range != null) setRequestProperty("Range", range)
        }
    }

    private fun <T> open(uri: Uri, range: String?, use: (HttpURLConnection) -> T): T {
        val conn = stream(uri, range)
        try { return use(conn) } catch (e: IOException) { throw unreachable(e) } finally { conn.disconnect() }
    }

    /** Il cookie della sessione, solo verso il server. */
    fun headers(uri: Uri): Map<String, String> = cookie(uri.toString())?.let { mapOf("Cookie" to it) }.orEmpty()
    fun cookie(url: String): String? = config?.takeIf { url.startsWith(it.url + "/") }?.let { cookies(url.removePrefix(it.url), it.token) }
    private fun cookies(path: String, token: String) = "$SESSION=$token" + (pass?.takeIf { path.startsWith("/api/vault/") }?.let { "; $VAULT_PASS=$it" } ?: "")

    /** Una foto del server come la mostra la galleria. */
    fun media(i: Item): Media? = config?.let { media(i, it.url) }

    // ---------- HTTP ----------

    internal suspend fun post(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val c = config ?: throw ServerException("Non collegato")
        http(c.url, path, "POST", c.token) { conn ->
            // Mettere al sicuro o riportare indietro un video lungo prende tempo.
            if (path.startsWith("/api/vault/")) conn.readTimeout = 600_000
            conn.send(body)
            conn.check()
            conn.given(VAULT_PASS)?.let { pass = it }
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        }
    }

    private fun <T> http(base: String, path: String, method: String, token: String?, use: (HttpURLConnection) -> T): T {
        val conn = connection(base, path, method, token)
        try { return use(conn) }
        catch (e: IOException) {
            // Il server può rispondere (spazio finito, formato non accettato) prima di aver letto tutto il file.
            if (method == "POST") runCatching { conn.responseCode }.getOrNull()?.takeIf { it >= 400 }?.let { conn.check() }
            throw unreachable(e)
        }
        finally { conn.disconnect() }
    }

    private fun connection(base: String, path: String, method: String, token: String?) = (URL(base + path).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 10_000
        readTimeout = 60_000
        instanceFollowRedirects = false
        if (token != null) setRequestProperty("Cookie", cookies(path, token))
    }

    private fun HttpURLConnection.given(cookie: String): String? = headerFields.filterKeys { it.equals("Set-Cookie", ignoreCase = true) }.values.flatten()
        .firstNotNullOfOrNull { Regex("$cookie=([^;]+)").find(it)?.groupValues?.get(1) }

    private fun HttpURLConnection.send(body: JSONObject) {
        setRequestProperty("Content-Type", "application/json")
        doOutput = true
        outputStream.use { it.write(body.toString().toByteArray()) }
    }

    private fun HttpURLConnection.check() {
        val code = responseCode
        if (code in 200..299) return
        val body = runCatching { JSONObject(errorStream.bufferedReader().use { it.readText() }) }.getOrNull()
        val message = body?.optString("error")?.takeIf { it.isNotBlank() }
        throw ServerException(when {
            code == 401 && message == "Accesso richiesto" -> "Sessione scaduta: scollega il server ed entra di nuovo"
            message != null -> message
            code in 300..399 -> "Il server risponde con un reindirizzamento: controlla l'indirizzo (http o https, porta)"
            else -> "Errore del server ($code)"
        }, code, body)
    }

    private fun unreachable(e: IOException) = ServerException(
        if (e is javax.net.ssl.SSLException) "Certificato HTTPS non valido: controlla l'indirizzo"
        else "Server non raggiungibile: controlla la connessione (e Tailscale)")

    private fun load(): ServerConfig? {
        val url = sp.getString("url", null)?.takeIf { it.isNotBlank() } ?: return null
        val token = sp.getString("token", null)?.let { SecretBox.decrypt(it) } ?: return null
        return ServerConfig(url, sp.getString("username", "").orEmpty(), token)
    }

    companion object {
        private const val SESSION = "dgallery_session"
        private const val VAULT_PASS = "dgallery_vault"
        const val CAMERA = "camera"

        @Volatile private var instance: Server? = null
        fun get(context: Context): Server = instance ?: synchronized(this) {
            instance ?: Server(context.applicationContext).also { instance = it }
        }

        /** "casaos.tail1234.ts.net:10000" → "https://casaos.tail1234.ts.net:10000", senza la barra finale. */
        fun normalizeUrl(input: String): String {
            val trimmed = input.trim().trimEnd('/')
            return if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) trimmed else "https://$trimmed"
        }

        fun media(i: Item, url: String) = Media(
            key = "s${i.id}", uri = Uri.parse("$url/api/media/${i.id}/file?v=${i.hash.take(12)}"), name = i.name, video = i.video, date = i.date,
            bucketId = "", bucket = i.album.ifEmpty { "Senza album" }, width = i.width, height = i.height, size = i.size, duration = i.duration, mime = i.mime,
            expires = if (i.trashedAt > 0) i.trashedAt + 30 * 86_400_000L else 0, server = i.id, remote = true, screenshot = i.screenshot, place = i.place, look = i.look, quality = i.quality, text = i.text)

        /**
         * Telefono e server insieme: ogni foto compare una volta sola. Se sta in tutti e due si mostra quella del telefono,
         * con l'id che ha sul server. Il confronto è sul contenuto; finché un file non è stato letto, nome e dimensione
         * bastano per non mostrarlo doppio, ma non per dire che è al sicuro.
         */
        fun merge(phone: List<Media>, bin: List<Media>, links: Map<String, Link>, items: List<Item>, url: String): Pair<List<Media>, List<Media>> {
            val kept = HashMap<String, Item>()
            val trashed = HashMap<String, Item>()
            for (i in items) (if (i.trashedAt > 0) trashed else kept)[i.hash] = i
            fun hash(m: Media) = links[m.key]?.takeIf { it.of(m) }?.hash
            // Gli album si uniscono per nome, come le cartelle sul NAS.
            fun Media.named() = copy(bucketId = "nome:" + bucket.lowercase())
            val shown = HashSet<Long>()
            val unread = HashSet<Pair<String, Long>>()
            val all = ArrayList<Media>(phone.size + items.size)
            for (m in phone) {
                val h = hash(m)
                val item = h?.let { kept[it] }
                if (h == null) unread += m.name.lowercase() to m.size
                if (item != null) shown += item.id
                // La data del server è quella data dal telefono al primo backup: resta anche dopo averla riscaricata.
                all += (if (item != null) m.copy(server = item.id, date = item.date, screenshot = m.screenshot || item.screenshot, place = item.place.ifEmpty { m.place },
                    look = item.look.ifEmpty { m.look }, quality = if (item.look.isEmpty()) m.quality else item.quality, text = item.text.ifEmpty { m.text }) else m).named()
            }
            for (i in kept.values) if (i.id !in shown && (i.name.lowercase() to i.size) !in unread) all += media(i, url).named()
            // Scatti dello stesso istante restano nello stesso ordine anche quando passano sul NAS.
            all.sortWith(compareByDescending<Media> { it.date }.thenBy { it.name })

            val binned = HashSet<Long>()
            val out = ArrayList<Media>()
            for (m in bin) {
                val item = hash(m)?.let { trashed[it] }
                if (item != null) binned += item.id
                out += if (item != null) m.copy(server = item.id) else m
            }
            for (i in trashed.values) if (i.id !in binned) out += media(i, url).named()
            out.sortByDescending { it.date }
            return all to out
        }
    }
}

private fun InputStream.skipAll(n: Long) {
    var left = n
    while (left > 0) {
        val s = skip(left)
        if (s <= 0) { if (read() < 0) throw IOException("file accorciato"); left-- } else left -= s
    }
}
