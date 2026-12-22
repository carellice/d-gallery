package app.dgallery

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
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.saveable.rememberSaveableStateHolder

private val sections = listOf("Galleria" to Icons.Rounded.PhotoLibrary, "Album" to Icons.Rounded.CollectionsBookmark,
    "Preferiti" to Icons.Rounded.Favorite)

@Composable
fun Library(h: Hub, request: () -> Unit) {
    val holder = rememberSaveableStateHolder()
    val selecting = h.selection.isNotEmpty()
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val wide = maxWidth >= 740.dp && maxHeight >= 430.dp
        Row {
            if (wide) Sidebar(h, selecting)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Header(h)
                if (h.partial && !selecting && !h.searching) {
                    TextButton(request, Modifier.padding(start = 10.dp)) { Text("Accesso limitato · Scegli altri elementi") }
                }
                AnimatedContent(h.route, Modifier.weight(1f).fillMaxWidth(), label = "Sezione",
                    transitionSpec = {
                        val dir = if (targetState.folder != null || targetState.tab > initialState.tab) 1 else -1
                        (slideInHorizontally(tween(300)) { dir * it / 7 } + fadeIn(tween(240))) togetherWith
                            (slideOutHorizontally(tween(230)) { -dir * it / 10 } + fadeOut(tween(160)))
                    }) { route ->
                    CompositionLocalProvider(LocalFloating provides !wide) {
                        holder.SaveableStateProvider("${route.tab}/${route.folder}") {
                            when {
                                !h.loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                                h.failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Button({ h.reload() }) { Text("Riprova a leggere la galleria") }
                                }
                                route == Route(1) -> Folders(h)
                                else -> Timeline(h, route)
                            }
                        }
                    }
                }
                if (wide && selecting) Actions(h)
            }
        }
        if (!wide) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 12.dp)
                    .widthIn(max = 410.dp).fillMaxWidth(),
                shape = CircleShape, shadowElevation = 10.dp,
                color = colors.surface, border = BorderStroke(1.dp, colors.onSurface.copy(.12f))
            ) {
                AnimatedContent(selecting, label = "Barra fluttuante") { actions ->
                    if (actions) Actions(h) else Navigation(h, false)
                }
            }
        }
    }
}

@Composable
internal fun gridBottom() = if (LocalFloating.current) 102.dp else 24.dp
private val LocalFloating = staticCompositionLocalOf { false }

@Composable
private fun Header(h: Hub) {
    val title = h.albums.find { it.id == h.route.folder }?.name ?: sections[h.route.tab].first
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 70.dp),
        verticalAlignment = Alignment.CenterVertically) {
        when {
            h.selection.isNotEmpty() -> {
                Tool(Icons.Rounded.Close, "Annulla") { h.selection = emptySet() }
                Text("${h.selection.size} selezionati", fontSize = 21.sp)
            }
            h.searching -> {
                val focus = remember { FocusRequester() }
                Tool(Icons.AutoMirrored.Rounded.ArrowBack, "Indietro") { h.back() }
                BasicTextField(h.query, { h.query = it }, Modifier.weight(1f).focusRequester(focus),
                    singleLine = true, textStyle = LocalTextStyle.current.copy(color = colors.onSurface, fontSize = 18.sp),
                    cursorBrush = SolidColor(colors.primary), decorationBox = { field ->
                        if (h.query.isBlank()) Text(if (h.route == Route(1)) "Cerca album" else "Nome, album o mese", color = colors.onSurfaceVariant)
                        field()
                    })
                if (h.query.isNotEmpty()) Tool(Icons.Rounded.Close, "Cancella") { h.query = "" }
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
            else -> {
                if (h.route.folder != null) Tool(Icons.AutoMirrored.Rounded.ArrowBack, "Album") { h.back() }
                Crossfade(title, Modifier.weight(1f), label = "Titolo") {
                    Text(it, Modifier.padding(start = 8.dp), fontFamily = book, fontSize = 32.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, letterSpacing = (-1).sp)
                }
                if (h.route != Route(1) && h.all.isNotEmpty()) {
                    Tool(Icons.Rounded.Slideshow, "Presentazione") {
                        val items = when {
                            h.route.folder != null -> h.albums.find { it.id == h.route.folder }?.items.orEmpty()
                            h.route.tab == 2 -> h.all.filter(h::isFavorite)
                            else -> h.all
                        }
                        if (items.isEmpty()) h.toast = "Nessun elemento da mostrare"
                        else h.slides = Slides(title, items)
                    }
                }
                Tool(Icons.Rounded.Search, "Cerca") { h.searching = true }
                Tool(Icons.Rounded.Tune, "Opzioni") { h.infoOpen = true }
            }
        }
    }
}

@Composable
private fun Sidebar(h: Hub, selecting: Boolean) {
    Column(Modifier.width(214.dp).fillMaxHeight().background(colors.surfaceVariant)
        .verticalScroll(rememberScrollState()).padding(14.dp)) {
        Row(Modifier.padding(8.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.FilterVintage, null, tint = colors.primary)
            Text("D Gallery", Modifier.padding(start = 10.dp), fontFamily = book, fontSize = 24.sp)
        }
        if (!selecting) {
            Navigation(h, true)
            Text("ALBUM", Modifier.padding(14.dp, 20.dp), color = colors.onSurfaceVariant, fontSize = 12.sp, letterSpacing = 2.sp)
            h.albums.take(10).forEach { a ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (h.route.folder == a.id) colors.primaryContainer else Color.Transparent)
                    .clickable { h.navigate(Route(1, a.id)) }.padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Picture(a.items.first(), Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)))
                    Text(a.name, Modifier.weight(1f).padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun Navigation(h: Hub, rail: Boolean) {
    @Composable fun Destination(index: Int, modifier: Modifier) {
        val active = h.route.tab == index
        val (name, icon) = sections[index]
        val fill by animateColorAsState(if (active) colors.primaryContainer else Color.Transparent, label = "Sfondo")
        val tint by animateColorAsState(if (active) colors.onPrimaryContainer else colors.onSurfaceVariant, label = "Testo")
        val size by animateFloatAsState(if (active) 1.12f else 1f, spring(.52f), label = "Icona")
        val button = modifier.height(if (rail) 50.dp else 56.dp).clip(if (rail) RoundedCornerShape(22.dp) else CircleShape)
            .background(fill).clickable { h.navigate(Route(index)) }
        val iconScale = Modifier.graphicsLayer { scaleX = size; scaleY = size }
        if (rail) {
            Row(button.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, iconScale, tint)
                Text(name, Modifier.padding(start = 10.dp), color = tint, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        } else {
            Column(button, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(icon, null, iconScale.size(22.dp), tint)
                Text(name, color = tint, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 1, fontWeight = FontWeight.Medium)
            }
        }
    }
    if (rail) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        sections.indices.forEach { Destination(it, Modifier.fillMaxWidth()) }
    } else Row(Modifier.fillMaxWidth().padding(6.dp)) {
        sections.indices.forEach {
            val width by animateFloatAsState(if (it == h.route.tab) 1.14f else 1f, label = "Scheda")
            Destination(it, Modifier.weight(width))
        }
    }
}

@Composable
private fun Actions(h: Hub) {
    Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        Tool(Icons.Rounded.Share, "Condividi") { h.share(h.selected()) }
        val fav = h.selection.isNotEmpty() && h.favorites.containsAll(h.selection)
        Tool(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Preferiti") {
            h.toggleFavorite(h.selected())
            h.selection = emptySet()
        }
        Tool(Icons.Rounded.DeleteOutline, "Elimina") { h.remove(h.selected()) }
    }
}
