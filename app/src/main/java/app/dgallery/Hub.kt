package app.dgallery

import android.app.RecoverableSecurityException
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
import coil3.size.Precision
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth

/** [from]: la pagina a cui si torna, se non è Album. */
data class Route(val tab: Int = 0, val folder: String? = null, val from: String? = null)
const val TRASH = "cestino"
const val SCREENSHOTS = "screenshot"
const val PLACES = "luoghi"
/** Un luogo solo: segue il nome. */
const val PLACE = "luogo:"
const val CLEANUP = "pulizia"
const val PEOPLE = "persone"
/** Una persona o un animale con le sue foto ancora in galleria. */
data class Group(val subject: Subject, val album: Album)
data class ViewerState(val items: List<Media>, val start: Int)
/** Una domanda al centro dello schermo, con le sue risposte. "Annulla" c'è sempre. */
data class Question(val title: String, val text: String, val choices: List<Choice>)
data class Choice(val text: String, val danger: Boolean = false, val run: () -> Unit)

/** Cosa si chiede ad Android per i file del telefono. */
private enum class Act { TRASH, RESTORE, DELETE }
/** [items] ancora da fare; [then] parte solo quando Android ha fatto tutto. */
private class Work(val act: Act, val items: List<Media>, val message: String, val refused: String? = null, val then: suspend () -> Unit)

/** La foto, o il primo fotogramma del video, già dritta e, se non si dice altro, abbastanza grande per i volti. [open]: è sullo schermo, dal NAS è già arrivata. */
internal suspend fun picture(context: Context, m: Media, side: Int = 1280, exact: Boolean = false, open: Boolean = false): Bitmap? = SingletonImageLoader.get(context).execute(
    ImageRequest.Builder(context).data(m.screen).size(side).allowHardware(false)
        .apply { if (exact) precision(Precision.EXACT) }
        .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(if (open) CachePolicy.ENABLED else CachePolicy.DISABLED).build()).image?.toBitmap()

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
    /** Tutto, dal più recente, tranne il cestino. */
    var all by mutableStateOf<List<Media>>(emptyList())
        private set
    /** La galleria e gli album: tutto tranne gli screenshot, che hanno la loro pagina. */
    var gallery by mutableStateOf<List<Media>>(emptyList())
    var screenshots by mutableStateOf<List<Media>>(emptyList())
        private set
    var albums by mutableStateOf<List<Album>>(emptyList())
    /** Le foto della galleria degli ultimi dodici mesi che ne hanno, un mese per gruppo. */
    var memories by mutableStateOf<List<List<Media>>>(emptyList())
        private set
    /** Dove sono state fatte le foto e i video della galleria, dal posto con più elementi. */
    var places by mutableStateOf<List<Album>>(emptyList())
    /** Foto quasi uguali, con la migliore per prima, tranne i gruppi da tenere interi. */
    var similar by mutableStateOf<List<List<Media>>>(emptyList())
    var trash by mutableStateOf<List<Media>>(emptyList())
    val hasTrash get() = Build.VERSION.SDK_INT >= 30 || server.config != null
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
    var question by mutableStateOf<Question?>(null)
    var pendingRequest by mutableStateOf<IntentSender?>(null)
    /** Fino ad Android 9 per eliminare serve il permesso di scrittura: cosa fare appena c'è. */
    var writing by mutableStateOf<(() -> Unit)?>(null)
    private var work: Work? = null

    val server = Server.get(context)
    val protection = Protection(context, this, scope)
    /** Originali di ciò che sta nella sezione protetta, ancora sul telefono: non si mostrano. */
    var leftovers by mutableStateOf<List<Media>>(emptyList())
        private set
    var serverOpen by mutableStateOf(false)
    /** L'app è davanti: si chiedono le novità al server. */
    var visible = false
    /** Foto e video del telefono, anche quelli che la galleria mostra dal server. */
    @Volatile private var phone = emptyList<Media>()
    /** Quanti file delle cartelle scelte aspettano il backup. */
    var unsaved by mutableIntStateOf(0)
        private set
    /** Ciò che si può togliere dal telefono perché è già sul NAS. */
    val freeable get() = all.filter { !it.remote && it.server > 0 }

    /** Il contenuto di una cartella: album, persona, animale o cestino. */
    fun folder(id: String?): Album? = when {
        id == null -> null
        id == TRASH -> Album(TRASH, "Cestino", trash)
        id == SCREENSHOTS -> Album(SCREENSHOTS, "Screenshot", screenshots)
        id == PLACES -> Album(PLACES, "Luoghi", emptyList())
        id == CLEANUP -> Album(CLEANUP, "Pulizia", emptyList())
        id == PEOPLE -> Album(PEOPLE, "Persone e animali", emptyList())
        id == VAULT -> Album(VAULT, "Protetta", protection.items.orEmpty())
        id.startsWith(PLACE) -> places.find { it.id == id }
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
            if (route.folder == PEOPLE || route.folder?.startsWith(Subject.PREFIX) == true) navigate(Route(1))
            scope.launch { arrange() }
        }
    }

    /** Cancella volti, gruppi e nomi, anche dal server, e spegne il riconoscimento. */
    fun forgetFaces() {
        forgetting = false
        val running = scanJob
        if (recognize) toggleRecognize()
        scope.launch {
            running?.join()
            withContext(Dispatchers.IO) { faces.clear() }
            if (server.config != null) try { server.clearFaces() } catch (e: ServerException) {
                toast = "Dal NAS non sono spariti: ${e.message}"
                return@launch
            }
            arrange()
            toast = "Volti e nomi cancellati"
        }
    }

    fun rename(subject: Subject, name: String) {
        naming = null
        scope.launch {
            // Il cambio di nome può unire due gruppi: la ricerca riparte da quelli nuovi.
            scanJob?.cancelAndJoin()
            val known = withContext(Dispatchers.IO) { server.people() }?.subjects?.find { -it.id == subject.id }
            val id = try {
                if (subject.id < 0) -server.rename(-subject.id, name.trim())
                else withContext(Dispatchers.IO) { faces.rename(subject.id, name.trim()) }
            } catch (e: ServerException) {
                toast = e.message
                scan()
                return@launch
            }
            // Il nome vale anche qui: resta se un giorno si scollega il server.
            if (known != null) withContext(Dispatchers.IO) { faces.groups(known.animal).nearest(unit(known.sum), emptySet())?.let { faces.rename(it, name.trim()) } }
            arrange()
            if (id != subject.id) {
                if (route.folder == subject.folder) navigate(route.copy(folder = "${Subject.PREFIX}$id"))
                toast = "Unito a ${name.trim()}"
            }
            scan()
        }
    }

    /** I volti trovati in questa foto, da chi tiene i gruppi: il server se la conosce, altrimenti il telefono. */
    suspend fun spotted(m: Media): List<Spotted> = withContext(Dispatchers.IO) {
        if (m.video || m.protected || m.expires > 0) emptyList()
        else if (server.people()?.looked?.contains(m.server) == true) try { server.spotted(m.server) } catch (_: ServerException) { emptyList() }
        else if (recognize) faces.spotted(m.key) else emptyList()
    }

    /** Il testo che si legge in questa foto. */
    suspend fun words(m: Media): List<Word> = withContext(Dispatchers.Default) {
        if (m.video || m.protected || m.expires > 0) emptyList()
        else try { picture(context, m, 2048, open = true)?.let(::words).orEmpty() }
        catch (e: java.util.concurrent.ExecutionException) { emptyList() }
    }

    /** Chi può essere: dove i gruppi li tiene l'altro, telefono o server, ci si capisce solo per nome. */
    fun candidates(face: Spotted): List<Group> = groups.filter { it.subject.animal == face.animal && it.subject.id != face.id && (it.subject.name.isNotEmpty() || beside(face, it.subject)) }
    private fun beside(face: Spotted, subject: Subject) = (subject.id < 0) == (face.id < 0)

    /** Quante correzioni: uno scambio nella stessa foto lascia i gruppi come sono, ma i volti da rileggere. */
    var assigned by mutableIntStateOf(0)
        private set

    /** Quel volto è di [to], o di chi ha o avrà questo nome, o, senza, di qualcuno che per ora resta sconosciuto. */
    fun assign(m: Media, face: Spotted, to: Subject?, name: String = "") {
        scope.launch {
            // Come per i nomi: la ricerca riparte dai gruppi nuovi.
            scanJob?.cancelAndJoin()
            val id = to?.takeIf { beside(face, it) }?.id
            val label = if (id != null) "" else to?.name ?: name.trim()
            try {
                if (face.id > 0) withContext(Dispatchers.IO) { faces.move(face.row, id, label) }?.let { redraw(it.second) }
                else learn(m, face, server.move(m.server, -face.id, id?.let { -it }, label))
            } catch (e: ServerException) {
                toast = e.message
                scan()
                return@launch
            }
            arrange()
            assigned++
            toast = (to?.name ?: name.trim()).let { if (it.isEmpty()) "Volto spostato" else "Ora è $it" }
            // Era l'ultima foto della pagina aperta sotto.
            if (route.folder?.startsWith(Subject.PREFIX) == true && groups.none { it.album.id == route.folder }) navigate(Route(1, route.from))
            scan()
        }
    }

    /** Il telefono cerca con i suoi gruppi: impara anche lui che in questa foto quel volto è di [now], del server. */
    private suspend fun learn(m: Media, face: Spotted, now: Long) = redraw(withContext(Dispatchers.IO) {
        fun apart(o: Spotted) = kotlin.math.hypot(o.box[0] + o.box[2] / 2 - face.box[0] - face.box[2] / 2, o.box[1] + o.box[3] / 2 - face.box[1] - face.box[3] / 2)
        val mine = faces.spotted(m.key).filter { it.animal == face.animal }.minByOrNull(::apart)?.takeIf { apart(it) < face.box[2] / 2 } ?: return@withContext emptySet()
        val known = server.people()?.subjects?.find { it.id == now }
        val twin = known?.takeIf { it.name.isEmpty() }?.let { faces.groups(it.animal).nearest(unit(it.sum), setOf(mine.id)) }
        faces.move(mine.row, twin, known?.name.orEmpty())?.second.orEmpty()
    })

    /** Il ritratto di questi può venire da un volto che non è più loro, o da una foto che non c'è più: se ne fa un altro. */
    private suspend fun redraw(subjects: Set<Long>) = withContext(Dispatchers.IO) {
        val known = all.associateBy { it.key }
        subjects.forEach { id ->
            val (photo, box) = faces.where(id).take(8).firstNotNullOfOrNull { (key, box) -> known[key]?.let { m -> picture(context, m)?.let { it to box } } } ?: (null to null)
            faces.portrait(id, photo, box)
        }
    }

    private suspend fun arrange() {
        val media = all
        val found = withContext(Dispatchers.IO) {
            val byKey = HashMap<String, Int>()
            val byServer = HashMap<Long, Int>()
            media.forEachIndexed { i, m -> byKey[m.key] = i; if (m.server > 0) byServer[m.server] = i }
            subjects(media).mapNotNull { s ->
                val items = (s.keys.mapNotNull(byKey::get) + s.items.mapNotNull(byServer::get)).toSortedSet().map(media::get)
                if (items.size < if (s.name.isEmpty()) 2 else 1) null else Group(s, Album(s.folder, s.name.ifEmpty { "Senza nome" }, items))
            }.sortedWith(compareBy<Group> { it.subject.name.isEmpty() }.thenByDescending { it.album.items.size })
        }
        groups = found
    }

    /** I gruppi del telefono, oppure quelli del server più chi si è visto in foto che là non sono ancora arrivate. */
    private fun subjects(media: List<Media>): List<Subject> {
        val known = server.people() ?: return if (recognize) faces.subjects() else emptyList()
        val url = server.config?.url
        val waiting = media.mapNotNullTo(HashSet()) { m -> m.key.takeIf { m.server !in known.looked } }
        val same = HashMap<Long, MutableList<Subject>>()
        val alone = ArrayList<Subject>()
        if (recognize) {
            val looks = listOf(false, true).associateWith { faces.groups(it).all to known.groups(it) }
            for (mine in faces.subjects(all = true)) {
                val (sums, groups) = looks.getValue(mine.animal)
                val match = sums[mine.id]?.let { known.match(mine, it, groups) }
                val left = mine.copy(keys = mine.keys.intersect(waiting))
                if (match != null) same.getOrPut(match.id) { ArrayList() } += left else alone += left
            }
        }
        return known.subjects.map { s ->
            val mine = same[s.id].orEmpty()
            Subject(-s.id, s.animal, s.name.ifEmpty { mine.firstOrNull { it.name.isNotEmpty() }?.name.orEmpty() }, mine.firstNotNullOfOrNull { it.cover },
                mine.flatMapTo(HashSet()) { it.keys }, s.items, "$url/api/faces/${s.id}/cover/${s.cover}")
        } + alone
    }

    /** Cerca volti e animali nelle foto non ancora viste. shortcut: solo ad app aperta, WorkManager se le librerie enormi non finiscono mai. */
    private fun scan() {
        if (!recognize || scanJob?.isActive == true) return
        scanJob = scope.launch {
            try {
                arrange()
                teach()
                val seen = withContext(Dispatchers.IO) { faces.scanned() }.toMutableSet()
                var lost = 0
                // Le foto che stanno solo sul NAS si guardano in piccolo, quando c'è la rete del backup, se non l'ha già fatto un altro telefono.
                // Prima quelle del telefono. Si rilegge ogni volta: nel frattempo possono arrivare foto nuove.
                fun todo(): List<Media> {
                    val known = server.people()
                    val far = known != null && lost < 3 && !Backup.waiting(context)
                    return all.filter { it.key !in seen && (known == null || it.server !in known.looked) && (!it.remote || far) }
                }
                if (withContext(Dispatchers.Default) { todo() }.isEmpty()) return@launch
                val detector = withContext(Dispatchers.Default) { Detector(context) }
                try {
                    val people = withContext(Dispatchers.IO) { faces.groups(animal = false) }
                    val animals = withContext(Dispatchers.IO) { faces.groups(animal = true) }
                    var count = 0
                    while (true) {
                        val left = withContext(Dispatchers.Default) { todo() }
                        val next = left.firstOrNull { !it.remote } ?: left.firstOrNull() ?: break
                        progress = all.size - left.size to all.size
                        withContext(Dispatchers.Default) {
                            // Una foto illeggibile non si segna nell'archivio: si riprova al prossimo avvio.
                            val photo = picture(context, next)
                            if (photo != null) faces.save(next.key, photo, detector.find(photo), people, animals)
                            if (next.remote) lost = if (photo == null) lost + 1 else 0
                        }
                        seen += next.key
                        if (++count % 20 == 0) { teach(); arrange() }
                    }
                    teach()
                } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Default) { detector.close() } }
                arrange()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                toast = "Riconoscimento interrotto"
            } finally { progress = null }
        }
    }

    /** Quello che questo telefono ha visto va al server, che lo tiene uguale per tutti i dispositivi. Senza rete aspetta. */
    private suspend fun teach() = withContext(Dispatchers.IO) {
        try {
            val known = server.people() ?: return@withContext
            val done = faces.scanned()
            val ready = all.filter { it.server > 0 && it.server !in known.looked && it.key in done }
            ready.chunked(40).forEach { part -> server.teach(part.map { it.server to faces.seen(it.key) }) }
            if (ready.isNotEmpty()) server.sync()
        } catch (_: ServerException) { }
    }

    fun navigate(next: Route) {
        if (next.folder != VAULT) protection.lock()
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
            route.folder != null -> navigate(Route(1, if (route.folder!!.startsWith(PLACE)) PLACES else route.from))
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
        scope.launch { server.store.version.drop(1).collect { reload(true) } }
        scope.launch {
            while (true) {
                delay(30_000)
                if (visible && Backup.progress == null) runCatching { server.sync() }
                if (visible) protection.refresh()
            }
        }
    }

    /** All'apertura: le novità dal server, poi il backup di quelle del telefono. */
    fun refresh() {
        if (server.config == null) return
        Backup.schedule(context)
        scope.launch { runCatching { server.sync() } }
    }

    fun stop() = context.contentResolver.unregisterContentObserver(observer)

    fun reload(debounce: Boolean = false) {
        loadJob?.cancel()
        if (!granted) {
            phone = emptyList()
            show(emptyList())
            trash = emptyList()
            leftovers = emptyList()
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
                val config = server.config
                val whole = !partial
                val (items, bin) = withContext(Dispatchers.IO) {
                    val read = facts.all()
                    val found = MediaStoreRepo.load(context, allowedImages, allowedVideos)
                        .map { m -> read[m.key]?.takeIf { it.of(m) }?.let { m.copy(place = it.place.orEmpty(), look = it.look.orEmpty(), quality = it.quality, text = it.text.orEmpty()) } ?: m }
                    // Null: il cestino non si è letto, e non si può dire cosa manca.
                    val old = runCatching { MediaStoreRepo.trash(context, allowedImages, allowedVideos) }.getOrNull()
                    if (whole && old != null) moved(found + old)
                    val links = server.store.links()
                    fun covert(m: Media) = links[m.key]?.let { it.of(m) && it.state == Link.PROTECTED } == true
                    val list = found.filterNot(::covert)
                    val binned = old.orEmpty().filterNot(::covert)
                    val left = (found + old.orEmpty()).filter(::covert)
                    withContext(Dispatchers.Main) { leftovers = left }
                    phone = list
                    if (config == null) list to binned
                    else {
                        val stored = server.store.items()
                        unsaved = Backup.todo(list, links, stored, server::saves).count(server::saves)
                        val (merged, bin) = Server.merge(list, binned, links, stored, config.url)
                        hearts(merged)
                        merged to bin
                    }
                }
                val keys = (items + bin + protection.items.orEmpty()).mapTo(HashSet()) { it.key }
                val (screens, rest) = withContext(Dispatchers.Default) { items.partition { it.screenshot } }
                val spots = withContext(Dispatchers.Default) {
                    rest.filter { it.place.isNotEmpty() }.groupBy { it.place }.map { (name, items) -> Album(PLACE + name, name, items) }
                        .sortedWith(compareByDescending<Album> { it.items.size }.thenBy { it.name })
                }
                val months = withContext(Dispatchers.Default) {
                    rest.filterNot { it.video }.groupBy { YearMonth.from(MediaStoreRepo.day(it.date)) }.values.take(12)
                }
                show(items, screens, rest, withContext(Dispatchers.Default) { MediaStoreRepo.albums(rest) }, spots, months)
                trash = bin
                selection = selection.intersect(keys)
                viewer = viewer?.let { state ->
                    val left = state.items.filter { it.key in keys }
                    if (left.isEmpty()) null else state.copy(items = left, start = state.start.coerceAtMost(left.lastIndex))
                }
                failed = false
                forget()
                if (!recognize || scanJob?.isActive == true) arrange() else scan()
                look()
                tidy()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                show(emptyList())
                viewer = null
                failed = true
            }
            loaded = true
        }
    }

    private fun show(items: List<Media>, screens: List<Media> = emptyList(), rest: List<Media> = emptyList(), folders: List<Album> = emptyList(), spots: List<Album> = emptyList(), months: List<List<Media>> = emptyList()) {
        all = items
        screenshots = screens
        gallery = rest
        albums = folders
        places = spots
        memories = months
    }

    private val facts by lazy { Facts(context) }
    private var lookJob: Job? = null

    /** Guarda i file che stanno solo sul telefono: dove sono stati fatti, che aspetto hanno e cosa c'è scritto. Degli altri lo dice il server. */
    private fun look() {
        if (lookJob?.isActive == true) return
        lookJob = scope.launch(Dispatchers.IO) {
            val read = facts.all()
            fun known(m: Media) = read[m.key]?.takeIf { it.of(m) }
            // Il luogo si legge in un attimo: prima quello, di tutti.
            val unplaced = if (Access.originals(context)) all.filter { it.server == 0L && known(it)?.place == null } else emptyList()
            if (unplaced.isNotEmpty()) {
                val places = Places(context)
                unplaced.forEach { m ->
                    ensureActive()
                    facts.place(m, Places.spot(context, m)?.let { places.at(it.first, it.second) }.orEmpty())
                }
                withContext(Dispatchers.Main) { reload() }
            }
            all.filter { !it.remote && !it.video && !it.screenshot && it.look.isEmpty() && known(it)?.look == null }.chunked(200).forEach { part ->
                part.forEach { m ->
                    ensureActive()
                    val side = minOf(Similar.SIDE, maxOf(m.width, m.height)).takeIf { it > 0 } ?: Similar.SIDE
                    val (look, quality) = picture(context, m, side, exact = true)?.let { Similar.look(it, m.width.toDouble() * m.height / 1e6) } ?: ("" to 0f)
                    facts.look(m, look, quality)
                }
                withContext(Dispatchers.Main) { reload() }
            }
            val unwritten = all.filter { it.server == 0L && !it.video && known(it)?.text == null }
            if (unwritten.isNotEmpty()) reader().use { reader ->
                unwritten.chunked(200).forEach { part ->
                    part.forEach { m ->
                        ensureActive()
                        val found = try { picture(context, m, 2048)?.let { words(it, reader) }.orEmpty() } catch (_: java.util.concurrent.ExecutionException) { emptyList() }
                        // Andando a capo si può spezzare proprio ciò che si cercherà.
                        facts.text(m, found.text().replace('\n', ' '))
                    }
                    withContext(Dispatchers.Main) { reload() }
                }
            }
        }
    }

    /** Di ciò che è finito nella sezione protetta, o non c'è più sul NAS, qui non restano volti, luoghi né testo. */
    private suspend fun forget() = withContext(Dispatchers.IO) {
        val covert = server.store.links().filterValues { it.state == Link.PROTECTED }.keys
        facts.forget(covert)
        val ids = server.store.items().mapTo(HashSet()) { "s${it.id}" }
        val gone = faces.scanned().filter { it in covert || ids.isNotEmpty() && it.startsWith("s") && it !in ids }
        if (gone.isEmpty()) return@withContext
        val running = scanJob
        running?.cancelAndJoin()
        redraw(faces.forget(gone))
    }

    private var tidyJob: Job? = null
    private fun kept() = prefs.getStringSet("kept", emptySet())!!

    /** Come si riconosce una foto da tenere: vale anche quando dal telefono passa sul NAS. */
    private fun mark(m: Media) = "${m.size}-${m.date}"

    private fun tidy() {
        tidyJob?.cancel()
        val items = gallery
        val hearts = favorites
        tidyJob = scope.launch {
            similar = withContext(Dispatchers.Default) {
                val kept = kept().map { it.split(",").toSet() }
                Similar.groups(items, hearts).filter { g -> kept.none { marks -> g.all { mark(it) in marks } } }
            }
        }
    }

    /** Questo gruppo non torna, a meno che non arrivi un'altra foto simile. */
    fun keepAll(group: List<Media>) {
        prefs.edit().putStringSet("kept", kept() + group.joinToString(",", transform = ::mark)).apply()
        similar = similar - setOf(group)
    }

    /** Le foto tolte dal telefono ma ancora sul NAS si portano dietro persone e animali riconosciuti. */
    private fun moved(phone: List<Media>) {
        val here = phone.mapTo(HashSet()) { it.key }
        val gone = server.store.links().filterKeys { it !in here }
        if (gone.isEmpty() || here.isEmpty() && gone.size > 100) return // scheda di memoria non ancora pronta
        val ids = server.store.items().associate { it.hash to it.id }
        faces.rekey(gone.entries.mapNotNull { (key, link) -> ids[link.hash]?.let { key to "s$it" } })
        server.store.unlink(gone.keys)
    }

    /** I preferiti di ciò che sta sul NAS li sa il server, tranne quelli appena cambiati qui. */
    private suspend fun hearts(merged: List<Media>) {
        val pending = server.store.hearts()
        val known = server.store.items().associate { it.id to it.favorite }
        withContext(Dispatchers.Main) {
            val on = favorites.toHashSet()
            merged.forEach { m ->
                val value = pending[m.server] ?: known[m.server] ?: return@forEach
                if (value) on += m.key else on -= m.key
            }
            if (on != favorites) {
                favorites = on
                prefs.edit().putStringSet("favorites", on).apply()
            }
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
        val ids = items.filter { it.server > 0 }.map { it.server }
        if (ids.isNotEmpty()) scope.launch {
            withContext(Dispatchers.IO) { ids.forEach { server.store.heart(it, !allFav) } }
            runCatching { server.sync() } // senza rete aspettano nella coda
        }
        toast = if (allFav) "Tolto dai preferiti" else "Aggiunto ai preferiti"
    }

    fun toggleSelect(m: Media) {
        selection = if (m.key in selection) selection - m.key else selection + m.key
    }

    fun selected(): List<Media> = (all + trash + protection.items.orEmpty()).filter { it.key in selection }

    fun share(items: List<Media>) {
        if (items.isEmpty()) return
        if (items.any { it.remote }) return fetch(items)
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

    fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        runCatching { context.startActivity(Intent.createChooser(send, "Condividi").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { toast = "Condivisione non riuscita" }
    }

    fun copy(text: String) {
        context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text))
        if (Build.VERSION.SDK_INT < 33) toast = "Testo copiato" // da Android 13 lo dice il sistema
    }

    /** Per condividere serve il file: quelli che stanno solo sul NAS si scaricano nella cache. */
    private fun fetch(items: List<Media>) {
        toast = "Scarico dal NAS…"
        scope.launch {
            try {
                val dir = java.io.File(context.cacheDir, "shared").apply { deleteRecursively() }
                share(items.mapIndexed { i, m ->
                    if (!m.remote) return@mapIndexed m
                    val file = java.io.File(dir, "$i/${m.name}")
                    withContext(Dispatchers.IO) {
                        file.parentFile!!.mkdirs()
                        file.outputStream().use { server.download(m, it) }
                    }
                    m.copy(remote = false, uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file))
                })
            } catch (e: ServerException) { toast = e.message }
            catch (_: java.io.IOException) { toast = "Spazio insufficiente sul telefono" }
        }
    }

    /** Riporta sul telefono gli originali che stanno solo sul NAS. */
    fun download(items: List<Media>) {
        val wanted = items.filter { it.remote }
        if (wanted.isEmpty()) return
        selection = emptySet()
        toast = "Scarico dal NAS…"
        scope.launch {
            try {
                wanted.forEach { saveCopy(context, it) { out -> server.download(it, out) } }
                toast = "Salvato sul telefono"
            } catch (e: ServerException) { toast = e.message }
            catch (_: java.io.IOException) { toast = "Spazio insufficiente sul telefono" }
            viewer = null
            reload()
        }
    }

    /** Salva sul NAS questi, anche fuori dalle cartelle del backup. */
    fun upload(items: List<Media>) {
        toast = "Salvo sul NAS…"
        scope.launch {
            toast = try { Backup.run(context, items); "Salvato sul NAS" } catch (e: ServerException) { e.message }
        }
    }

    /** Fa partire il backup, dopo i permessi. Se era in pausa, riprende. */
    fun backUp() {
        server.problem = null
        server.pause(false)
        Backup.schedule(context)
        toast = if (Backup.waiting(context)) "Parte appena c’è il Wi-Fi" else "Backup avviato"
    }

    fun pauseBackup() {
        Backup.pause(context)
        toast = "Backup in pausa"
    }

    fun disconnect() {
        question = Question("Scollegare il server?", "Il backup si ferma. Sul NAS resta tutto, ma qui non vedrai più le foto che stanno solo lì.", listOf(Choice("Scollega", true) {
            scope.launch {
                protection.leave()
                server.disconnect()
                Backup.schedule(context)
                withContext(Dispatchers.IO) { SingletonImageLoader.get(context).run { diskCache?.clear(); memoryCache?.clear() } }
                navigate(Route())
                viewer = null
            }
        }))
    }

    // ---------- eliminare ----------

    /** "Elimina": quello che sta anche sul NAS si può togliere solo dal telefono. */
    fun remove(items: List<Media>) {
        if (items.isEmpty()) return
        val both = items.filter { !it.remote && it.server > 0 }
        val local = items.filter { !it.remote }
        val everywhere = { write(local) { discard(items) } }
        question = when {
            both.isNotEmpty() -> Question("Da dove vuoi eliminare?",
                (if (both.size == 1) "Una copia è al sicuro sul NAS." else "${both.size} hanno una copia al sicuro sul NAS.") +
                    " Se liberi solo il telefono ${if (both.size == 1) "la vedrai" else "li vedrai"} ancora qui, dal server." +
                    (if (both.size == local.size) "" else if (Build.VERSION.SDK_INT >= 30) " Quelli non ancora sul NAS restano sul telefono."
                    else " Quelli non ancora sul NAS restano sul telefono; se invece elimini tutto, quelli si perdono per sempre."),
                listOf(Choice("Solo dal telefono") { free(both) }, Choice("Dal telefono e dal NAS", true, everywhere)))
            Build.VERSION.SDK_INT < 30 && local.isNotEmpty() -> Question("Eliminare definitivamente?",
                "Elementi selezionati: ${items.size}. Questa operazione è irreversibile.", listOf(Choice("Elimina", true, everywhere)))
            else -> return everywhere()
        }
    }

    private fun write(items: List<Media>, run: () -> Unit) { if (Build.VERSION.SDK_INT <= 28 && items.isNotEmpty()) writing = run else run() }

    private fun discard(items: List<Media>) {
        val ids = items.filter { it.server > 0 }.map { it.server }
        start(Work(Act.TRASH, items.filter { !it.remote }, if (Build.VERSION.SDK_INT >= 30 || items.all { it.remote }) "Spostato nel cestino" else "Eliminato") { server.act("/api/trash", ids) })
    }

    /** Toglie dal telefono solo ciò che il server conferma di avere, chiedendoglielo in questo momento. */
    fun free(items: List<Media>) = write(items) {
        toast = "Controllo le copie sul NAS…"
        scope.launch {
            val safe = try { Backup.safe(context, items) } catch (e: ServerException) { toast = e.message; return@launch }
            if (safe.isEmpty()) toast = "Il NAS non conferma queste copie: non tolgo nulla"
            else start(Work(Act.DELETE, safe, "Liberati ${MediaStoreRepo.bytes(safe.sumOf { it.size })}" + if (safe.size < items.size) " · ${items.size - safe.size} restano qui" else "") {})
        }
    }

    /** I contenuti con queste impronte sono nella sezione protetta: spariscono da qui e si chiede ad Android di eliminare gli originali. */
    suspend fun hide(prints: Set<String>, message: String) {
        val copies = withContext(Dispatchers.IO) {
            java.io.File(context.cacheDir, "shared").deleteRecursively()
            val links = server.store.links().filterValues { it.hash in prints }
            links.forEach { (key, link) -> server.store.link(key, link.copy(state = Link.PROTECTED)) }
            (MediaStoreRepo.load(context, photos, clips) + runCatching { MediaStoreRepo.trash(context, photos, clips) }.getOrDefault(emptyList())).filter { m -> links[m.key]?.of(m) == true }
        }
        runCatching { server.sync() }
        SingletonImageLoader.get(context).memoryCache?.clear()
        selection = emptySet()
        viewer = null
        reload()
        if (copies.isEmpty()) toast = message else purge(copies, message)
    }

    private fun purge(copies: List<Media>, message: String) = write(copies) {
        start(Work(Act.DELETE, copies, message, refused = "Gli originali restano sul telefono: li trovi nella sezione protetta") {})
    }

    /** Gli originali rimasti: si eliminano solo se la sezione aperta conferma adesso di averli. */
    fun askLeftovers() {
        val items = leftovers
        question = Question("Eliminare gli originali?", "Sono ${count(items.size, "elemento", "elementi")} già nella sezione protetta, ma il file originale è ancora sul telefono e le altre app lo vedono.", listOf(
            Choice("Elimina dal telefono", true) {
                scope.launch {
                    val links = withContext(Dispatchers.IO) { server.store.links() }
                    val inside = try { protection.safe.holds(items.mapNotNullTo(HashSet()) { links[it.key]?.hash }) } catch (e: Exception) { toast = Protection.tell(e); return@launch }
                    val sure = items.filter { links[it.key]?.hash in inside }
                    if (sure.isEmpty()) toast = "Non risultano più in questa sezione: non tolgo nulla" else purge(sure, "Originali eliminati dal telefono")
                }
            },
            Choice("Rimettili in galleria") {
                scope.launch {
                    withContext(Dispatchers.IO) { val links = server.store.links(); items.forEach { m -> links[m.key]?.let { server.store.link(m.key, it.copy(state = Link.ERASED)) } } }
                    reload()
                }
            }))
    }

    fun restore(items: List<Media>) = start(Work(Act.RESTORE, items.filter { !it.remote }, "Ripristinato") { server.act("/api/restore", items.filter { it.server > 0 }.map { it.server }) })

    fun erase(items: List<Media>) {
        val run = { start(Work(Act.DELETE, items.filter { !it.remote }, "Eliminato definitivamente") { server.act("/api/erase", items.filter { it.server > 0 }.map { it.server }) }) }
        // Per i file del telefono chiede già Android; il server non chiede.
        if (items.none { it.server > 0 }) run()
        else question = Question("Eliminare definitivamente?", "Elementi selezionati: ${items.size}. Spariscono anche dal NAS: questa operazione è irreversibile.", listOf(Choice("Elimina", true, run)))
    }

    private fun start(next: Work) {
        if (next.items.isEmpty()) return finish(next)
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 30) {
            // Android accetta al massimo 2000 elementi per volta: chiede conferma e poi fa il lavoro.
            val uris = next.items.take(2000).map { it.uri }
            try {
                pendingRequest = when (next.act) {
                    Act.TRASH -> MediaStore.createTrashRequest(resolver, uris, true)
                    Act.RESTORE -> MediaStore.createTrashRequest(resolver, uris, false)
                    Act.DELETE -> MediaStore.createDeleteRequest(resolver, uris)
                }.intentSender
                work = Work(next.act, next.items.drop(2000), next.message, next.refused, next.then)
            } catch (_: Exception) { toast = "Operazione non riuscita. Prova con meno elementi." }
            return
        }
        scope.launch {
            for ((index, item) in next.items.withIndex()) {
                try {
                    check(withContext(Dispatchers.IO) { resolver.delete(item.uri, null, null) } > 0)
                } catch (e: Exception) {
                    if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException) {
                        work = Work(next.act, next.items.drop(index), next.message, next.refused, next.then)
                        pendingRequest = e.userAction.actionIntent.intentSender
                    } else toast = "Eliminazione interrotta"
                    reload()
                    return@launch
                }
            }
            finish(next)
        }
    }

    /** Android ha risposto: si continua con quelli che mancano, o si chiude. */
    fun afterDelete(ok: Boolean) {
        pendingRequest = null
        val left = work
        work = null
        if (ok && left != null) return start(left)
        left?.refused?.let { toast = it }
        reload()
    }

    private fun finish(last: Work) {
        selection = emptySet()
        viewer = null
        scope.launch {
            toast = try { if (server.config != null) last.then(); last.message } catch (e: ServerException) { e.message }
            reload()
        }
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
