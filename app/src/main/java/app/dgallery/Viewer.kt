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

import android.view.Gravity
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.compose.foundation.pager.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.abs
import coil3.request.ImageRequest

@Composable
fun Viewer(h: Hub, state: ViewerState) {
    val pager = rememberPagerState(initialPage = state.start) { state.items.size }
    val index = pager.currentPage.coerceIn(state.items.indices)
    val current = state.items[index]
    var chrome by remember { mutableStateOf(true) }
    var details by remember { mutableStateOf(false) }
    var editing by remember(current.key) { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val y by animateFloatAsState(drag, if (drag == 0f) spring(.74f) else snap(), label = "Trascina")
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    var viewport by remember { mutableStateOf(Offset.Zero) }
    var target by remember { mutableStateOf<Rect?>(null) }
    fun locate(): Rect? {
        val tile = h.thumbnails[current.key]?.takeIf { it.isAttached } ?: return null
        if (tile.boundsInRoot().isEmpty) return null
        return Rect(tile.positionInRoot(), Size(tile.size.width.toFloat(), tile.size.height.toFloat()))
    }
    val close: () -> Unit = {
        if (!closing) {
            target = locate()
            closing = true
        }
    }
    DisposableEffect(Unit) { onDispose { h.movingKey = null } }
    LaunchedEffect(current.key) { h.movingKey = current.key }
    BackHandler(onBack = close)
    LaunchedEffect(closing) {
        if (closing) {
            progress.animateTo(0f, tween(340, easing = CubicBezierEasing(.35f, 0f, .18f, 1f)))
            h.viewer = null
        } else {
            target = locate()
            progress.animateTo(1f, tween(430, easing = CubicBezierEasing(.2f, .7f, .15f, 1f)))
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().drawBehind {
        drawRect(Color.Black, alpha = progress.value * (1f - y / size.height).coerceIn(.35f, 1f))
    }.safeDrawingPadding().onGloballyPositioned { viewport = it.positionInRoot() }) {
        val large = maxWidth > 640.dp
        val compact = maxHeight < 500.dp
        val settled by remember(closing) { derivedStateOf { progress.value == 1f && !closing } }
        val showTools by remember { derivedStateOf { progress.value > .72f } }
        HorizontalPager(pager, Modifier.fillMaxSize().graphicsLayer {
            alpha = if (target == null) progress.value else 1f
        }.drawWithContent {
            val t = progress.value
            val tile = target?.translate(-viewport)
            val fraction = (y / size.height).coerceIn(0f, .25f)
            val full = 1f - fraction
            val destination = center + Offset(0f, y)
            // Map the fitted picture onto the cropped thumbnail without stretching it.
            val w = current.width.coerceAtLeast(1)
            val hgt = current.height.coerceAtLeast(1)
            val fit = minOf(size.width / w, size.height / hgt)
            val start = if (tile == null) .88f else maxOf(tile.width / (w * fit), tile.height / (hgt * fit))
            val scale = start + (full - start) * t
            val position = lerp(tile?.center ?: center, destination, t)
            val offset = position - center
            val content = this
            fun paint() {
                withTransform({
                    translate(offset.x, offset.y)
                    scale(scale, scale, center)
                }) { content.drawContent() }
            }
            if (t >= 1f || tile == null) paint()
            else {
                val frame = lerp(tile, Rect(destination - center * full, destination + center * full), t)
                val path = Path().apply { addRoundRect(RoundRect(frame, CornerRadius(14.dp.toPx() * (1f-t)))) }
                clipPath(path) { paint() }
            }
        }, userScrollEnabled = settled, key = { state.items[it].key }, pageSpacing = 10.dp) { i ->
            val item = state.items[i]
            val active = i == index && settled
            Box(Modifier.fillMaxSize().graphicsLayer {
                val distance = abs(pager.getOffsetDistanceInPages(i)).coerceAtMost(1f)
                alpha = 1f - distance * .5f
                scaleX = 1f - distance * .08f
                scaleY = scaleX
            }, contentAlignment = Alignment.Center) {
                if (item.video && active && !editing && !pager.isScrollInProgress) {
                    Movie(item, chrome) { chrome = !chrome }
                } else {
                    Photo(item, active, { chrome = !chrome }, { drag = it }, close)
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(chrome && drag == 0f && !closing && showTools, Modifier.align(Alignment.TopCenter),
            enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut() + slideOutVertically { -it / 2 }) {
            Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(.8f), Color.Transparent)))
                .padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Tool(Icons.Rounded.Close, "Chiudi", Color.White, close)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(MediaStoreRepo.dayLabel(current.date, true), fontWeight = FontWeight.Medium, color = Color.White)
                    Text("${index + 1} di ${state.items.size}", color = Color.LightGray, fontSize = 12.sp)
                }
                Tool(Icons.Rounded.Info, "Dettagli", Color.White) { details = true }
            }
        }
        androidx.compose.animation.AnimatedVisibility(chrome && drag == 0f && !closing && showTools, Modifier.align(Alignment.BottomCenter),
            enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
            Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.84f)))),
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (!compact && !current.video && state.items.size > 1) {
                    Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val count = if (large) 11 else 7
                        val first = (index - count / 2).coerceIn(0, (state.items.size - count).coerceAtLeast(0))
                        for (i in first until minOf(first + count, state.items.size)) key(state.items[i].key) {
                            val size by animateDpAsState(if (i == index) 46.dp else 29.dp, spring(.65f), label = "Fotogramma")
                            val shape = RoundedCornerShape(8.dp)
                            Picture(state.items[i], Modifier.width(size).height(44.dp).clip(shape)
                                .then(if (i == index) Modifier.border(2.dp, Color.White, shape) else Modifier)
                                .clickable { scope.launch { pager.animateScrollToPage(i) } })
                        }
                    }
                }
                Row(Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly) {
                    Tool(Icons.Rounded.Share, "Condividi", Color.White) { h.share(listOf(current)) }
                    Tool(Icons.Rounded.Edit, "Modifica", Color.White) { editing = true }
                    val fav = h.isFavorite(current)
                    val scale by animateFloatAsState(if (fav) 1.24f else 1f, spring(.32f, 360f), label = "Cuore")
                    IconButton({ h.toggleFavorite(listOf(current)) }) {
                        Icon(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Preferiti",
                            Modifier.graphicsLayer { scaleX = scale; scaleY = scale }, if (fav) rose else Color.White)
                    }
                    Tool(Icons.Rounded.DeleteOutline, "Elimina", Color.White) { h.remove(listOf(current)) }
                }
            }
        }
    }
    if (editing) Editor(current) { saved ->
        editing = false
        if (saved) {
            h.toast = "Copia salvata"
            h.reload()
            close()
        }
    }
    if (details) AlertDialog(onDismissRequest = { details = false },
        title = { Text("Dettagli", fontFamily = book) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(current.name, fontWeight = FontWeight.SemiBold)
                Text(current.bucket)
                Text(java.text.SimpleDateFormat("d MMMM yyyy · HH:mm", java.util.Locale.ITALIAN).format(current.date))
                Text("${current.width} × ${current.height}  ·  " + MediaStoreRepo.bytes(current.size))
                Text(current.mime + if (current.video) " · " + MediaStoreRepo.duration(current.duration) else "")
            }
        }, confirmButton = { TextButton({ details = false }) { Text("Chiudi") } })
}

@Composable
internal fun Photo(m: Media, active: Boolean, toggle: () -> Unit, pull: (Float) -> Unit, close: () -> Unit) {
    var zoom by remember(active) { mutableFloatStateOf(1f) }
    var pan by remember(active) { mutableStateOf(Offset.Zero) }
    var touching by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(zoom, if (touching) snap() else spring(.82f), label = "Zoom")
    val shift by animateOffsetAsState(pan, if (touching) snap() else spring(.82f), label = "Posizione")
    val context = LocalContext.current
    val model = remember(m, zoom > 1f) {
        ImageRequest.Builder(context).data(m.uri).placeholderMemoryCacheKey("tile-" + m.uri).apply { if (zoom > 1f) size(3200, 3200) }.build()
    }
    Box(Modifier.fillMaxSize().semantics {
        stateDescription = if (zoom > 1f) "Ingrandita" else "Intera"
    }.pointerInput(m.key, active) {
        if (!active) return@pointerInput
        fun limit(point: Offset, z: Float): Offset {
            val fit = minOf(size.width.toFloat() / m.width.coerceAtLeast(1), size.height.toFloat() / m.height.coerceAtLeast(1))
            val x = ((m.width * fit * z - size.width) / 2f).coerceAtLeast(0f)
            val y = ((m.height * fit * z - size.height) / 2f).coerceAtLeast(0f)
            return Offset(point.x.coerceIn(-x, x), point.y.coerceIn(-y, y))
        }
        awaitEachGesture {
            awaitFirstDown(false)
            var moving = Offset.Zero
            var vertical = false
            var pinch = false
            do {
                val event = awaitPointerEvent()
                val delta = event.calculatePan()
                moving += delta
                if (event.changes.size > 1) pinch = true
                if (pinch || zoom > 1f && moving.getDistance() > viewConfiguration.touchSlop) {
                    touching = true
                    val next = (zoom * event.calculateZoom()).coerceIn(1f, 6f)
                    val center = event.calculateCentroid(false)
                    if (center != Offset.Unspecified) {
                        val anchor = center - Offset(size.width / 2f, size.height / 2f)
                        pan = limit((pan - anchor) * (next / zoom) + anchor + delta, next)
                    }
                    zoom = next
                    event.changes.forEach { it.consume() }
                } else if (vertical || moving.y > viewConfiguration.touchSlop && moving.y > abs(moving.x)) {
                    vertical = true
                    pull(moving.y.coerceAtLeast(0f))
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
            touching = false
            if (vertical && !pinch && moving.y > size.height * .17f) close()
            else if (vertical) pull(0f)
        }
    }.pointerInput(m.key, active) {
        if (!active) return@pointerInput
        detectTapGestures(onTap = { toggle() }, onDoubleTap = {
            zoom = if (zoom > 1f) 1f else 2.5f
            pan = Offset.Zero
        })
    }) {
        AsyncImage(model, m.name, Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale; scaleY = scale; translationX = shift.x; translationY = shift.y
        }, contentScale = ContentScale.Fit)
    }
}

@Composable
private fun Movie(m: Media, chrome: Boolean, toggle: () -> Unit) {
    var player by remember { mutableStateOf<VideoView?>(null) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(m.duration.toFloat().coerceAtLeast(1f)) }
    var seeking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose { player?.pause() }
    }
    LaunchedEffect(player) {
        while (player != null) {
            player?.let {
                playing = it.isPlaying
                if (!seeking) position = it.currentPosition.toFloat()
            }
            kotlinx.coroutines.delay(180)
        }
    }
    AndroidView(factory = { context ->
        FrameLayout(context).apply {
            val view = VideoView(context)
            addView(view, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            view.setOnErrorListener { _, _, _ -> failed = true; true }
            view.setOnPreparedListener {
                duration = it.duration.toFloat().coerceAtLeast(1f)
                view.seekTo(1)
            }
            view.setVideoURI(m.uri)
            player = view
        }
    }, modifier = Modifier.fillMaxSize(), onRelease = { player?.stopPlayback(); player = null })
    Box(Modifier.fillMaxSize().clickable { toggle() }, contentAlignment = Alignment.Center) {
        if (failed) Text("Impossibile riprodurre questo video", color = Color.White)
        else if (chrome || !playing) {
            FilledIconButton({
                player?.let { if (it.isPlaying) it.pause() else it.start() }
            }, Modifier.size(60.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(.65f))) {
                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pausa" else "Riproduci",
                    Modifier.size(36.dp), Color.White)
            }
            if (chrome) Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 58.dp, start = 16.dp, end = 16.dp)
                .background(Color.Black.copy(.65f), CircleShape).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(MediaStoreRepo.duration(position.toLong()), color = Color.White, fontSize = 12.sp)
                Slider(position.coerceIn(0f, duration), { seeking = true; position = it }, Modifier.weight(1f).padding(horizontal = 12.dp),
                    valueRange = 0f..duration, onValueChangeFinished = { player?.seekTo(position.toInt()); seeking = false })
                Text(MediaStoreRepo.duration(duration.toLong()), color = Color.White, fontSize = 12.sp)
            }
        }
    }
}
