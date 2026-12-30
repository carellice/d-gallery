package app.dgallery

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import kotlinx.coroutines.launch

import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun String.matchesText(q: String) = contains(q.trim(), ignoreCase = true)

@Composable
private fun Empty(h: Hub) {
    val breath = rememberInfiniteTransition(label = "Respiro")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(3200, easing = Motion.Standard), RepeatMode.Reverse), label = "Respiro")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).padding(bottom = gridBottom()),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        val favorites = h.route.tab == 2 && h.query.isBlank() && h.filter == 0
        val bin = h.route.folder == TRASH && h.query.isBlank() && h.filter == 0
        val places = h.route.folder == PLACES
        val vault = h.route.folder == VAULT && h.query.isBlank() && h.filter == 0
        Box(Modifier.reveal(0).graphicsLayer { scaleX = 1f + .05f * breath.value; scaleY = scaleX }.size(104.dp).card(28.dp),
            contentAlignment = Alignment.Center) {
            Icon(if (favorites) Icons.Rounded.FavoriteBorder else if (bin) Icons.Rounded.DeleteOutline else if (places) Icons.Rounded.Place else if (vault) Icons.Rounded.Lock else Icons.Rounded.PhotoLibrary, null, Modifier.size(46.dp), DF.Primary)
        }
        Spacer(Modifier.height(26.dp))
        if (favorites) Headline("Le tue preferite", "preferite", type.headlineMedium, Modifier.reveal(1))
        else if (bin) Headline("Il cestino è vuoto", "vuoto", type.headlineMedium, Modifier.reveal(1))
        else Headline("Nessun elemento", "elemento", type.headlineMedium, Modifier.reveal(1))
        Spacer(Modifier.height(16.dp))
        if (h.filter != 0 || h.query.isNotEmpty()) GoldButton("Mostra tutto", filled = false, dense = true) { h.filter = 0; h.query = "" }
        else Text(if (favorites) "Tocca il cuore nel visore per ritrovarle qui." else if (bin) "Quello che elimini resta qui per 30 giorni." else if (places) "Le foto e i video con la posizione appariranno qui." else if (vault) "Apri una foto, o selezionane più d’una, e tocca Proteggi." else "Qui appariranno le foto e i video del dispositivo.",
            Modifier.reveal(2), DF.Muted, style = type.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun Folders(h: Hub) {
    val folders = remember(h.albums, h.query) { h.albums.filter { it.name.matchesText(h.query) } }
    val subjects = remember(h.groups, h.query) { h.groups.filter { h.query.isBlank() || it.subject.name.matchesText(h.query) } }
    val browsing = h.query.isBlank()
    val context = LocalContext.current
    // I ritratti dal server si chiedono tutti insieme all'apertura: scorrendo sono già in memoria.
    LaunchedEffect(h.groups) { h.groups.forEach { g -> g.portrait(context)?.let { SingletonImageLoader.get(context).enqueue(it) } } }
    if (folders.isEmpty() && subjects.isEmpty() && (!browsing || h.trash.isEmpty() && h.screenshots.isEmpty() && !h.protection.active)) { Empty(h); return }
    LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, gridBottom()),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // In cima: sotto persone e cartelle non si troverebbero.
        if (browsing) {
            if (h.hasTrash) item(key = "Cestino") {
                Quick(Icons.Rounded.DeleteOutline, "Cestino", if (h.trash.isEmpty()) "Vuoto" else count(h.trash.size, "elemento", "elementi")) { h.navigate(Route(1, TRASH)) }
            }
            if (h.screenshots.isNotEmpty()) item(key = "Screenshot") {
                Quick(Icons.Rounded.Screenshot, "Screenshot", count(h.screenshots.size, "elemento", "elementi")) { h.navigate(Route(1, SCREENSHOTS)) }
            }
            if (h.places.isNotEmpty()) item(key = "Luoghi") {
                Quick(Icons.Rounded.Place, "Luoghi", count(h.places.size, "posto", "posti")) { h.navigate(Route(1, PLACES)) }
            }
            if (h.gallery.isNotEmpty()) item(key = "Pulizia") {
                Quick(Icons.Rounded.CleaningServices, "Pulizia", if (h.similar.isEmpty()) "Nessun doppione" else count(h.similar.size, "gruppo simile", "gruppi simili")) { h.navigate(Route(1, CLEANUP)) }
            }
        }
        if (browsing && h.protection.active) item(key = "Protetta") {
            Quick(Icons.Rounded.Lock, "Protetta", "Chiusa a chiave") { h.navigate(Route(1, VAULT)) }
        }
        if (browsing && h.memories.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(top = 8.dp)) {
                Text("Ricordi", color = DF.Text, style = type.headlineSmall)
                Text("Un mese alla volta", color = DF.Muted, style = type.bodyMedium)
                LazyRow(Modifier.padding(top = 14.dp).bleed(), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(h.memories) { group ->
                        Box(thumbnail(h, group.first()).press { h.viewer = ViewerState(group, 0) }
                            .width(196.dp).height(224.dp).card()) {
                            Picture(group.first(), Modifier.fillMaxSize())
                            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Color.Transparent, 1f to DF.Bg.copy(.94f))))
                            Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
                                Text(MediaStoreRepo.monthLabel(group.first().date), color = DF.Text, style = type.headlineSmall)
                                Spacer(Modifier.height(6.dp))
                                Pill(count(group.size, "foto", "foto"))
                            }
                        }
                    }
                }
            }
        }
        listOf("Persone" to false, "Animali" to true).forEach { (title, animal) ->
            val shown = subjects.filter { it.subject.animal == animal }
            if (shown.isNotEmpty()) item(key = title, span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(top = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), DF.Text, style = type.headlineSmall)
                        Row(Modifier.press { h.navigate(Route(1, PEOPLE)); h.filter = if (animal) 2 else 1 }.heightIn(min = 48.dp).semantics { contentDescription = "Vedi tutti: $title" },
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("Vedi tutti", color = DF.Primary, style = type.labelLarge)
                            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(20.dp), DF.Primary)
                        }
                    }
                    LazyRow(Modifier.padding(top = 4.dp).bleed(), contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(shown, key = { it.album.id }) { group -> Face(group) { h.navigate(Route(1, group.album.id)) } }
                    }
                }
            }
        }
        if (browsing) item(key = "Riquadri", span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val scan = h.progress
                if (!h.recognize) Shelf(Icons.Rounded.Face, "Persone e animali", "Raggruppa le foto per volto, sul telefono. Tocca per attivare.") { h.toggleRecognize() }
                else if (scan != null) Shelf(Icons.Rounded.Face, "Cerco persone e animali", "${scan.first} di ${scan.second} · continua finché l’app è aperta")
                else if (h.groups.isEmpty()) Shelf(Icons.Rounded.Face, "Persone e animali", "Chi compare in almeno due foto apparirà qui.")
                if (folders.isNotEmpty()) Text("Cartelle", Modifier.padding(top = 14.dp), DF.Text, style = type.headlineSmall)
            }
        }
        cards(h, folders)
    }
}

/** Dove sono state fatte le foto e i video. */
@Composable
fun PlacesPage(h: Hub) {
    val places = remember(h.places, h.query) { h.places.filter { it.name.matchesText(h.query) } }
    if (places.isEmpty()) { Empty(h); return }
    LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, gridBottom()),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        cards(h, places)
        item(key = "Fonte", span = { GridItemSpan(maxLineSpan) }) {
            Text("Nomi dei luoghi: GeoNames, CC BY 4.0", Modifier.padding(top = 10.dp), DF.Muted, style = type.bodySmall,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/** Tutte le persone e gli animali insieme. */
@Composable
fun PeoplePage(h: Hub) {
    val both = h.groups.any { it.subject.animal } && h.groups.any { !it.subject.animal }
    val shown = remember(h.groups, h.query, h.filter) {
        h.groups.filter { (!both || h.filter == 0 || it.subject.animal == (h.filter == 2)) && it.subject.name.matchesText(h.query) }
    }
    LazyVerticalGrid(GridCells.Adaptive(92.dp), contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, gridBottom()),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (both) item(key = "Filtro", span = { GridItemSpan(maxLineSpan) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Tutti", "Persone", "Animali").forEachIndexed { i, label -> Chip(label, h.filter == i) { h.filter = i } }
            }
        }
        items(shown, key = { it.album.id }) { group ->
            Box(Modifier.animateItem(), contentAlignment = Alignment.TopCenter) { Face(group) { h.navigate(Route(1, group.album.id, PEOPLE)) } }
        }
        if (shown.isEmpty()) item(key = "Nessuno", span = { GridItemSpan(maxLineSpan) }) {
            Text(if (h.query.isNotBlank()) "Nessuno con questo nome" else "Chi compare in almeno due foto apparirà qui.", Modifier.padding(40.dp), DF.Muted,
                style = type.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

private fun LazyGridScope.cards(h: Hub, albums: List<Album>) = items(albums, key = { it.id }) { album ->
    Column(Modifier.animateItem().press { h.navigate(Route(1, album.id)) }.card().padding(8.dp)) {
        Picture(album.items.first(), Modifier.fillMaxWidth().aspectRatio(1.12f).clip(RoundedCornerShape(19.dp)).background(DF.SurfaceHigher))
        Text(album.name, Modifier.padding(start = 8.dp, end = 8.dp, top = 10.dp), DF.Text, style = type.titleMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(count(album.items.size, "elemento", "elementi"), Modifier.padding(start = 8.dp, top = 2.dp, bottom = 6.dp),
            DF.Muted, style = type.bodySmall)
    }
}

/** Le schede arrivano al bordo dello schermo anche se la pagina ha un margine. */
private fun Modifier.bleed() = layout { m, c ->
    val edge = 20.dp.roundToPx()
    val row = m.measure(c.copy(minWidth = 0, maxWidth = c.maxWidth + edge * 2))
    layout(c.maxWidth, row.height) { row.place(-edge, 0) }
}

/** Il ritratto che sta sul server, se sul telefono non c'è. Non si tiene su disco: la foto da cui viene può sparire. */
private fun Group.portrait(context: Context) = subject.portrait?.takeIf { subject.cover == null }?.let {
    ImageRequest.Builder(context).data(it).diskCachePolicy(CachePolicy.DISABLED).build()
}

/** [unnamed] sta al posto del nome che manca, [detail] al posto del numero di foto. */
@Composable
internal fun Face(group: Group, unnamed: String = "Dai un nome", detail: String = count(group.album.items.size, "elemento", "elementi"), open: () -> Unit) {
    Column(Modifier.press(onClick = open).width(92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val shape = Modifier.size(88.dp).clip(CircleShape).background(DF.SurfaceHigher).border(1.dp, DF.LineStrong, CircleShape)
        val crop = androidx.compose.ui.layout.ContentScale.Crop
        val portrait = group.portrait(LocalContext.current)
        group.subject.cover?.let { Image(it, null, shape, contentScale = crop) }
            ?: if (portrait != null) AsyncImage(portrait, null, shape, contentScale = crop) else Box(shape)
        Text(group.subject.name.ifEmpty { unnamed }, Modifier.padding(top = 8.dp),
            if (group.subject.name.isEmpty()) DF.Primary else DF.Text, style = type.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, color = DF.Muted, style = type.bodySmall, maxLines = 1)
    }
}

/** Una pagina che non è una cartella: due per riga sul telefono. */
@Composable
private fun Quick(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String, open: () -> Unit) {
    Column(Modifier.press(.97f, onClick = open).fillMaxWidth().card(22.dp).padding(14.dp, 13.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(22.dp), DF.Primary)
            Text(title, Modifier.padding(start = 10.dp), DF.Text, style = type.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(detail, Modifier.padding(top = 4.dp), DF.Muted, style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Riquadro largo quanto la pagina, tra i ricordi e le cartelle. */
@Composable
private fun Shelf(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String, open: (() -> Unit)? = null) {
    Row((if (open != null) Modifier.press(.97f, onClick = open) else Modifier).fillMaxWidth().card(22.dp).padding(16.dp, 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(26.dp), DF.Primary)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, color = DF.Text, style = type.titleMedium)
            Text(detail, Modifier.padding(top = 2.dp), DF.Muted, style = type.bodySmall)
        }
        if (open != null) Icon(Icons.Rounded.ChevronRight, null, Modifier.size(20.dp), DF.Muted)
    }
}

internal data class Section(val date: String, val start: Int, val count: Int)
internal data class Page(val list: List<Media>, val sections: List<Section>)

internal fun timeline(source: List<Media>, favorites: Set<String>?, q: String, kind: Int): Page {
    val list = ArrayList<Media>()
    val sections = ArrayList<Section>()
    var last: java.time.LocalDate? = null
    var date = ""
    var month = ""
    var start = 0
    for (m in source) {
        if (favorites != null && m.key !in favorites || kind == 1 && m.video || kind == 2 && !m.video) continue
        val day = MediaStoreRepo.day(m.date)
        if (day != last) {
            if (start < list.size) sections.add(Section(date, start, list.size - start))
            start = list.size
            last = day
            date = MediaStoreRepo.dayLabel(m.date)
            if (q.isNotBlank()) month = MediaStoreRepo.monthLabel(m.date)
        }
        if (q.isBlank() || m.name.matchesText(q) || m.bucket.matchesText(q) || m.place.matchesText(q) || month.matchesText(q) || date.matchesText(q) || m.text.matchesText(q)) list.add(m)
    }
    if (start < list.size) sections.add(Section(date, start, list.size - start))
    return Page(list, sections)
}

@Composable
fun Timeline(h: Hub, route: Route) {
    val query = h.query
    // Uno screenshot resta nella sua pagina, a meno che quello che si cerca non sia scritto lì dentro.
    val everywhere = route.tab == 0 && route.folder == null && query.isNotBlank()
    val source = if (route.folder != null) h.folder(route.folder)?.items.orEmpty() else if (route.tab == 2 || everywhere) h.all else h.gallery
    val favorites = h.favorites.takeIf { route.tab == 2 }
    val kind = h.filter
    val content by produceState<Page?>(null, source, favorites, query, kind) {
        value = withContext(Dispatchers.Default) { timeline(if (everywhere) source.filter { !it.screenshot || it.text.matchesText(query) } else source, favorites, query, kind) }
    }
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Tutto", "Foto", "Video").forEachIndexed { index, label ->
                Chip(label, kind == index, enabled = h.selection.isEmpty()) { h.filter = index }
            }
            Spacer(Modifier.weight(1f))
            Tool(Icons.Rounded.GridView, "Dimensione miniature") {
                h.setCols(when (h.columns) { 2 -> 3; 3 -> 5; else -> 2 })
            }
        }
        val page = content ?: return@Column
        if (page.list.isEmpty()) { Empty(h); return@Column }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val state = rememberLazyGridState()
            LaunchedEffect(query, kind) { if (query.isNotBlank() || kind != 0) state.scrollToItem(0) }
            val cols = (maxWidth.value / (375f / h.columns) + .5f).toInt().coerceIn(2, 12)
            LazyVerticalGrid(GridCells.Fixed(cols), state = state,
                modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(false)
                        var factor = 1f
                        var changed = false
                        do {
                            val event = awaitPointerEvent()
                            if (event.changes.size >= 2) {
                                factor *= event.calculateZoom()
                                event.changes.forEach { it.consume() }
                                if (!changed && (factor > 1.24f || factor < .8f)) {
                                    h.setCols((h.columns + if (factor > 1) -1 else 1).coerceIn(2, 6))
                                    changed = true
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }, contentPadding = PaddingValues(14.dp, 0.dp, 14.dp, gridBottom()),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                page.sections.forEach { section ->
                    item(key = "day" + page.list[section.start].key, span = { GridItemSpan(maxLineSpan) }, contentType = "date") {
                        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 18.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(section.date, color = DF.Text, style = type.titleLarge)
                            Pill(section.count.toString(), Modifier.padding(start = 10.dp))
                        }
                    }
                    items(section.count, key = { page.list[section.start + it].key }, contentType = { "media" }) { i ->
                        val index = section.start + i
                        val item = page.list[index]
                        Tile(item, h, Modifier.animateItem().aspectRatio(1f)) {
                            h.viewer = ViewerState(page.list, index)
                        }
                    }
                }
            }
            if (page.sections.size > 1 && (state.canScrollForward || state.canScrollBackward)) {
                DateHandle(page, state, Modifier.align(Alignment.TopEnd).padding(bottom = gridBottom()))
            }
        }
    }
}

private val handle = RoundedCornerShape(18.dp, 0.dp, 0.dp, 18.dp)

@Composable
private fun DateHandle(page: Page, state: LazyGridState, modifier: Modifier) {
    val starts = remember(page) { IntArray(page.sections.size) { page.sections[it].start + it } }
    val current by remember(state, starts) { derivedStateOf {
        val found = starts.binarySearch(state.firstVisibleItemIndex)
        if (found >= 0) found else (-found - 2).coerceAtLeast(0)
    } }
    var position by remember(starts) { mutableFloatStateOf(-1f) }
    val dragging = position >= 0f
    BoxWithConstraints(modifier.fillMaxHeight()) {
        val travel = (maxHeight - 52.dp).coerceAtLeast(1.dp)
        val fraction = if (dragging) position else if (!state.canScrollForward) 1f else current.toFloat() / starts.lastIndex
        val top by animateDpAsState(travel * fraction, if (dragging) snap() else spring(), label = "Data")
        val px = with(androidx.compose.ui.platform.LocalDensity.current) { travel.toPx() }
        Row(Modifier.offset(y = top), verticalAlignment = Alignment.CenterVertically) {
            if (dragging) {
                val section = page.sections[(fraction * starts.lastIndex + .5f).toInt()]
                Text(MediaStoreRepo.dayLabel(page.list[section.start].date, true),
                    Modifier.background(gold, CircleShape).padding(16.dp, 10.dp), DF.OnPrimary, style = type.labelLarge)
            }
            Box(Modifier.size(42.dp, 52.dp).draggable(
                state = rememberDraggableState { delta ->
                    position = (position.coerceAtLeast(0f) + delta / px).coerceIn(0f, 1f)
                    state.requestScrollToItem(starts[(position * starts.lastIndex + .5f).toInt()])
                }, orientation = Orientation.Vertical,
                onDragStarted = { position = (top.value / travel.value).coerceIn(0f, 1f) },
                onDragStopped = { position = -1f }
            ), contentAlignment = Alignment.CenterEnd) {
                Icon(Icons.Rounded.UnfoldMore, "Scorri per data", Modifier.size(29.dp, 46.dp)
                    .background(if (dragging) DF.Primary else DF.SurfaceHigher, handle).border(1.dp, DF.LineStrong, handle),
                    tint = if (dragging) DF.OnPrimary else DF.Primary)
            }
        }
    }
}

@Composable
private fun Tile(m: Media, h: Hub, modifier: Modifier, open: () -> Unit) {
    val selected = m.key in h.selection
    val inset by animateDpAsState(if (selected) 7.dp else 0.dp, spring(.65f), label = "Selezione")
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.then(thumbnail(h, m)).semantics { this.selected = selected }.press(onLongClick = { h.toggleSelect(m) }) {
        if (h.selection.isEmpty()) open() else h.toggleSelect(m)
    }.clip(shape).background(DF.SurfaceHigh).then(if (selected) Modifier.border(2.dp, DF.Primary, shape) else Modifier)) {
        Picture(m, Modifier.fillMaxSize().padding(inset.coerceAtLeast(0.dp)).clip(RoundedCornerShape(if (selected) 9.dp else 14.dp)))
        if (m.video) Row(Modifier.align(Alignment.BottomStart).padding(6.dp)
            .background(DF.Bg.copy(.78f), CircleShape).padding(start = 5.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.PlayArrow, "Video", Modifier.size(14.dp), DF.Primary)
            Text(MediaStoreRepo.duration(m.duration), color = DF.Text, style = type.labelSmall, maxLines = 1)
        }
        if (m.expires > 0) Pill(count(MediaStoreRepo.daysLeft(m.expires), "giorno", "giorni"),
            Modifier.align(Alignment.TopStart).padding(6.dp).background(DF.Bg.copy(.78f), CircleShape))
        else if (h.isFavorite(m)) Icon(Icons.Rounded.Favorite, "Preferito", Modifier.padding(6.dp).size(22.dp)
            .background(DF.Bg.copy(.7f), CircleShape).padding(4.dp), DF.Primary)
        if (m.remote && !m.protected) Icon(Icons.Rounded.CloudDone, "Solo sul NAS", Modifier.align(Alignment.BottomEnd).padding(6.dp).size(22.dp)
            .background(DF.Bg.copy(.7f), CircleShape).padding(4.dp), DF.Text)
        androidx.compose.animation.AnimatedVisibility(selected, Modifier.align(Alignment.TopEnd),
            enter = scaleIn(spring(.42f, 380f)), exit = scaleOut()) {
            Icon(Icons.Rounded.Check, "Selezionato", Modifier.padding(6.dp).size(24.dp).background(gold, CircleShape).padding(4.dp), DF.OnPrimary)
        }
    }
}

// Track only mounted tiles. After paging, return to the current item, not the first one.
@Composable
internal fun thumbnail(h: Hub, item: Media): Modifier {
    val slot = remember(item.key) { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(item.key) {
        onDispose {
            if (h.thumbnails[item.key] === slot[0]) h.thumbnails.remove(item.key)
        }
    }
    return Modifier.graphicsLayer { alpha = if (h.movingKey == item.key) 0f else 1f }.onGloballyPositioned {
        slot[0] = it
        h.thumbnails[item.key] = it
    }
}
