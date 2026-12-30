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

import android.net.Uri
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.compose.foundation.pager.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.abs
import coil3.request.ImageRequest

/** Il fondo riprende i colori della foto: immagine minuscola ingrandita e sfocata, poi sfumata verso il nero. */
@Composable
private fun Backdrop(m: Media, modifier: Modifier) {
    val context = LocalContext.current
    Box(modifier.fillMaxSize().background(DF.Bg)) {
        Crossfade(m, animationSpec = tween(520), label = "Fondo") { item ->
            AsyncImage(remember(item.key) { ImageRequest.Builder(context).data(item.tile).size(10).build() }, null,
                Modifier.fillMaxSize().blur(60.dp).graphicsLayer { alpha = .5f }, contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High) // prima di Android 12 blur non agisce: sfuma l'ingrandimento
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(DF.Bg.copy(.25f), DF.Bg.copy(.9f)))))
    }
}

@Composable
fun Viewer(h: Hub, state: ViewerState) {
    val pager = rememberPagerState(initialPage = state.start) { state.items.size }
    val index = pager.currentPage.coerceIn(state.items.indices)
    val current = state.items[index]
    var chrome by remember { mutableStateOf(true) }
    var details by remember { mutableStateOf(false) }
    var editing by remember(current.key) { mutableStateOf(false) }
    var framed by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<Pair<String, List<Spotted>>?>(null) }
    var wrong by remember(current.key) { mutableStateOf<Spotted?>(null) }
    LaunchedEffect(current.key, h.groups, h.assigned) { found = current.key to h.spotted(current) }
    val faces = found?.takeIf { it.first == current.key }?.second.orEmpty()
    var read by remember { mutableStateOf<Pair<String, List<Word>>?>(null) }
    var reading by remember(current.key) { mutableStateOf(false) }
    var chosen by remember(current.key) { mutableStateOf<IntRange?>(null) }
    LaunchedEffect(current.key) {
        kotlinx.coroutines.delay(400) // chi sfoglia in fretta non fa leggere ogni foto
        read = current.key to h.words(current)
    }
    val words = read?.takeIf { it.first == current.key }?.second.orEmpty()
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
    Backdrop(current, Modifier.graphicsLayer { alpha = progress.value * (1f - y / size.height).coerceIn(.35f, 1f) })
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().onGloballyPositioned { viewport = it.positionInRoot() }) {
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
                    Movie(item, h.server.headers(item.uri), chrome) { chrome = !chrome }
                } else {
                    Photo(item, active, { chrome = !chrome }, { drag = it }, close, if (framed && active && drag == 0f) faces else emptyList(), { wrong = it },
                        if (reading && active && drag == 0f) words else emptyList(), chosen) { chosen = it; chrome = true }
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(chrome && drag == 0f && !closing && showTools, Modifier.align(Alignment.TopCenter),
            enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut() + slideOutVertically { -it / 2 }) {
            Row(Modifier.fillMaxWidth().padding(14.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Tool(Icons.Rounded.Close, "Chiudi", run = close)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    val shape = RoundedCornerShape(18.dp)
                    Column(Modifier.clip(shape).background(DF.SurfaceContainer).border(1.dp, DF.Line, shape).padding(16.dp, 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(MediaStoreRepo.dayLabel(current.date, true), color = DF.Text, style = type.titleMedium)
                        Text("${index + 1} di ${state.items.size}", color = DF.Muted, style = type.labelSmall)
                    }
                }
                if (faces.isNotEmpty()) Tool(Icons.Rounded.Face, if (framed) "Nascondi i volti" else "Volti", if (framed) DF.Primary else DF.Text) { framed = !framed; reading = false }
                if (words.isNotEmpty()) Tool(Icons.Rounded.TextFields, if (reading) "Nascondi il testo" else "Testo", if (reading) DF.Primary else DF.Text) {
                    reading = !reading
                    framed = false
                    chosen = null
                    if (reading) h.toast = "Tocca una parola o trascina sul testo"
                }
                Tool(Icons.Rounded.Info, "Dettagli") { details = true }
            }
        }
        androidx.compose.animation.AnimatedVisibility(chrome && drag == 0f && !closing && showTools, Modifier.align(Alignment.BottomCenter),
            enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
            Column(Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (!compact && !current.video && !reading && state.items.size > 1) {
                    Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val count = if (large) 11 else 7
                        val first = (index - count / 2).coerceIn(0, (state.items.size - count).coerceAtLeast(0))
                        for (i in first until minOf(first + count, state.items.size)) key(state.items[i].key) {
                            val size by animateDpAsState(if (i == index) 46.dp else 29.dp, spring(.65f), label = "Fotogramma")
                            val shape = RoundedCornerShape(10.dp)
                            Picture(state.items[i], Modifier.width(size).height(46.dp).clip(shape)
                                .then(if (i == index) Modifier.border(2.dp, DF.Primary, shape) else Modifier)
                                .press { scope.launch { pager.animateScrollToPage(i) } })
                        }
                    }
                }
                val shape = RoundedCornerShape(28.dp)
                Row(Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp).widthIn(max = 420.dp).fillMaxWidth().height(68.dp)
                    .clip(shape).background(Brush.verticalGradient(listOf(DF.SurfaceHigh, DF.BgElevated))).border(1.dp, DF.Line, shape)
                    .padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (reading) {
                        val all = chosen == null
                        Action(Icons.Rounded.ContentCopy, if (all) "Copia tutto" else "Copia", Modifier.weight(1f)) { h.copy(words.text(chosen)) }
                        Action(Icons.Rounded.Share, if (all) "Condividi tutto" else "Condividi", Modifier.weight(1f)) { h.share(words.text(chosen)) }
                        return@Row
                    }
                    if (current.expires > 0) {
                        TrashActions(h) { listOf(current) }
                        return@Row
                    }
                    if (current.protected) {
                        ProtectedActions(h) { listOf(current) }
                        return@Row
                    }
                    Action(Icons.Rounded.Share, "Condividi", Modifier.weight(1f)) { h.share(listOf(current)) }
                    if (current.remote) Action(Icons.Rounded.Download, "Scarica", Modifier.weight(1f)) { h.download(listOf(current)) }
                    else Action(Icons.Rounded.Edit, "Modifica", Modifier.weight(1f)) { editing = true }
                    val fav = h.isFavorite(current)
                    val scale by animateFloatAsState(if (fav) 1.2f else 1f, spring(.32f, 360f), label = "Cuore")
                    Action(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Preferiti", Modifier.weight(1f),
                        if (fav) DF.Primary else DF.Text, iconScale = scale) { h.toggleFavorite(listOf(current)) }
                    if (h.protection.active) Action(Icons.Rounded.Lock, "Proteggi", Modifier.weight(1f)) { h.protection.ask(listOf(current)) }
                    Action(Icons.Rounded.DeleteOutline, "Elimina", Modifier.weight(1f), DF.Error) { h.remove(listOf(current)) }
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
    wrong?.let { face -> Sheet({ wrong = null }) { Assign(h, current, face, faces) { wrong = null } } }
    if (details) Sheet({ details = false }) {
        Text("Dettagli", style = type.headlineMedium)
        Spacer(Modifier.height(16.dp))
        Column(Modifier.fillMaxWidth().card().padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            @Composable fun Detail(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, Modifier.size(22.dp), DF.Primary)
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(label, style = type.bodySmall, color = DF.Muted)
                        Text(value, style = type.titleSmall)
                    }
                }
            }
            Detail(Icons.Rounded.Badge, "Nome", current.name)
            if (current.place.isNotEmpty()) Detail(Icons.Rounded.Place, "Luogo", current.place)
            Detail(Icons.Rounded.Folder, "Album", current.bucket)
            Detail(Icons.Rounded.Event, "Data",
                java.text.SimpleDateFormat("d MMMM yyyy · HH:mm", java.util.Locale.ITALIAN).format(current.date))
            Detail(Icons.Rounded.AspectRatio, "Dimensioni", "${current.width} × ${current.height}  ·  " + MediaStoreRepo.bytes(current.size))
            Detail(Icons.Rounded.Code, "Formato", current.mime + if (current.video) " · " + MediaStoreRepo.duration(current.duration) else "")
            if (h.server.config != null && current.expires == 0L && !current.protected) Detail(Icons.Rounded.CloudDone, "Dove",
                if (current.remote) "Solo sul NAS" else if (current.server > 0) "Telefono e NAS" else "Solo sul telefono")
        }
        if (h.server.config != null && current.expires == 0L && current.server == 0L && !current.protected)
            GoldButton("Salva sul NAS", Modifier.padding(top = 14.dp).fillMaxWidth(), Icons.Rounded.CloudUpload) { details = false; h.upload(listOf(current)) }
    }
}

/** Di chi è davvero un volto. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Assign(h: Hub, m: Media, face: Spotted, all: List<Spotted>, close: () -> Unit) {
    var name by remember { mutableStateOf("") }
    val query = name.trim()
    val others = remember(h.groups, query) { h.candidates(face).filter { it.subject.name.contains(query, ignoreCase = true) } }
    val mine = h.groups.find { it.subject.id == face.id }
    val give = { to: Subject? -> close(); h.assign(m, face, to, query) }
    Text(if (face.name.isNotEmpty()) "Non è ${face.name}?" else if (face.animal) "Che animale è?" else "Chi è?", style = type.headlineSmall)
    Text("Tocca ${if (face.animal) "quello giusto" else "la persona giusta"} o scrivi un nome nuovo. Cambia solo in questa foto.", Modifier.padding(top = 4.dp, bottom = 14.dp), DF.Muted, style = type.bodyMedium)
    Field(name, "Nome", androidx.compose.ui.text.input.KeyboardType.Text, true, { if (query.isNotEmpty()) give(null) }) { name = it }
    if (query.isNotEmpty() && others.none { it.subject.name.equals(query, ignoreCase = true) })
        GoldButton("È $query", Modifier.padding(top = 12.dp).fillMaxWidth(), dense = true) { give(null) }
    Spacer(Modifier.height(8.dp))
    if (mine != null && mine.subject.name.isEmpty())
        OptionRow(Icons.Rounded.Edit, "Dai un nome a tutto il gruppo", "${count(mine.album.items.size, "elemento", "elementi")} con lo stesso volto") { close(); h.naming = mine.subject }
    if (mine != null) OptionRow(if (face.animal) Icons.Rounded.Pets else Icons.Rounded.Face, if (face.animal) "È un altro animale" else "È un’altra persona", "Resta senza nome, per ora") { close(); h.assign(m, face, null) }
    FlowRow(Modifier.padding(top = 14.dp).fillMaxWidth(), Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(20.dp)) {
        others.forEach { group ->
            key(group.album.id) {
                val here = all.any { it.id == group.subject.id }
                if (here) Face(group, "Senza nome", "È qui: scambia") { give(group.subject) } else Face(group, "Senza nome") { give(group.subject) }
            }
        }
    }
}

/** Chi si è trovato nella foto: i riquadri stanno dentro l'immagine, larga e alta [real], e si ingrandiscono con lei. */
@Composable
private fun Frames(faces: List<Spotted>, real: Size, zoom: Float, pick: (Spotted) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val fit = minOf(maxWidth / real.width.coerceAtLeast(1f), maxHeight / real.height.coerceAtLeast(1f))
    val (w, h) = fit * real.width to fit * real.height
    faces.forEach { f ->
        val color = if (f.name.isEmpty()) DF.Text else DF.Primary
        Box(Modifier.offset((maxWidth - w) / 2 + w * f.box[0], (maxHeight - h) / 2 + h * f.box[1]).size(w * f.box[2], h * f.box[3])
            .semantics { contentDescription = f.name.ifEmpty { "Senza nome" } + ": cambia" }.press { pick(f) }) {
            Box(Modifier.matchParentSize().border(2.dp / zoom, color, RoundedCornerShape(14.dp)))
            // Sotto il volto, o in cima se sotto non resta foto.
            Text(f.name.ifEmpty { if (f.animal) "Che animale è?" else "Chi è?" }, Modifier.align(if (f.box[1] + f.box[3] > .9f) Alignment.TopCenter else Alignment.BottomCenter).layout { m, _ ->
                val label = m.measure(androidx.compose.ui.unit.Constraints())
                layout(0, 0) { label.placeWithLayer(-label.width / 2, (-4.dp / zoom).roundToPx()) { scaleX = 1f / zoom; scaleY = scaleX; transformOrigin = TransformOrigin(.5f, 0f) } }
            }.clip(CircleShape).background(DF.SurfaceContainer).border(1.dp, DF.LineStrong, CircleShape).padding(12.dp, 5.dp),
                if (f.name.isEmpty()) DF.Primary else DF.Text, style = type.labelLarge, maxLines = 1)
        }
    }
}

@Composable
internal fun Photo(m: Media, active: Boolean, toggle: () -> Unit, pull: (Float) -> Unit, close: () -> Unit, faces: List<Spotted> = emptyList(), pick: (Spotted) -> Unit = {},
    words: List<Word> = emptyList(), chosen: IntRange? = null, choose: (IntRange?) -> Unit = {}) {
    var zoom by remember(active) { mutableFloatStateOf(1f) }
    var pan by remember(active) { mutableStateOf(Offset.Zero) }
    var touching by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(zoom, if (touching) snap() else spring(.82f), label = "Zoom")
    val shift by animateOffsetAsState(pan, if (touching) snap() else spring(.82f), label = "Posizione")
    val context = LocalContext.current
    // Se il NAS non risponde si ripiega su ciò che è già nella cache: prima la versione per lo schermo, poi la miniatura.
    var missing by remember(m.key) { mutableIntStateOf(0) }
    // Android dà larghezza e altezza del file: una foto scattata in verticale può averle scambiate, l'immagine caricata no.
    var real by remember(m.key) { mutableStateOf(Size(m.width.toFloat(), m.height.toFloat())) }
    val large = m.remote && zoom > 1f && m.screen != m.uri && missing == 0
    val model = remember(m, zoom > 1f, missing) {
        ImageRequest.Builder(context).data(if (large) Uri.parse("${m.screen}&large=1") else if (missing < 2) m.screen else m.tile)
            .placeholderMemoryCacheKey("tile-" + m.uri).apply { if (zoom > 1f) size(3200, 3200) }.build()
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
                if (event.changes.any { it.isConsumed }) continue // sta scegliendo del testo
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
        val moved = Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale; scaleY = scale; translationX = shift.x; translationY = shift.y
        }
        AsyncImage(model, m.name, moved, contentScale = ContentScale.Fit, onSuccess = { it.painter.intrinsicSize.let { size -> if (size.isSpecified) real = size } }, onError = { if (m.remote && missing < 2) missing = if (large) 1 else 2 })
        androidx.compose.animation.AnimatedVisibility(faces.isNotEmpty(), moved, enter = fadeIn(), exit = fadeOut()) { Frames(faces, real, scale, pick) }
        androidx.compose.animation.AnimatedVisibility(words.isNotEmpty(), moved, enter = fadeIn(), exit = fadeOut()) { if (words.isNotEmpty()) Words(words, real, scale, chosen, choose) }
    }
}

@Composable
private fun Movie(m: Media, headers: Map<String, String>, chrome: Boolean, toggle: () -> Unit) {
    var player by remember { mutableStateOf<VideoView?>(null) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(m.duration.toFloat().coerceAtLeast(1f)) }
    var seeking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // Dal NAS l'inizio del video può farsi aspettare: intanto si vede la sua anteprima.
    var ready by remember { mutableStateOf(!m.remote) }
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
                ready = true
                view.seekTo(1)
            }
            view.setVideoURI(m.uri, headers)
            player = view
        }
    }, modifier = Modifier.fillMaxSize(), onRelease = { player?.stopPlayback(); player = null })
    if (!ready) AsyncImage(m.screen, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    Box(Modifier.fillMaxSize().clickable { toggle() }, contentAlignment = Alignment.Center) {
        if (failed) Text(if (m.remote && !ready) "Il NAS non manda questo video.\nControlla la connessione, o scaricalo." else "Impossibile riprodurre questo video",
            color = DF.Text, style = type.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        else if (chrome || !playing) {
            Box(Modifier.size(72.dp).press(.9f) { player?.let { if (it.isPlaying) it.pause() else it.start() } }
                .clip(CircleShape).background(gold), contentAlignment = Alignment.Center) {
                if (!ready) CircularProgressIndicator(Modifier.size(34.dp).semantics { contentDescription = "Caricamento" }, DF.OnPrimary, 3.dp)
                else Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pausa" else "Riproduci",
                    Modifier.size(38.dp), DF.OnPrimary)
            }
            if (chrome) Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp, start = 20.dp, end = 20.dp).widthIn(max = 620.dp)
                .background(DF.SurfaceContainer, CircleShape).border(1.dp, DF.Line, CircleShape).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(MediaStoreRepo.duration(position.toLong()), color = DF.Text, style = type.labelMedium)
                GoldSlider(position.coerceIn(0f, duration), { seeking = true; position = it }, Modifier.weight(1f).padding(horizontal = 12.dp),
                    0f..duration) { player?.seekTo(position.toInt()); seeking = false }
                Text(MediaStoreRepo.duration(duration.toLong()), color = DF.Text, style = type.labelMedium)
            }
        }
    }
}
