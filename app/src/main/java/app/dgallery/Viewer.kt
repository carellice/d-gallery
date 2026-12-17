package app.dgallery

import android.app.Activity
import android.media.MediaPlayer
import android.net.Uri
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Rettangolo in cui sta un'immagine w×h adattata allo schermo W×H. */
private fun fitRect(w: Int, h: Int, W: Float, H: Float): Rect {
    val iw = if (w > 0) w.toFloat() else W
    val ih = if (h > 0) h.toFloat() else W
    val s = min(W / iw, H / ih)
    val fw = iw * s
    val fh = ih * s
    return Rect((W - fw) / 2, (H - fh) / 2, (W + fw) / 2, (H + fh) / 2)
}

/**
 * Visore a tutto schermo. Si apre "crescendo" dalla miniatura toccata e ci torna dentro quando si chiude;
 * si sfoglia di lato, si chiude trascinando in giù, si ingrandisce con due dita o con un doppio tocco.
 */
@Composable
fun Viewer(hub: Hub, state: ViewerState) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val items = state.items
    val pager = rememberPagerState(state.start.coerceIn(0, (items.size - 1).coerceAtLeast(0))) { items.size }
    val current = items.getOrNull(pager.currentPage)
    val enter = remember { Animatable(0f) }
    val drag = remember { Animatable(0f) }
    var chrome by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf(false) }
    var zoomed by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf(state.origin) }

    LaunchedEffect(Unit) { enter.animateTo(1f, spring(0.82f, Spring.StiffnessLow)) }

    // Chiusura: torna nella miniatura della foto che si sta guardando, se è sullo schermo; altrimenti svanisce.
    LaunchedEffect(hub.viewerClosing) {
        if (!hub.viewerClosing) return@LaunchedEffect
        target = current?.let { hub.tiles[it.key] }?.takeIf { state.origin != null }
        launch { drag.animateTo(0f, spring(0.9f, Spring.StiffnessMediumLow)) }
        enter.animateTo(0f, spring(1f, Spring.StiffnessMediumLow, visibilityThreshold = 0.002f))
        hub.viewer = null
        hub.viewerClosing = false
    }

    // Barre di sistema nascoste insieme ai comandi, per vedere la foto pulita.
    val window = (context as? Activity)?.window
    DisposableEffect(chrome) {
        window?.let {
            val c = WindowCompat.getInsetsController(it, it.decorView)
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (chrome) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { window?.let { WindowCompat.getInsetsController(it, it.decorView).show(WindowInsetsCompat.Type.systemBars()) } }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val W = constraints.maxWidth.toFloat()
        val H = constraints.maxHeight.toFloat()
        val p = enter.value
        val dragFrac = (abs(drag.value) / H).coerceIn(0f, 1f)
        val fit = current?.let { fitRect(it.width, it.height, W, H) } ?: Rect(0f, 0f, W, H)
        val origin = target
        // Finestra visibile: dalla miniatura (quadrata, ritagliata) a tutto schermo.
        val clip = if (origin != null) lerp(origin, Rect(0f, 0f, W, H), p) else Rect(0f, 0f, W, H)
        val coverScale = if (origin != null) max(origin.width / fit.width, origin.height / fit.height) else 1f
        val scale = if (origin != null) lerp(coverScale, 1f, p) else 0.86f + 0.14f * p
        val shift = if (origin != null) (origin.center - Offset(W / 2, H / 2)) * (1f - p) else Offset.Zero

        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = (p * (1f - dragFrac * 1.6f)).coerceIn(0f, 1f))))

        Box(
            Modifier.fillMaxSize()
                .drawWithContent { clipRect(clip.left, clip.top, clip.right, clip.bottom) { this@drawWithContent.drawContent() } }
                .graphicsLayer {
                    val dz = 1f - dragFrac * 0.45f
                    scaleX = scale * dz; scaleY = scale * dz
                    translationX = shift.x
                    translationY = shift.y + drag.value
                    alpha = if (origin == null) p.coerceIn(0f, 1f) else 1f
                },
        ) {
            HorizontalPager(
                pager, Modifier.fillMaxSize(),
                userScrollEnabled = !zoomed,
                pageSpacing = 18.dp,
                beyondViewportPageCount = 1,
                key = { items[it].key },
            ) { page ->
                val m = items[page]
                MediaPage(
                    m, W, H, isCurrent = page == pager.currentPage && p > 0.95f,
                    onTap = { chrome = !chrome },
                    onZoom = { zoomed = it },
                    onDrag = { dy -> scope.launch { drag.snapTo(drag.value + dy) } },
                    onDragEnd = {
                        if (abs(drag.value) > H * 0.12f) hub.viewerClosing = true
                        else scope.launch { drag.animateTo(0f, spring(0.6f, Spring.StiffnessMedium)) }
                    },
                )
            }
        }

        val chromeAlpha by animateFloatAsState(if (chrome && !hub.viewerClosing) 1f else 0f, tween(220), label = "chrome")
        if (current != null && chromeAlpha > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = chromeAlpha * p * (1f - dragFrac * 3).coerceIn(0f, 1f) }) {
            TopChrome(current, pager.currentPage, items.size, Modifier.align(Alignment.TopCenter)) { hub.viewerClosing = true }
            BottomChrome(
                fav = hub.isFavorite(current),
                modifier = Modifier.align(Alignment.BottomCenter),
                onShare = { hub.share(listOf(current)) },
                onFav = { hub.toggleFavorite(listOf(current)) },
                onInfo = { info = !info },
                onDelete = { hub.delete(listOf(current)) },
            )
        }
        AnimatedVisibility(
            info && current != null, Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(spring(0.75f, Spring.StiffnessLow)) { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            var last by remember { mutableStateOf(current) }
            if (current != null) last = current
            last?.let { InfoCard(it) { info = false } }
        }
    }
}

@Composable
private fun MediaPage(
    m: Media,
    W: Float,
    H: Float,
    isCurrent: Boolean,
    onTap: () -> Unit,
    onZoom: (Boolean) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var hiRes by remember { mutableStateOf(false) }
    val fit = remember(m, W, H) { fitRect(m.width, m.height, W, H) }
    val onZoomNow by rememberUpdatedState(onZoom)
    val onDragNow by rememberUpdatedState(onDrag)
    val onDragEndNow by rememberUpdatedState(onDragEnd)

    fun clamp(o: Offset, s: Float): Offset {
        val mx = max(0f, (fit.width * s - W) / 2)
        val my = max(0f, (fit.height * s - H) / 2)
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }

    fun animateTo(s: Float, o: Offset) = scope.launch {
        val s0 = scale
        val o0 = offset
        animate(0f, 1f, animationSpec = spring(0.85f, Spring.StiffnessMediumLow)) { v, _ ->
            scale = lerp(s0, s, v)
            offset = lerp(o0, o, v)
        }
    }

    LaunchedEffect(scale > 1.01f) {
        onZoomNow(scale > 1.01f)
        if (scale > 1.3f) hiRes = true
    }
    // Uscendo dalla pagina torna alle dimensioni normali.
    LaunchedEffect(isCurrent) { if (!isCurrent && scale != 1f) { scale = 1f; offset = Offset.Zero } }

    Box(
        Modifier.fillMaxSize()
            .pointerInput(m.key) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var mode = 0 // 0 da decidere, 1 zoom, 2 trascina per chiudere, 3 lascia al pager
                    var pan = Offset.Zero
                    do {
                        val ev = awaitPointerEvent()
                        val fingers = ev.changes.count { it.pressed }
                        if (mode != 2 && !m.video && (fingers >= 2 || scale > 1.01f)) mode = 1
                        when (mode) {
                            0 -> {
                                pan += ev.calculatePan()
                                if (pan.getDistance() > viewConfiguration.touchSlop) {
                                    mode = if (abs(pan.y) > abs(pan.x) * 1.2f) 2 else 3
                                }
                            }
                            // All'ultimo rilascio non ci sono dita: il centroide non esiste e darebbe NaN.
                            1 -> if (fingers > 0) {
                                val z = ev.calculateZoom()
                                val c = ev.calculateCentroid() - Offset(W / 2, H / 2)
                                val ns = (scale * z).coerceIn(0.85f, 6f)
                                val o = (offset - c) * (ns / scale) + c + ev.calculatePan()
                                scale = ns
                                offset = clamp(o, ns)
                                ev.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                            2 -> {
                                onDragNow(ev.calculatePan().y)
                                ev.changes.forEach { it.consume() }
                            }
                        }
                    } while (ev.changes.any { it.pressed })
                    if (mode == 2) onDragEndNow()
                    if (scale < 1f) animateTo(1f, Offset.Zero)
                }
            }
            .pointerInput(m.key) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { pos ->
                        if (m.video) return@detectTapGestures
                        if (scale > 1.01f) animateTo(1f, Offset.Zero)
                        else {
                            val c = pos - Offset(W / 2, H / 2)
                            val s = 2.6f
                            animateTo(s, clamp(-c * (s - 1f), s))
                        }
                    },
                )
            },
    ) {
        val layer = Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale; scaleY = scale
            translationX = offset.x; translationY = offset.y
        }
        if (m.video && isCurrent) VideoPlayer(m.uri, onTap)
        else {
            AsyncImage(m.uri, m.name, contentScale = ContentScale.Fit, modifier = layer)
            // Ingrandendo arriva la versione ad alta risoluzione, sopra a quella dello schermo.
            if (hiRes && !m.video) {
                val ctx = LocalContext.current
                AsyncImage(
                    ImageRequest.Builder(ctx).data(m.uri).size(4096).build(), null,
                    contentScale = ContentScale.Fit, modifier = layer,
                )
            }
            if (m.video) Box(
                Modifier.align(Alignment.Center).size(76.dp).clip(CircleShape).background(Color(0x88000000)).border(1.5.dp, Color.White.copy(alpha = 0.5f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(42.dp)) }
        }
    }
}

/** Video con il lettore di sistema e comandi propri: play/pausa, barra di avanzamento, tempo. */
@Composable
private fun VideoPlayer(uri: Uri, onTap: () -> Unit) {
    var player by remember { mutableStateOf<VideoView?>(null) }
    var playing by remember { mutableStateOf(true) }
    var pos by remember { mutableIntStateOf(0) }
    var dur by remember { mutableIntStateOf(0) }
    var seeking by remember { mutableStateOf(false) }
    LaunchedEffect(player) {
        while (player != null) {
            player?.let { if (!seeking) pos = it.currentPosition; if (it.duration > 0) dur = it.duration; playing = it.isPlaying }
            delay(200)
        }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                FrameLayout(ctx).apply {
                    val v = VideoView(ctx)
                    addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                    v.setVideoURI(uri)
                    v.setOnPreparedListener { mp: MediaPlayer -> mp.isLooping = true; v.start() }
                    player = v
                }
            },
            onRelease = { (it.getChildAt(0) as? VideoView)?.stopPlayback(); player = null },
            modifier = Modifier.fillMaxSize(),
        )
        val bump = remember { Animatable(1f) }
        val scope = rememberCoroutineScope()
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 96.dp)
                .clip(RoundedCornerShape(24.dp)).background(Color(0x99100E22)).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.graphicsLayer { scaleX = bump.value; scaleY = bump.value }) {
                IconBtn(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play") {
                    player?.let { if (it.isPlaying) it.pause() else it.start(); playing = it.isPlaying }
                    scope.launch { bump.snapTo(0.7f); bump.animateTo(1f, spring(0.35f, Spring.StiffnessMedium)) }
                }
            }
            Text(MediaStoreRepo.duration(pos.toLong()), style = Type.small.copy(color = Color.White))
            Slider(
                value = if (dur > 0) pos.toFloat() / dur else 0f,
                onValueChange = { seeking = true; pos = (it * dur).toInt() },
                onValueChangeFinished = { player?.seekTo(pos); seeking = false },
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                colors = SliderDefaults.colors(thumbColor = Palette.amber, activeTrackColor = Palette.coral, inactiveTrackColor = Color.White.copy(alpha = 0.2f)),
            )
            Text(MediaStoreRepo.duration(dur.toLong()), style = Type.small.copy(color = Color.White))
            Gap(w = 10.dp)
        }
    }
}

@Composable
private fun TopChrome(m: Media, index: Int, total: Int, modifier: Modifier, onBack: () -> Unit) {
    Row(
        modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
            .statusBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassBtn(Icons.Rounded.ArrowBack, "Chiudi", onClick = onBack)
        Gap(w = 12.dp)
        Column(Modifier.weight(1f)) {
            Text(MediaStoreRepo.dayLabel(m.date), style = Type.name.copy(color = Color.White), maxLines = 1)
            Text(SimpleDateFormat("HH:mm", Locale.ITALIAN).format(m.date) + " · " + m.bucket, style = Type.small.copy(color = Color.White.copy(alpha = 0.7f)), maxLines = 1)
        }
        Text("${index + 1} / $total", style = Type.small.copy(color = Color.White.copy(alpha = 0.7f)))
    }
}

@Composable
private fun BottomChrome(fav: Boolean, modifier: Modifier, onShare: () -> Unit, onFav: () -> Unit, onInfo: () -> Unit, onDelete: () -> Unit) {
    val heart = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    Box(modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))).navigationBarsPadding().padding(bottom = 18.dp, top = 30.dp)) {
        Row(
            Modifier.align(Alignment.Center).clip(CircleShape).background(Color(0x99100E22)).border(1.dp, Palette.line, CircleShape).padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconBtn(Icons.Rounded.Share, "Condividi", size = 52.dp, onClick = onShare)
            Box(Modifier.graphicsLayer { scaleX = heart.value; scaleY = heart.value }) {
                IconBtn(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Preferito", tint = if (fav) Palette.coral else Palette.text, size = 52.dp) {
                    onFav()
                    scope.launch { heart.snapTo(0.6f); heart.animateTo(1f, spring(0.3f, Spring.StiffnessMedium)) }
                }
            }
            IconBtn(Icons.Rounded.Info, "Dettagli", size = 52.dp, onClick = onInfo)
            IconBtn(Icons.Rounded.Delete, "Elimina", tint = Palette.danger, size = 52.dp, onClick = onDelete)
        }
    }
}

@Composable
private fun InfoCard(m: Media, onClose: () -> Unit) {
    Column(
        Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(12.dp).navigationBarsPadding()
            .clip(RoundedCornerShape(28.dp)).background(Palette.panel).border(1.dp, Palette.line, RoundedCornerShape(28.dp)).padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Dettagli", style = Type.title, modifier = Modifier.weight(1f))
            IconBtn(Icons.Rounded.Close, "Chiudi", size = 40.dp, onClick = onClose)
        }
        Gap(h = 8.dp)
        InfoRow(Icons.Rounded.CalendarMonth, SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.ITALIAN).format(m.date).replaceFirstChar { it.uppercase() })
        InfoRow(if (m.video) Icons.Rounded.Movie else Icons.Rounded.Image, m.name)
        InfoRow(Icons.Rounded.Folder, m.bucket)
        val res = if (m.width > 0) "${m.width} × ${m.height}" + if (!m.video) " · %.1f MP".format(m.width * m.height / 1_000_000f) else "" else "—"
        InfoRow(Icons.Rounded.AspectRatio, res + " · " + MediaStoreRepo.bytes(m.size))
        if (m.video) InfoRow(Icons.Rounded.Timer, MediaStoreRepo.duration(m.duration))
    }
}

@Composable
private fun InfoRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Palette.raised), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Palette.amber, modifier = Modifier.size(19.dp))
        }
        Gap(w = 14.dp)
        Text(text, style = Type.body.copy(color = Palette.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium))
    }
}
