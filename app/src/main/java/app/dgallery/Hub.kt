package app.dgallery

import android.app.PendingIntent
import android.app.RecoverableSecurityException
import androidx.annotation.RequiresApi
import androidx.compose.ui.layout.LayoutCoordinates
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.graphics.Bitmap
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
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Route(val tab: Int = 0, val folder: String? = null)
const val TRASH = "cestino"
/** Una persona o un animale con le sue foto ancora in galleria. */
data class Group(val subject: Subject, val album: Album)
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
    var trash by mutableStateOf<List<Media>>(emptyList())
    val hasTrash = Build.VERSION.SDK_INT >= 30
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
    private var done = ""

    /** Il contenuto di una cartella: album, persona, animale o cestino. */
    fun folder(id: String?): Album? = when {
        id == null -> null
        id == TRASH -> Album(TRASH, "Cestino", trash)
        id.startsWith(Subject.PREFIX) -> groups.find { it.album.id == id }?.album
        else -> albums.find { it.id == id }
    }

    // ---------- Persone e animali ----------

    private val faces by lazy { FaceStore(context) }
    var recognize by mutableStateOf(prefs.getBoolean("recognize", false))
    var groups by mutableStateOf<List<Group>>(emptyList())
    /** Foto già viste e totali, null quando non si sta cercando. */
    var progress by mutableStateOf<Pair<Int, Int>?>(null)
    var naming by mutableStateOf<Subject?>(null)
    var forgetting by mutableStateOf(false)
    private var scanJob: Job? = null

    fun toggleRecognize() {
        recognize = !recognize
        prefs.edit().putBoolean("recognize", recognize).apply()
        if (recognize) scan() else {
            scanJob?.cancel()
            groups = emptyList()
            if (route.folder?.startsWith(Subject.PREFIX) == true) navigate(Route(1))
        }
    }

    /** Cancella volti, gruppi e nomi, e spegne il riconoscimento. */
    fun forgetFaces() {
        forgetting = false
        val running = scanJob
        if (recognize) toggleRecognize()
        scope.launch {
            running?.join()
            withContext(Dispatchers.IO) { faces.clear() }
            toast = "Volti e nomi cancellati"
        }
    }

    fun rename(subject: Subject, name: String) {
        naming = null
        scope.launch {
            // Il cambio di nome può unire due gruppi: la ricerca riparte da quelli nuovi.
            scanJob?.cancelAndJoin()
            val id = withContext(Dispatchers.IO) { faces.rename(subject.id, name.trim()) }
            arrange()
            if (id != subject.id) {
                if (route.folder == subject.folder) navigate(Route(1, "${Subject.PREFIX}$id"))
                toast = "Unito a ${name.trim()}"
            }
            scan()
        }
    }

    private suspend fun arrange() {
        val media = all
        val found = withContext(Dispatchers.IO) {
            faces.subjects().mapNotNull { s ->
                val items = media.filter { it.key in s.keys }
                if (items.isEmpty()) null else Group(s, Album(s.folder, s.name.ifEmpty { "Senza nome" }, items))
            }.sortedWith(compareBy<Group> { it.subject.name.isEmpty() }.thenByDescending { it.album.items.size })
        }
        if (recognize) groups = found
    }

    /** Cerca volti e animali nelle foto non ancora viste. shortcut: solo ad app aperta, WorkManager se le librerie enormi non finiscono mai. */
    private fun scan() {
        if (!recognize || scanJob?.isActive == true) return
        scanJob = scope.launch {
            try {
                arrange()
                val seen = withContext(Dispatchers.IO) { faces.scanned() }.toMutableSet()
                if (all.all { it.key in seen }) return@launch
                val detector = withContext(Dispatchers.Default) { Detector(context) }
                try {
                    val people = withContext(Dispatchers.IO) { faces.groups(animal = false) }
                    val animals = withContext(Dispatchers.IO) { faces.groups(animal = true) }
                    var count = 0
                    while (true) {
                        // Si rilegge ogni volta: nel frattempo possono arrivare foto nuove.
                        val next = all.firstOrNull { it.key !in seen } ?: break
                        progress = all.count { it.key in seen } to all.size
                        withContext(Dispatchers.Default) {
                            // Una foto illeggibile non si segna nell'archivio: si riprova al prossimo avvio.
                            val photo = picture(next)
                            if (photo != null) faces.save(next.key, photo, detector.find(photo), people, animals)
                        }
                        seen += next.key
                        if (++count % 20 == 0) arrange()
                    }
                } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Default) { detector.close() } }
                arrange()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                toast = "Riconoscimento interrotto"
            } finally { progress = null }
        }
    }

    /** La foto, o il primo fotogramma del video, già dritta e abbastanza grande per i volti. */
    private suspend fun picture(m: Media): Bitmap? = SingletonImageLoader.get(context).execute(
        ImageRequest.Builder(context).data(m.uri).size(1280).allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED).build()).image?.toBitmap()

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
            trash = emptyList()
            groups = emptyList()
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
                val (items, folders, bin) = withContext(Dispatchers.IO) {
                    val list = MediaStoreRepo.load(context, allowedImages, allowedVideos)
                    Triple(list, MediaStoreRepo.albums(list),
                        runCatching { MediaStoreRepo.trash(context, allowedImages, allowedVideos) }.getOrDefault(emptyList()))
                }
                val keys = (items + bin).mapTo(HashSet()) { it.key }
                all = items
                albums = folders
                trash = bin
                selection = selection.intersect(keys)
                viewer = viewer?.let { state ->
                    val left = state.items.filter { it.key in keys }
                    if (left.isEmpty()) null else state.copy(items = left, start = state.start.coerceAtMost(left.lastIndex))
                }
                failed = false
                if (recognize) { if (scanJob?.isActive == true) arrange() else scan() }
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

    fun selected(): List<Media> = (all + trash).filter { it.key in selection }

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
        if (Build.VERSION.SDK_INT >= 30) return ask("Spostato nel cestino") { MediaStore.createTrashRequest(resolver, items.map { it.uri }, true) }
        done = "Eliminato"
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

    /** Chiede conferma ad Android, che poi fa il lavoro. */
    private fun ask(message: String, request: () -> PendingIntent) {
        done = message
        try { pendingRequest = request().intentSender }
        catch (_: Exception) { toast = "Operazione non riuscita. Prova con meno elementi." }
    }

    @RequiresApi(30)
    fun restore(items: List<Media>) = ask("Ripristinato") { MediaStore.createTrashRequest(context.contentResolver, items.map { it.uri }, false) }

    /** Android accetta al massimo 2000 elementi per volta: un cestino più pieno si svuota in più passaggi. */
    @RequiresApi(30)
    fun erase(items: List<Media>) = ask("Eliminato definitivamente") { MediaStore.createDeleteRequest(context.contentResolver, items.take(2000).map { it.uri }) }

    fun afterDelete(ok: Boolean) {
        pendingRequest = null
        val remaining = retry
        retry = emptyList()
        if (ok && remaining.isNotEmpty()) return delete(remaining)
        if (ok) {
            selection = emptySet()
            viewer = null
            toast = done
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
