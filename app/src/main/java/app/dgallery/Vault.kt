package app.dgallery

import android.app.Activity
import android.app.KeyguardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.SystemClock
import android.os.storage.StorageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.system.ErrnoException
import android.system.OsConstants
import android.util.AtomicFile
import android.util.Base64
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.math.BigInteger
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Un problema da raccontare a chi usa la sezione protetta. Senza testo: ha rinunciato lui. */
class VaultException(message: String) : Exception(message)

/**
 * Dove stanno le foto protette, sempre cifrate: sul NAS, uguali per tutti i dispositivi, oppure solo su questo telefono
 * per chi il NAS non ce l'ha. Si legge e si scrive solo tra [open] e [close].
 */
interface Safe {
    val name: String
    /** È stata attivata. */
    val set: Boolean
    /** Per eliminarla serve la password dell'account. */
    val password: Boolean
    suspend fun create(pin: String)
    suspend fun open(pin: String)
    /** Con ciò che ha dato [secret], custodito dietro l'impronta. */
    suspend fun open(secret: ByteArray)
    suspend fun close()
    suspend fun items(): List<Media>
    /** Porta dentro questi. In [inside] finiscono le impronte dei contenuti cifrati e riletti: solo di quelli si può togliere l'originale. */
    suspend fun add(items: List<Media>, inside: MutableSet<String>, step: (Int) -> Unit)
    /** Quali di queste impronte sono qui dentro adesso. */
    suspend fun holds(prints: Set<String>): Set<String>
    suspend fun restore(items: List<Media>)
    suspend fun erase(items: List<Media>)
    suspend fun changePin(current: String, pin: String)
    suspend fun secret(): ByteArray
    /** L'impronta non apre più. */
    suspend fun forgetSecret()
    suspend fun destroy(password: String)
}

/** La sezione protetta del server: le chiavi e i file cifrati stanno là (PWA/server/src/vault.ts). */
class NasSafe(private val context: Context, private val server: Server) : Safe {
    private val sp = context.getSharedPreferences("protetta", Context.MODE_PRIVATE)
    override val name = "NAS"
    override val set get() = server.vault == true
    override val password = true

    private suspend fun post(path: String, vararg body: Pair<String, Any>) =
        server.post("/api/vault/$path", JSONObject().apply { body.forEach { (k, v) -> put(k, v) } })
    private fun ids(items: List<Media>) = JSONArray(items.map { -it.server })

    override suspend fun create(pin: String) { post("setup", "pin" to pin); server.knowVault(true) }
    override suspend fun open(pin: String) { post("open", "pin" to pin) }
    override suspend fun open(secret: ByteArray) { post("open", "device" to sp.getString("device", "")!!, "secret" to b64(secret)) }
    override suspend fun close() = server.leaveVault()
    override suspend fun items() = server.vaultItems()

    override suspend fun add(items: List<Media>, inside: MutableSet<String>, step: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val (there, here) = items.partition { it.server > 0 }
        val prints = server.store.items().associate { it.id to it.hash }
        var done = 0
        there.chunked(10).forEach { part ->
            post("add", "ids" to JSONArray(part.map { it.server }))
            inside += holds(part.mapNotNullTo(HashSet()) { prints[it.server] })
            done += part.size
            step(done)
        }
        here.forEach { m ->
            try {
                val hash = Backup.print(context, m)
                server.upload(m, hash, Backup.length(context, m), 0, false, { Backup.open(context, m) }, path = "/api/vault/upload") {}
                inside += holds(setOf(hash))
            } catch (_: UnreadableException) { }
            step(++done)
        }
    }

    override suspend fun holds(prints: Set<String>): Set<String> = if (prints.isEmpty()) emptySet() else
        server.check(prints).let { states -> prints.filterTo(HashSet()) { states.optJSONObject(it)?.optBoolean("protected") == true } }

    override suspend fun restore(items: List<Media>) { items.chunked(10).forEach { post("restore", "ids" to ids(it)) } }
    override suspend fun erase(items: List<Media>) { post("erase", "ids" to ids(items)) }
    override suspend fun changePin(current: String, pin: String) { post("pin", "current" to current, "pin" to pin) }

    override suspend fun secret(): ByteArray {
        val secret = random(32)
        val id = post("device", "name" to Build.MODEL, "secret" to b64(secret)).getString("id")
        sp.edit().putString("device", id).apply()
        return secret
    }

    override suspend fun forgetSecret() {
        val id = sp.getString("device", null) ?: return
        sp.edit().remove("device").apply()
        post("device/remove", "id" to id)
    }

    override suspend fun destroy(password: String) { post("destroy", "password" to password); server.knowVault(false) }
}

/**
 * La sezione protetta di chi non ha un NAS. Una chiave a caso cifra i file; la chiave si apre solo con il PIN insieme a
 * un'altra che non esce dall'Android Keystore: copiare i file su un computer per provarci tutti i PIN non serve a niente.
 * Sta fuori dai backup di Android: se si disinstalla l'app, si perde.
 *
 * Per ogni elemento: "<id>.foto" il file, "<id>.mini" la miniatura, "<id>.dati" nome, data e il resto.
 */
class PhoneSafe internal constructor(private val context: Context, private val dir: File = File(context.noBackupFilesDir, "protetti"),
    private val clock: () -> Long = SystemClock::elapsedRealtime) : Safe {
    override val name = "Telefono"
    override val password = false
    private val lock = AtomicFile(File(dir, "chiave.json"))
    override var set by mutableStateOf(lock.baseFile.exists())
        private set

    private class Open(val master: ByteArray) {
        val file = derive("file")
        val seal = derive("seal")
        private fun derive(use: String) = SecretKeySpec(Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(master, "HmacSHA256")) }.doFinal(use.toByteArray()), "AES")
    }
    @Volatile private var open: Open? = null
    private fun needOpen() = open ?: throw VaultException("La sezione protetta è chiusa")
    /** Una modifica alla volta. */
    private val busy = Mutex()

    // ---------- chiavi ----------

    private fun read() = JSONObject(String(lock.readFully()))
    private fun write(json: JSONObject) {
        dir.mkdirs()
        val out = lock.startWrite()
        try { out.write(json.toString().toByteArray()); lock.finishWrite(out) } catch (e: Exception) { lock.failWrite(out); throw e }
    }

    private fun stretch(pin: String, salt: ByteArray) =
        SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, 200_000, 256)).encoded, "AES")

    private fun locked(pin: String, master: ByteArray): JSONObject {
        val salt = random(16)
        return JSONObject().put("salt", b64(salt)).put("box", SecretBox.encrypt(b64(seal(stretch(pin, salt), master))))
    }

    /** La chiave, con il PIN. Dopo qualche errore ogni prova aspetta di più, anche dopo un riavvio; l'ora del telefono non c'entra. */
    @Synchronized private fun master(pin: String): ByteArray {
        val json = read()
        val now = clock()
        val wait = json.optLong("wait")
        // Dopo un riavvio l'orologio riparte da zero: l'attesa ricomincia.
        if (now < json.optLong("since")) write(json.put("since", now))
        val left = (wait - (now - json.optLong("since"))) / 1000
        if (left > 0) throw VaultException("Troppi tentativi: riprova tra " + if (left < 90) "$left secondi" else "${(left + 59) / 60} minuti")
        val count = json.optInt("count") + 1
        // Si conta prima di provare: chiudere l'app a metà non regala un tentativo.
        write(json.put("count", count).put("since", now).put("wait", if (count < 5) 0 else minOf(3600L, 30L shl minOf(count - 5, 7)) * 1000))
        val box = SecretBox.decrypt(json.getString("box")) ?: throw VaultException("La chiave di questo telefono non c’è più: le foto protette non si possono aprire")
        val master = try { unseal(stretch(pin, unb64(json.getString("salt"))), unb64(box)) } catch (_: java.security.GeneralSecurityException) { throw VaultException("PIN sbagliato") }
        write(json.apply { remove("count"); remove("since"); remove("wait") })
        return master
    }

    override suspend fun create(pin: String) = withContext(Dispatchers.IO) {
        checkPin(pin)
        check(!set)
        val master = random(32)
        write(locked(pin, master))
        set = true
        open = Open(master)
    }

    override suspend fun open(pin: String) = withContext(Dispatchers.IO) { open(master(pin)) }

    override suspend fun open(secret: ByteArray) = withContext(Dispatchers.IO) {
        open = Open(secret)
        // Quello che si è interrotto a metà: senza i suoi dati un file non conta, e il suo originale è ancora in galleria.
        if (busy.tryLock()) try {
            val names = dir.list().orEmpty()
            names.filter { !it.endsWith(".json") && (it.endsWith(".part") || "${it.substringBefore('.')}.dati" !in names) && !it.startsWith("chiave") }.forEach { File(dir, it).delete() }
        } finally { busy.unlock() }
    }

    override suspend fun close() { open = null }
    override suspend fun secret() = needOpen().master
    override suspend fun forgetSecret() = Unit

    override suspend fun changePin(current: String, pin: String) = withContext(Dispatchers.IO) {
        checkPin(pin)
        write(locked(pin, master(current)))
    }

    override suspend fun destroy(password: String) = withContext(Dispatchers.IO) {
        open = null
        lock.delete()
        dir.deleteRecursively()
        set = false
    }

    // ---------- file ----------

    private fun file(id: Long, kind: String) = File(dir, "$id.$kind")
    private fun Media.id() = key.drop(1).toLong()
    private fun data(key: Open, id: Long) = JSONObject(String(unseal(key.seal, file(id, "dati").readBytes())))
    private fun all(key: Open) = dir.list().orEmpty().filter { it.endsWith(".dati") }.mapNotNull { name ->
        val id = name.substringBefore('.').toLong()
        runCatching { id to data(key, id) }.getOrNull()
    }

    override suspend fun items() = withContext(Dispatchers.IO) {
        all(needOpen()).map { (id, d) ->
            Media("p$id", Uri.parse("content://$AUTHORITY/$id/file?"), d.getString("name"), d.getBoolean("video"), d.getLong("date"), "", d.getString("bucket"),
                d.getInt("width"), d.getInt("height"), d.getLong("size"), d.getLong("duration"), d.getString("mime"), place = d.getString("place"))
        }.sortedByDescending { it.date }
    }

    override suspend fun holds(prints: Set<String>) = withContext(Dispatchers.IO) { all(needOpen()).mapTo(HashSet()) { it.second.getString("hash") }.apply { retainAll(prints) } }

    override suspend fun add(items: List<Media>, inside: MutableSet<String>, step: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val key = needOpen()
        busy.withLock {
            val here = all(key).mapTo(HashSet()) { it.second.getString("hash") }
            items.forEachIndexed { i, m ->
                try {
                    val hash = Backup.print(context, m)
                    if (hash !in here) keep(key, m, hash)
                    here += hash
                    inside += hash
                } catch (_: UnreadableException) { }
                step(i + 1)
            }
        }
    }

    /** Cifra una copia, la rilegge, e solo allora la conta. */
    private suspend fun keep(key: Open, m: Media, hash: String) {
        if (dir.usableSpace < m.size + 100_000_000) throw VaultException("Spazio insufficiente sul telefono")
        val id = SecureRandom().nextLong() ushr 1
        val parts = listOf("foto", "mini", "dati").map { file(id, "$it.part") to file(id, it) }
        try {
            val (foto, mini, dati) = parts.map { it.first }
            encrypt(key, foto) { out -> Backup.open(context, m).use { it.copyTo(out, 256 * 1024) } }
            if (decrypted(key, foto).use(::sha256) != hash) throw VaultException("${m.name} non è stata cifrata bene: resta in galleria")
            picture(context, m, 512)?.let { small -> encrypt(key, mini) { small.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
            dati.writeBytes(seal(key.seal, JSONObject().put("name", m.name).put("video", m.video).put("date", m.date).put("bucket", m.bucket).put("width", m.width).put("height", m.height)
                .put("size", foto.length() - BLOCK).put("duration", m.duration).put("mime", m.mime).put("place", m.place).put("hash", hash).toString().toByteArray()))
            RandomAccessFile(dati, "rw").use { it.fd.sync() }
            // I dati per ultimi: senza, la foto qui non esiste.
            parts.forEach { (part, file) -> check(part.renameTo(file) || !part.exists()) }
        } catch (e: Throwable) {
            parts.forEach { (part, file) -> part.delete(); file.delete() }
            throw e
        }
    }

    /** Torna in galleria, nella cartella da cui veniva. */
    override suspend fun restore(items: List<Media>) = withContext(Dispatchers.IO) {
        val key = needOpen()
        busy.withLock {
            items.forEach { m ->
                val hash = data(key, m.id()).getString("hash")
                saveCopy(context, m) { out ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    decrypted(key, file(m.id(), "foto")).use { it.copyTo(java.security.DigestOutputStream(out, digest), 256 * 1024) }
                    if (hex(digest.digest()) != hash) throw VaultException("${m.name} non si legge più bene: resta qui")
                }
                remove(m.id())
            }
        }
    }

    override suspend fun erase(items: List<Media>) = withContext(Dispatchers.IO) { needOpen(); busy.withLock { items.forEach { remove(it.id()) } } }

    private fun remove(id: Long) = listOf("dati", "foto", "mini").forEach { file(id, it).delete() }

    // AES in modalità CTR: un video si può leggere da qualunque punto senza decifrarlo dall'inizio. In testa al file c'è il contatore di partenza.
    private fun encrypt(key: Open, file: File, write: (OutputStream) -> Unit) = file.outputStream().use { out ->
        val iv = random(BLOCK)
        out.write(iv)
        CipherOutputStream(object : java.io.FilterOutputStream(out) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() { out.flush(); out.fd.sync() }
        }, counter(key, iv, 0, Cipher.ENCRYPT_MODE)).use(write)
    }

    private fun decrypted(key: Open, file: File): InputStream {
        val input = file.inputStream()
        val iv = ByteArray(BLOCK)
        java.io.DataInputStream(input).readFully(iv)
        return CipherInputStream(input, counter(key, iv, 0, Cipher.DECRYPT_MODE))
    }

    private fun counter(key: Open, iv: ByteArray, block: Long, mode: Int): Cipher {
        val sum = BigInteger(1, iv).add(BigInteger.valueOf(block)).toByteArray()
        val at = ByteArray(BLOCK) { i -> sum.getOrElse(sum.size - BLOCK + i) { 0 } }
        return Cipher.getInstance("AES/CTR/NoPadding").apply { init(mode, key.file, IvParameterSpec(at)) }
    }

    /** Il file in chiaro per chi lo mostra, un pezzo alla volta e mai sul disco. Quando la sezione si chiude smette di leggersi. */
    internal fun serve(uri: Uri): ParcelFileDescriptor {
        val (id, kind) = uri.pathSegments
        val key = open ?: throw FileNotFoundException("chiusa")
        val source = RandomAccessFile(file(id.toLong(), if (kind == "thumb") "mini" else "foto"), "r")
        val iv = ByteArray(BLOCK).also(source::readFully)
        return context.getSystemService(StorageManager::class.java).openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, object : ProxyFileDescriptorCallback() {
            override fun onGetSize() = source.length() - BLOCK
            override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                if (open !== key) throw ErrnoException("read", OsConstants.EACCES)
                val skip = (offset % BLOCK).toInt()
                val want = minOf((size + skip).toLong(), onGetSize() - offset + skip).toInt()
                if (want <= skip) return 0
                val chunk = ByteArray(want)
                source.seek(BLOCK + offset - skip)
                source.readFully(chunk)
                counter(key, iv, offset / BLOCK, Cipher.DECRYPT_MODE).doFinal(chunk).copyInto(data, 0, skip)
                return want - skip
            }
            override fun onRelease() = source.close()
        }, reader)
    }

    internal fun type(uri: Uri): String? {
        val (id, kind) = uri.pathSegments
        return if (kind == "thumb") "image/jpeg" else open?.let { runCatching { data(it, id.toLong()).getString("mime") }.getOrNull() }
    }

    companion object {
        const val AUTHORITY = "app.dgallery.protetti"
        private const val BLOCK = 16
        private val reader by lazy { Handler(HandlerThread("protetti").apply { start() }.looper) }

        @Volatile private var instance: PhoneSafe? = null
        fun get(context: Context): PhoneSafe = instance ?: synchronized(this) { instance ?: PhoneSafe(context.applicationContext).also { instance = it } }

        /** Stesse regole di PWA/server/src/vault.ts. */
        internal fun checkPin(pin: String) {
            if (!Regex("\\d{6,12}").matches(pin)) throw VaultException("Il PIN deve avere da 6 a 12 cifre")
            val line = "01234567890123456789"
            if (pin.toSet().size == 1 || pin in line || pin in line.reversed()) throw VaultException("PIN troppo facile: evita cifre uguali o in fila")
        }

        /** AES-256-GCM: numero a caso, poi il contenuto. Con la chiave sbagliata non si apre. */
        private fun seal(key: SecretKey, content: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, key); iv + doFinal(content) }
        private fun unseal(key: SecretKey, sealed: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12))
            doFinal(sealed, 12, sealed.size - 12)
        }

        private fun sha256(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(256 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
            return hex(digest.digest())
        }
        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    }
}

private fun random(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }
private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
private fun unb64(text: String) = Base64.decode(text, Base64.NO_WRAP)

/** Dà alla galleria i file di [PhoneSafe], solo dentro l'app e solo mentre la sezione è aperta. */
class VaultProvider : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String) = PhoneSafe.get(context!!).serve(uri)
    override fun getType(uri: Uri) = PhoneSafe.get(context!!).type(uri)
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}

/**
 * Un segreto che si legge solo dopo l'impronta o il volto. La sua chiave non esce dall'Android Keystore, che la usa solo
 * se il sensore ha riconosciuto qualcuno, e la butta se sul telefono si registra un'altra impronta.
 */
class Body(context: Context, private val name: String) {
    private val file = File(context.noBackupFilesDir, "impronta-$name")
    var ready by mutableStateOf(file.exists())
        private set

    private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")

    @RequiresApi(28)
    suspend fun keep(activity: Activity, secret: ByteArray) {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder("$ALIAS$name", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true)
            .apply { if (Build.VERSION.SDK_INT >= 30) setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG) }.build())
        val cipher = confirm(activity, cipher().apply { init(Cipher.ENCRYPT_MODE, generator.generateKey()) }, "Conferma per aprirla così d’ora in poi")
        file.writeBytes(cipher.iv + cipher.doFinal(secret))
        ready = true
    }

    @RequiresApi(28)
    suspend fun read(activity: Activity): ByteArray {
        val sealed = file.readBytes()
        val cipher = cipher()
        try {
            val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey("$ALIAS$name", null) ?: throw KeyPermanentlyInvalidatedException()
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12))
        } catch (_: KeyPermanentlyInvalidatedException) {
            forget()
            throw VaultException("Sul telefono sono cambiate le impronte o i volti: entra con il PIN e riattivali")
        }
        return confirm(activity, cipher, "Apri").doFinal(sealed, 12, sealed.size - 12)
    }

    fun forget() {
        file.delete()
        ready = false
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("$ALIAS$name")
    }

    @RequiresApi(28)
    private suspend fun confirm(activity: Activity, cipher: Cipher, detail: String): Cipher = suspendCancellableCoroutine { done ->
        val signal = CancellationSignal()
        done.invokeOnCancellation { signal.cancel() }
        fun stop(message: String) { if (done.isActive) done.resumeWithException(VaultException(message)) }
        BiometricPrompt.Builder(activity).setTitle("Sezione protetta").setSubtitle(detail)
            .setNegativeButton("Annulla", activity.mainExecutor) { _, _ -> stop("") }.build()
            .authenticate(BiometricPrompt.CryptoObject(cipher), signal, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { if (done.isActive) done.resume(result.cryptoObject!!.cipher!!) }
                override fun onAuthenticationError(code: Int, text: CharSequence) =
                    stop(if (code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED) "" else text.toString())
            })
    }

    companion object {
        private const val ALIAS = "dgallery_body_"

        /** Il telefono ha un sensore affidabile, con almeno un'impronta o un volto registrati. */
        fun can(context: Context): Boolean = when {
            Build.VERSION.SDK_INT >= 30 -> context.getSystemService(BiometricManager::class.java).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
            Build.VERSION.SDK_INT == 29 -> @Suppress("DEPRECATION") (context.getSystemService(BiometricManager::class.java).canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS)
            Build.VERSION.SDK_INT == 28 -> context.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) && context.getSystemService(KeyguardManager::class.java).isDeviceSecure
            else -> false
        }
    }
}
