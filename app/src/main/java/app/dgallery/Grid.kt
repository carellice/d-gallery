package app.dgallery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.roundToInt

private data class Section(val label: String, val items: List<Media>, val offset: Int)

/** Raggruppa per giorno, o per mese quando le colonne sono tante. */
private fun sections(items: List<Media>, byMonth: Boolean): List<Section> {
    val cal = Calendar.getInstance()
    val out = ArrayList<Section>()
    var start = 0
    var currentKey = -1
    fun close(end: Int) {
        if (end > start) {
            val first = items[start]
            val label = if (byMonth) MediaStoreRepo.monthLabel(first.date) else MediaStoreRepo.dayLabel(first.date)
            out += Section(label, items.subList(start, end), start)
        }
    }
    items.forEachIndexed { i, m ->
        cal.timeInMillis = m.date
        val key = cal.get(Calendar.YEAR) * 1000 + if (byMonth) cal.get(Calendar.MONTH) else cal.get(Calendar.DAY_OF_YEAR)
        if (key != currentKey) {
            close(i)
            start = i
            currentKey = key
        }
    }
    close(items.size)
    return out
}

/**
 * Griglia di foto e video divisa per giorni. Due dita allargano o stringono le colonne,
 * la maniglia a destra scorre veloce mostrando la data.
 */
@Composable
fun MediaGrid(
    hub: Hub,
    items: List<Media>,
    wide: Boolean,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    top: PaddingValues = PaddingValues(0.dp),
    header: LazyGridScope.() -> Unit = {},
) {
    val cols = (hub.columns + if (wide) 2 else 0).coerceIn(2, 9)
    val byMonth = hub.columns >= 5
    val groups = remember(items, byMonth) { sections(items, byMonth) }
    // Etichetta di ogni posizione della griglia, per la bolla della maniglia.
    val labels = remember(groups) {
        buildList { groups.forEach { g -> add(g.label); repeat(g.items.size) { add(g.label) } } }
    }
    val gap by animateDpAsState(if (cols >= 6) 2.dp else 3.dp, label = "gap")
    val corner by animateDpAsState(when { cols <= 2 -> 22.dp; cols == 3 -> 16.dp; cols == 4 -> 12.dp; else -> 6.dp }, label = "corner")
    val haptic = LocalHapticFeedback.current
    val selecting = hub.selection.isNotEmpty()

    Box(modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(cols),
            state = state,
            modifier = Modifier.fillMaxSize().pinchColumns(hub.columns) { hub.setCols(it); haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = top.calculateTopPadding(), bottom = 140.dp),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            header()
            groups.forEach { g ->
                item(key = "h" + g.label + g.offset, span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                    SectionHeader(g.label, g.items.size, Modifier.animateItem())
                }
                itemsIndexed(g.items, key = { _, m -> m.key }, contentType = { _, _ -> "tile" }) { i, m ->
                    Tile(
                        m, corner = corner, favorite = hub.isFavorite(m),
                        selecting = selecting, selected = m.key in hub.selection,
                        modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
                            .onGloballyPositioned { hub.tiles[m.key] = it.boundsInRoot() },
                        onClick = { if (selecting) hub.toggleSelect(m) else hub.open(items, g.offset + i) },
                        onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); hub.toggleSelect(m) },
                    )
                }
            }
        }
        if (items.size > 60) FastScroller(state, labels, Modifier.align(Alignment.CenterEnd).padding(top = top.calculateTopPadding()))
    }
}

/** Due dita: allargando le miniature crescono (meno colonne), stringendo diventano di più. */
private fun Modifier.pinchColumns(current: Int, onChange: (Int) -> Unit) = pointerInput(current) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var zoom = 1f
        var done = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.size >= 2) {
                zoom *= event.calculateZoom()
                event.changes.forEach { it.consume() }
                if (!done && (zoom > 1.25f || zoom < 0.8f)) {
                    val next = (current + if (zoom > 1f) -1 else 1).coerceIn(2, 6)
                    if (next != current) onChange(next)
                    done = true
                }
            }
        } while (event.changes.any { it.pressed })
    }
}

@Composable
private fun SectionHeader(label: String, count: Int, modifier: Modifier) {
    Row(modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 22.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
        Text(label, style = Type.name.copy(fontSize = 17.sp, fontWeight = FontWeight.ExtraBold), modifier = Modifier.weight(1f))
        Text("$count", style = Type.small.copy(color = Palette.faint))
    }
}

@Composable
fun Tile(
    m: Media,
    corner: androidx.compose.ui.unit.Dp,
    favorite: Boolean,
    selecting: Boolean,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val inset by animateFloatAsState(if (selected) 0.84f else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "sel")
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(380)) }
    Box(
        modifier.aspectRatio(1f)
            .graphicsLayer { alpha = enter.value; val s = 0.88f + 0.12f * enter.value; scaleX = s; scaleY = s }
            .bouncy(0.93f, onLongPress = onLongClick, onClick = onClick),
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { scaleX = inset; scaleY = inset }
                .clip(RoundedCornerShape(corner)).background(Palette.panel),
        ) {
            AsyncImage(m.uri, m.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (m.video) {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color(0x99000000))))
                Row(Modifier.align(Alignment.BottomEnd).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(14.dp))
                    Text(MediaStoreRepo.duration(m.duration), style = Type.small.copy(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold))
                }
            }
            if (favorite) Icon(
                Icons.Rounded.Favorite, null, tint = Palette.coral,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).size(15.dp),
            )
        }
        if (selected) Box(Modifier.fillMaxSize().graphicsLayer { scaleX = inset; scaleY = inset }
            .border(2.5.dp, Palette.brand, RoundedCornerShape(corner)))
        AnimatedVisibility(selecting, Modifier.align(Alignment.TopStart).padding(7.dp), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
            Box(
                Modifier.size(22.dp).clip(CircleShape)
                    .then(if (selected) Modifier.background(Palette.brand) else Modifier.background(Color(0x55000000)).border(1.5.dp, Color.White, CircleShape)),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedVisibility(selected, enter = scaleIn(spring(0.4f)), exit = scaleOut()) {
                    Icon(Icons.Rounded.Check, null, tint = Palette.ink, modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}

/** Maniglia di scorrimento veloce: appare mentre si scorre, si trascina, mostra il giorno. */
@Composable
private fun FastScroller(state: LazyGridState, labels: List<String>, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.collect { scrolling ->
            if (scrolling) visible = true else { delay(1400); if (!dragging) visible = false }
        }
    }
    val fraction by remember {
        derivedStateOf {
            val total = state.layoutInfo.totalItemsCount
            if (total <= 1) 0f else state.firstVisibleItemIndex.toFloat() / (total - 1)
        }
    }
    val alpha by animateFloatAsState(if (visible || dragging) 1f else 0f, label = "fs")
    BoxWithConstraints(modifier.fillMaxHeight().width(240.dp).padding(vertical = 20.dp).padding(bottom = 120.dp).graphicsLayer { this.alpha = alpha }) {
        val trackPx = with(LocalDensity.current) { (maxHeight - 48.dp).toPx() }
        val thumbY = (fraction * trackPx).roundToInt()
        // Solo la striscia sul bordo prende il dito, e solo quando la maniglia si vede: le miniature sotto restano toccabili.
        Box(
            Modifier.align(Alignment.TopEnd).fillMaxHeight().width(36.dp).then(
                if (!visible && !dragging) Modifier else Modifier.pointerInput(labels.size) {
                    detectVerticalDragGestures(
                        onDragStart = { dragging = true; visible = true },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, _ ->
                        change.consume()
                        val f = ((change.position.y - 24.dp.toPx()) / trackPx).coerceIn(0f, 1f)
                        val total = state.layoutInfo.totalItemsCount
                        scope.launch { state.scrollToItem((f * (total - 1)).roundToInt().coerceAtLeast(0)) }
                    }
                },
            ),
        )
        run {
            Box(
                Modifier.align(Alignment.TopEnd).offset { IntOffset(0, thumbY) }.padding(end = 4.dp)
                    .size(width = 6.dp, height = 48.dp).clip(CircleShape).background(Palette.brand),
            )
            AnimatedVisibility(
                dragging, Modifier.align(Alignment.TopEnd).offset { IntOffset(0, thumbY) }.padding(end = 18.dp),
                enter = fadeIn() + scaleIn(transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f)),
                exit = fadeOut() + scaleOut(transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f)),
            ) {
                val label = labels.getOrNull(state.firstVisibleItemIndex - (state.layoutInfo.totalItemsCount - labels.size)) ?: ""
                Box(
                    Modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).background(Palette.raised)
                        .border(1.dp, Palette.line, RoundedCornerShape(24.dp)).padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, style = Type.name.copy(fontSize = 14.sp), maxLines = 1, softWrap = false) }
            }
        }
    }
}
