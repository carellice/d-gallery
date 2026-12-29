package app.dgallery

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** A che punto è il backup: [done] file su [total], e la parte già mandata del file in corso. */
data class Progress(val done: Int, val total: Int, val part: Float = 0f) {
    override fun toString() = "${minOf(done + 1, total)} di $total"
}

/**
 * Salva sul NAS le foto e i video delle cartelle scelte. Un file si considera salvato solo quando il server
 * ha riletto dal suo disco un contenuto con la stessa impronta di quello sul telefono.
 */
object Backup {
    /** Null quando è fermo. */
    var progress by mutableStateOf<Progress?>(null)
        private set
    private val running = Mutex()

    private const val HOURLY = "backup"
    private const val NOW = "backup-ora"

    /** Ogni ora e all'apertura dell'app, quando c'è la rete giusta. Da richiamare quando cambiano le scelte. */
    fun schedule(context: Context) {
        val server = Server.get(context)
        val work = WorkManager.getInstance(context)
        if (server.config == null || server.paused) {
            work.cancelUniqueWork(HOURLY)
            work.cancelUniqueWork(NOW)
            return
        }
        val rules = Constraints.Builder().setRequiredNetworkType(if (server.mobile) NetworkType.CONNECTED else NetworkType.UNMETERED).build()
        work.enqueueUniquePeriodicWork(HOURLY, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.HOURS).setConstraints(rules).build())
        // REPLACE solo se è ancora in attesa: potrebbe aspettare una rete che non serve più.
        work.enqueueUniqueWork(NOW, if (progress == null) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<BackupWorker>().setConstraints(rules).build())
    }

    /** Ferma anche il file in corso: alla ripresa continua da dove il server era arrivato. */
    fun pause(context: Context) {
        Server.get(context).pause(true)
        schedule(context)
    }

    /** Il backup sta aspettando il Wi-Fi. */
    fun waiting(context: Context): Boolean {
        val network = context.getSystemService(ConnectivityManager::class.java)
        return network.activeNetwork == null || !Server.get(context).mobile && network.isActiveNetworkMetered
    }

    /** I file da guardare: cambiati o mai letti nelle cartelle scelte, e quelli che sembrano già sul NAS anche se la cartella non è scelta. */
    internal fun todo(phone: List<Media>, links: Map<String, Link>, items: List<Item>, saves: (Media) -> Boolean): List<Media> {
        val known = items.mapTo(HashSet()) { it.hash }
        val alike = items.mapTo(HashSet()) { it.name.lowercase() to it.size }
        return phone.filter { m ->
            if (m.size <= 0) return@filter false
            val link = links[m.key]?.takeIf { it.of(m) }
            when {
                link == null -> saves(m) || (m.name.lowercase() to m.size) in alike
                link.state.isNotEmpty() || link.hash in known -> false
                else -> saves(m)
            }
        }
    }

    /** [only]: salva questi file anche se la cartella non è scelta o se erano stati eliminati dal NAS. */
    suspend fun run(context: Context, only: List<Media>? = null, show: suspend (Progress) -> Unit = {}) {
        val server = Server.get(context)
        if (server.config == null) return
        if (only == null && !running.tryLock()) return
        try {
            withContext(Dispatchers.IO) { work(context, server, only, show) }
        } catch (e: ServerException) {
            server.problem = e.message
            if (only != null) throw e
        } finally {
            if (only == null) { progress = null; running.unlock() }
            withContext(NonCancellable) { server.store.changed() }
        }
    }

    private suspend fun work(context: Context, server: Server, only: List<Media>?, show: suspend (Progress) -> Unit) {
        val store = server.store
        val job = coroutineContext
        server.sync()
        if (!Access.originals(context)) throw ServerException("Per il backup manca un permesso: tocca «Backup» nelle opzioni")
        val access = Access.of(context)
        val links = store.links()
        val list = only ?: todo(MediaStoreRepo.load(context, access.photos, access.clips), links, store.items(), server::saves)
        if (list.isEmpty()) return
        val hearts = context.getSharedPreferences("dgallery", Context.MODE_PRIVATE).getStringSet("favorites", emptySet())!!
        val sent = HashSet<String>()
        var done = 0
        var unread = 0
        suspend fun step(p: Progress) { if (only == null) progress = p; show(p) }
        step(Progress(0, list.size))
        for (part in list.chunked(20)) {
            val hashed = part.mapNotNull { m ->
                job.ensureActive()
                val link = links[m.key]?.takeIf { it.of(m) } ?: try { link(context, m) { job.ensureActive() } } catch (_: UnreadableException) { unread++; null }
                link?.let { m to it }
            }
            val states = server.check(hashed.map { it.second.hash })
            for ((m, link) in hashed) {
                val state = states.getJSONObject(link.hash)
                val heart = m.key in hearts
                when {
                    link.hash in sent -> Unit
                    state.getString("state") == "ok" -> if (heart) store.heart(state.getLong("id"), true)
                    state.getString("state") == "trashed" -> if (only != null) server.act("/api/restore", listOf(state.getLong("id")))
                    state.optBoolean("protected") -> store.link(m.key, link.copy(state = Link.PROTECTED))
                    state.getString("state") == "erased" && only == null -> store.link(m.key, link.copy(state = Link.ERASED))
                    only == null && !server.saves(m) -> Unit
                    else -> try {
                        val size = length(context, m)
                        server.upload(m, link.hash, size, state.optLong("offset"), heart, { open(context, m) }) { bytes ->
                            job.ensureActive()
                            if (only == null) progress = Progress(done, list.size, bytes.toFloat() / size)
                        }
                        sent += link.hash
                        if (link.state.isNotEmpty()) store.link(m.key, link.copy(state = ""))
                    } catch (_: UnreadableException) {
                        unread++
                    } catch (e: ServerException) {
                        when (e.status) {
                            415 -> store.link(m.key, link.copy(state = Link.REFUSED))
                            400, 422 -> { store.unlink(listOf(m.key)); unread++ } // cambiato mentre partiva: si rilegge la prossima volta
                            else -> throw e
                        }
                        if (only != null) throw e
                    }
                }
                step(Progress(++done, list.size))
            }
            server.sync()
        }
        if (unread > 0) server.problem = count(unread, "file non si legge", "file non si leggono") + ": riprovo al prossimo backup"
    }

    /**
     * Tra questi, quelli che si possono togliere dal telefono: il file è ancora quello letto dal backup e
     * il server conferma adesso di averlo sul disco.
     */
    suspend fun safe(context: Context, items: List<Media>): List<Media> = withContext(Dispatchers.IO) {
        val server = Server.get(context)
        val access = Access.of(context)
        val links = server.store.links()
        val now = MediaStoreRepo.load(context, access.photos, access.clips).associateBy { it.key }
        val sure = items.mapNotNull { m -> now[m.key]?.let { fresh -> links[m.key]?.takeIf { it.of(fresh) }?.let { fresh to it.hash } } }
        val states = server.check(sure.map { it.second })
        sure.filter { states.optJSONObject(it.second)?.optString("state") == "ok" }.map { it.first }
    }

    // ---------- file originali ----------

    /** I byte veri del file: senza questa richiesta Android toglie il luogo dalle foto. */
    internal fun original(m: Media) = if (Build.VERSION.SDK_INT >= 29 && m.uri.authority == MediaStore.AUTHORITY) MediaStore.setRequireOriginal(m.uri) else m.uri

    /** Legge tutto il file e se ne ricorda l'impronta. */
    private fun link(context: Context, m: Media, check: () -> Unit = {}) = Link(m.size, m.modified, hash(context, m, check), "").also { Server.get(context).store.link(m.key, it) }

    /** L'impronta di un file del telefono, letta di nuovo solo se è cambiato. */
    internal fun print(context: Context, m: Media): String = (Server.get(context).store.links()[m.key]?.takeIf { it.of(m) } ?: link(context, m)).hash

    internal fun open(context: Context, m: Media): InputStream = checkNotNull(context.contentResolver.openInputStream(original(m)))

    internal fun length(context: Context, m: Media): Long = try {
        context.contentResolver.openFileDescriptor(original(m), "r")!!.use { it.statSize }.also { check(it > 0) }
    } catch (e: Exception) { throw UnreadableException(e) }

    internal fun hash(context: Context, m: Media, check: () -> Unit = {}): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(256 * 1024)
        try {
            open(context, m).use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    check()
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { throw UnreadableException(e) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Il backup ad app chiusa. Con molto da mandare mostra una notifica, così Android non lo ferma dopo dieci minuti. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        var last = 0L
        var front = true
        Backup.run(applicationContext) { p ->
            val now = System.currentTimeMillis()
            if (front && now - last > 1000) {
                last = now
                // Da Android 12 in background non è permesso: si va avanti senza, e quello che manca parte la volta dopo.
                front = runCatching { setForeground(notice(p)) }.isSuccess
            }
        }
        return Result.success()
    }

    private fun notice(p: Progress): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("backup", "Backup sul NAS", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(applicationContext, 0, Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val pause = PendingIntent.getBroadcast(applicationContext, 0, Intent(applicationContext, PauseReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(applicationContext, "backup")
            .setSmallIcon(android.R.drawable.stat_sys_upload).setContentTitle("Backup sul NAS").setContentText("$p")
            .setProgress(p.total, p.done, false).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(0, "Pausa", pause).build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(1, notification)
    }
}

/** «Pausa» dalla notifica del backup. */
class PauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Backup.pause(context)
}
