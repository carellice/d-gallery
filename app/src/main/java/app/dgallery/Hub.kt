package app.dgallery

import android.app.RecoverableSecurityException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Visore aperto: l'elenco da sfogliare, da dove si parte e il riquadro della miniatura da cui si "apre". */
data class ViewerState(val items: List<Media>, val start: Int, val origin: Rect?)

/** Stato dell'app: libreria, schede, selezione, visore, preferiti, aggiornamenti. */
class Hub(private val context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("dgallery", Context.MODE_PRIVATE)

    var all by mutableStateOf<List<Media>>(emptyList()); private set
    var albums by mutableStateOf<List<Album>>(emptyList()); private set
    var memories by mutableStateOf<List<Memory>>(emptyList()); private set
    var loaded by mutableStateOf(false); private set
    var granted by mutableStateOf(false)
    var partial by mutableStateOf(false)

    var tab by mutableIntStateOf(0)
    var filter by mutableIntStateOf(0)
    var columns by mutableIntStateOf(prefs.getInt("columns", 4))
    var album by mutableStateOf<Album?>(null)
    var viewer by mutableStateOf<ViewerState?>(null)
    /** Il visore sta facendo l'animazione di chiusura: alla fine mette viewer a null. */
    var viewerClosing by mutableStateOf(false)
    var selection by mutableStateOf<Set<String>>(emptySet())
    var favorites by mutableStateOf(prefs.getStringSet("favorites", emptySet())!!.toSet()); private set
    var infoOpen by mutableStateOf(false)
    var toast by mutableStateOf<String?>(null)
    var update by mutableStateOf<UpdateState>(UpdateState.Idle)

    /** Richiesta di sistema da mostrare (cestino o eliminazione): la lancia l'activity. */
    var pendingRequest by mutableStateOf<IntentSender?>(null)
    private var pendingDelete: Set<String> = emptySet()

    /** Dove sta ogni miniatura sullo schermo, per far partire e tornare il visore da lì. */
    val tiles = HashMap<String, Rect>()

    private var loadJob: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = reload(debounce = true)
    }

    fun start() {
        context.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
        context.contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
        reload()
    }

    fun stop() = context.contentResolver.unregisterContentObserver(observer)

    fun reload(debounce: Boolean = false) {
        if (!granted) return
        loadJob?.cancel()
        loadJob = scope.launch {
            if (debounce) delay(600)
            val items = withContext(Dispatchers.IO) { MediaStoreRepo.load(context) }
            val alb = withContext(Dispatchers.Default) { MediaStoreRepo.albums(items) }
            val mem = withContext(Dispatchers.Default) { MediaStoreRepo.memories(items) }
            all = items
            albums = alb
            memories = mem
            album = album?.let { a -> alb.firstOrNull { it.id == a.id } }
            val keys = items.mapTo(HashSet()) { it.key }
            selection = selection.filterTo(HashSet()) { it in keys }
            viewer = viewer?.let { v ->
                val left = v.items.filter { it.key in keys }
                if (left.isEmpty()) null else v.copy(items = left, start = v.start.coerceAtMost(left.lastIndex))
            }
            loaded = true
        }
    }

    fun setCols(n: Int) {
        columns = n
        prefs.edit().putInt("columns", n).apply()
    }

    fun isFavorite(m: Media) = m.key in favorites

    fun toggleFavorite(items: Collection<Media>) {
        val allFav = items.all { it.key in favorites }
        favorites = if (allFav) favorites - items.map { it.key }.toSet() else favorites + items.map { it.key }
        prefs.edit().putStringSet("favorites", favorites).apply()
        toast = if (allFav) "Tolto dai preferiti" else "Aggiunto ai preferiti"
    }

    fun open(items: List<Media>, index: Int, fromTile: Boolean = true) {
        viewer = ViewerState(items, index, if (fromTile) tiles[items[index].key] else null)
    }

    fun toggleSelect(m: Media) {
        selection = if (m.key in selection) selection - m.key else selection + m.key
    }

    fun selected(): List<Media> = all.filter { it.key in selection }

    fun share(items: List<Media>) {
        if (items.isEmpty()) return
        val uris = ArrayList<Uri>(items.map { it.uri })
        val type = when {
            items.all { it.video } -> "video/*"
            items.none { it.video } -> "image/*"
            else -> "*/*"
        }
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        send.type = type
        send.clipData = ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, "Condividi").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Elimina: da Android 11 sposta nel cestino di sistema, prima chiede conferma e cancella. */
    fun delete(items: List<Media>) {
        if (items.isEmpty()) return
        pendingDelete = items.mapTo(HashSet()) { it.key }
        if (Build.VERSION.SDK_INT >= 30) {
            pendingRequest = MediaStore.createTrashRequest(context.contentResolver, items.map { it.uri }, true).intentSender
            return
        }
        scope.launch {
            val blocked = withContext(Dispatchers.IO) {
                var need: IntentSender? = null
                for (m in items) {
                    try {
                        context.contentResolver.delete(m.uri, null, null)
                    } catch (e: SecurityException) {
                        // Android 10: i file di altre app chiedono il permesso uno alla volta.
                        if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException) {
                            need = e.userAction.actionIntent.intentSender
                            break
                        }
                    }
                }
                need
            }
            if (blocked != null) pendingRequest = blocked else afterDelete(true)
        }
    }

    fun afterDelete(ok: Boolean) {
        pendingRequest = null
        if (ok) {
            toast = if (Build.VERSION.SDK_INT >= 30) "Spostato nel cestino" else "Eliminato"
            selection = selection - pendingDelete
            viewer = viewer?.let { v ->
                val left = v.items.filter { it.key !in pendingDelete }
                if (left.isEmpty()) null else v.copy(items = left)
            }
            reload()
        }
        pendingDelete = emptySet()
    }

    fun checkUpdate(silent: Boolean) {
        if (update is UpdateState.Checking || update is UpdateState.Downloading) return
        update = UpdateState.Checking
        scope.launch {
            update = runCatching { Updater.check(context) }.fold(
                onSuccess = { it?.let(UpdateState::Available) ?: UpdateState.UpToDate },
                onFailure = { if (!silent) toast = "Impossibile controllare gli aggiornamenti"; UpdateState.Idle },
            )
            if (silent && update is UpdateState.Available) toast = "Nuova versione disponibile"
        }
    }

    fun downloadUpdate(release: Updater.Release) {
        update = UpdateState.Downloading(release, 0f)
        scope.launch {
            runCatching { Updater.download(context, release) { p -> update = UpdateState.Downloading(release, p) } }.fold(
                onSuccess = { file -> update = UpdateState.Ready(release, file); installUpdate(file) },
                onFailure = { update = UpdateState.Available(release); toast = "Download non riuscito" },
            )
        }
    }

    fun installUpdate(file: java.io.File) {
        if (!Updater.canInstall(context)) {
            toast = "Consenti a D Gallery di installare aggiornamenti"
            Updater.openInstallPermission(context)
        } else Updater.install(context, file)
    }

    /** Indietro: chiude il livello più in alto. Restituisce false se non c'era niente da chiudere. */
    fun back(): Boolean {
        when {
            viewer != null -> viewerClosing = true
            infoOpen -> infoOpen = false
            selection.isNotEmpty() -> selection = emptySet()
            album != null -> album = null
            tab != 0 -> tab = 0
            else -> return false
        }
        return true
    }
}
