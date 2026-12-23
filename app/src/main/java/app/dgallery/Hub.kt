package app.dgallery

import android.app.RecoverableSecurityException
import androidx.compose.ui.layout.LayoutCoordinates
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Route(val tab: Int = 0, val folder: String? = null)
data class ViewerState(val items: List<Media>, val start: Int)

class Hub(private val context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("dgallery", Context.MODE_PRIVATE)
    var intro by mutableStateOf(!prefs.getBoolean("introSeen", false))
    var movingKey by mutableStateOf<String?>(null)
    val thumbnails = mutableMapOf<String, LayoutCoordinates>()

    fun finishIntro() {
        prefs.edit().putBoolean("introSeen", true).apply()
        intro = false
    }

    var slides by mutableStateOf<Slides?>(null)
    var route by mutableStateOf(Route())
    var filter by mutableIntStateOf(0)
    var query by mutableStateOf("")
    var searching by mutableStateOf(false)
    var all by mutableStateOf<List<Media>>(emptyList())
    var albums by mutableStateOf<List<Album>>(emptyList())
    var loaded by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var photos by mutableStateOf(false)
    var clips by mutableStateOf(false)
    var partial by mutableStateOf(false)
    val granted get() = photos || clips
    var columns by mutableIntStateOf(prefs.getInt("columns", 3).coerceIn(2, 6))
    var viewer by mutableStateOf<ViewerState?>(null)
    var selection by mutableStateOf<Set<String>>(emptySet())
    var favorites by mutableStateOf(prefs.getStringSet("favorites", emptySet())!!.toSet())
    var infoOpen by mutableStateOf(false)
    var toast by mutableStateOf<String?>(null)
    var update by mutableStateOf<UpdateState>(UpdateState.Idle)
    var confirm by mutableStateOf<List<Media>>(emptyList())
    var pendingRequest by mutableStateOf<IntentSender?>(null)
    private var retry = emptyList<Media>()

    fun navigate(next: Route) {
        selection = emptySet()
        query = ""
        searching = false
        filter = 0
        route = next
    }

    fun back() {
        when {
            viewer != null -> viewer = null
            selection.isNotEmpty() -> selection = emptySet()
            searching -> { searching = false; query = "" }
            route.folder != null -> navigate(Route(1))
            else -> navigate(Route())
        }
    }

    private var loadJob: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = reload(true)
    }

    fun start() {
        context.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
        context.contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
    }

    fun stop() = context.contentResolver.unregisterContentObserver(observer)

    fun reload(debounce: Boolean = false) {
        loadJob?.cancel()
        if (!granted) {
            all = emptyList()
            albums = emptyList()
            viewer = null
            loaded = false
            navigate(Route())
            return
        }
        val allowedImages = photos
        val allowedVideos = clips
        loadJob = scope.launch {
            if (debounce) delay(350)
            try {
                val (items, folders, keys) = withContext(Dispatchers.IO) {
                    val list = MediaStoreRepo.load(context, allowedImages, allowedVideos)
                    Triple(list, MediaStoreRepo.albums(list), list.mapTo(HashSet()) { it.key })
                }
                all = items
                albums = folders
                selection = selection.intersect(keys)
                viewer = viewer?.let { state ->
                    val left = state.items.filter { it.key in keys }
                    if (left.isEmpty()) null else state.copy(items = left, start = state.start.coerceAtMost(left.lastIndex))
                }
                failed = false
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                all = emptyList()
                albums = emptyList()
                viewer = null
                failed = true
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
        runCatching { context.startActivity(Intent.createChooser(send, "Condividi").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { toast = "Condivisione non riuscita" }
    }

    fun delete(items: List<Media>) {
        confirm = emptyList()
        if (items.isEmpty()) return
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                pendingRequest = MediaStore.createTrashRequest(resolver, items.map { it.uri }, true).intentSender
            } catch (_: Exception) {
                toast = "Impossibile spostare nel cestino. Prova con meno elementi."
            }
            return
        }
        scope.launch {
            for ((index, item) in items.withIndex()) {
                try {
                    check(withContext(Dispatchers.IO) { resolver.delete(item.uri, null, null) } > 0)
                } catch (e: Exception) {
                    if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException) {
                        retry = items.drop(index)
                        pendingRequest = e.userAction.actionIntent.intentSender
                    } else toast = "Eliminazione interrotta"
                    reload()
                    return@launch
                }
            }
            afterDelete(true)
        }
    }

    fun afterDelete(ok: Boolean) {
        pendingRequest = null
        val remaining = retry
        retry = emptyList()
        if (ok && remaining.isNotEmpty()) return delete(remaining)
        if (ok) {
            selection = emptySet()
            viewer = null
            toast = if (Build.VERSION.SDK_INT >= 30) "Spostato nel cestino" else "Eliminato"
        }
        reload()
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
            // Avviso di sistema: resta visibile sopra la schermata del permesso.
            android.widget.Toast.makeText(context, "Consenti a D Gallery di installare aggiornamenti", android.widget.Toast.LENGTH_LONG).show()
            Updater.openInstallPermission(context)
        } else Updater.install(context, file)
    }

}
