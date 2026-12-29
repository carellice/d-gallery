package app.dgallery

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

// ---------- Movimento ----------

/** Pressione a molla del design system: sostituisce il ripple. */
fun Modifier.press(scale: Float = .94f, enabled: Boolean = true, role: Role? = Role.Button,
    onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val size by animateFloatAsState(if (pressed) scale else 1f,
        spring(if (pressed) 1f else .42f, if (pressed) 900f else 380f), label = "Pressione")
    graphicsLayer { scaleX = size; scaleY = size }
        .combinedClickable(source, null, enabled = enabled, role = role, onLongClick = onLongClick, onClick = onClick)
}

/** Entrata a cascata. Una volta sola: tornando indietro o scorrendo l'elemento è già al suo posto. */
fun Modifier.reveal(index: Int): Modifier = composed {
    var done by rememberSaveable { mutableStateOf(false) }
    val p = remember { Animatable(if (done) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (done) return@LaunchedEffect
        delay(index.coerceAtMost(10) * 55L)
        p.animateTo(1f, tween(620, easing = Motion.Letter))
        done = true
    }
    graphicsLayer {
        alpha = p.value
        translationY = (1f - p.value) * 42.dp.toPx()
        scaleX = .94f + .06f * p.value
        scaleY = scaleX
    }
}

fun Modifier.shimmer(): Modifier = composed {
    val x = rememberInfiniteTransition(label = "Riflesso")
        .animateFloat(-1f, 2f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "Riflesso")
    drawBehind {
        val w = size.width
        drawRect(Brush.linearGradient(listOf(DF.SurfaceHigh, DF.SurfaceHigher, DF.SurfaceHigh),
            Offset(w * x.value - w, 0f), Offset(w * x.value, size.height)))
    }
}

private class Dust(i: Int) {
    val x = seed(i * 3 + 1)
    val y = seed(i * 7 + 2)
    val turns = 1 + i % 2 // giri interi: il ciclo ricomincia senza salti
    val r = .6f + seed(i * 5 + 4) * 1.8f
    private fun seed(n: Int) = (sin(n * 12.9898f) * 43758.547f).let { it - floor(it) }
}

/** Nebulose dorate e pulviscolo. [still] ferma il disegno quando il visore copre la pagina. */
@Composable
fun Aurora(still: Boolean) {
    val clock = rememberInfiniteTransition(label = "Aurora")
        .animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(32_000, easing = LinearEasing)), label = "Aurora")
    val dust = remember { List(34, ::Dust) }
    val held = remember { floatArrayOf(0f) }
    Canvas(Modifier.fillMaxSize()) {
        val a = if (still) held[0] else clock.value.also { held[0] = it }
        val w = size.width
        val h = size.height
        blob(Offset(w * (.18f + .14f * cos(a)), h * .06f + 50f * sin(a * 2)), w * .95f, Color(0x38FFB800))
        blob(Offset(w * (.95f + .08f * sin(a)), h * (.38f + .05f * cos(a))), w * .75f, Color(0x24FFD84D))
        blob(Offset(w * (.35f + .2f * sin(a + 1.3f)), h * (.92f + .04f * sin(a * 3))), w * 1.05f, Color(0x1F8A5A00))
        val phase = a / (2 * PI).toFloat()
        dust.forEach { d ->
            val y = ((d.y - phase * d.turns) % 1f + 1f) % 1f
            val twinkle = .5f + .5f * sin(a * 6 * d.turns + d.x * 20)
            drawCircle(DF.Secondary, d.r * density, Offset(w * d.x + 14f * sin(a * 2 + d.y * 9), h * y),
                alpha = .08f + .28f * twinkle * (1f - y * .6f))
        }
    }
}

private fun DrawScope.blob(center: Offset, radius: Float, color: Color) =
    drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), center, radius), radius, center)

// ---------- Componenti ----------

val gold = Brush.linearGradient(listOf(DF.Primary, lerp(DF.Primary, DF.PrimaryStrong, .35f)))
val raised = Brush.verticalGradient(listOf(DF.SurfaceHigh, DF.Surface))

fun Modifier.card(radius: Dp = 26.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return clip(shape).background(raised).border(1.dp, DF.Line, shape)
}

/** Tasto tondo da 48dp con cerchio visibile da 42. */
@Composable
fun Tool(icon: ImageVector, label: String, tint: Color = DF.Text, enabled: Boolean = true, run: () -> Unit) {
    Box(Modifier.size(48.dp).press(.88f, enabled, onClick = run), contentAlignment = Alignment.Center) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(DF.SurfaceContainer).border(1.dp, DF.Line, CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(21.dp), tint.copy(alpha = if (enabled) 1f else .4f))
        }
    }
}

/** Azione con icona e nome, per le barre in basso. */
@Composable
fun Action(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = DF.Text,
    enabled: Boolean = true, iconScale: Float = 1f, run: () -> Unit) {
    val color = tint.copy(alpha = if (enabled) 1f else .4f)
    Column(modifier.heightIn(min = 56.dp).press(.9f, enabled, onClick = run),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(24.dp).graphicsLayer { scaleX = iconScale; scaleY = iconScale }, color)
        Spacer(Modifier.height(3.dp))
        FitText(label, type.labelSmall, color)
    }
}

private val dot = Modifier.size(20.dp).clip(CircleShape).background(gold)

/** Cursori con binario sottile da 4dp e pomello tondo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoldSlider(value: Float, change: (Float) -> Unit, modifier: Modifier, range: ClosedFloatingPointRange<Float>, done: () -> Unit) =
    Slider(value, change, modifier, onValueChangeFinished = done, valueRange = range, thumb = { Box(dot) }, track = {
        SliderDefaults.Track(it, Modifier.height(4.dp), drawStopIndicator = null, thumbTrackGapSize = 0.dp)
    })

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoldRange(value: ClosedFloatingPointRange<Float>, change: (ClosedFloatingPointRange<Float>) -> Unit, modifier: Modifier,
    enabled: Boolean, range: ClosedFloatingPointRange<Float>) =
    RangeSlider(value, change, modifier, enabled, range, startThumb = { Box(dot) }, endThumb = { Box(dot) }, track = {
        SliderDefaults.Track(it, Modifier.height(4.dp), drawStopIndicator = null, thumbTrackGapSize = 0.dp)
    })

@Composable
fun FitText(text: String, style: TextStyle, color: Color) {
    Text(text, color = color, style = style, maxLines = 1, softWrap = false,
        autoSize = TextAutoSize.StepBased(8.sp, style.fontSize, .5.sp))
}

@Composable
fun GoldButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, filled: Boolean = true,
    dense: Boolean = false, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(if (dense) 14.dp else 18.dp)
    val color = if (filled) DF.OnPrimary else DF.Text
    Row(modifier.press(.95f, enabled, onClick = onClick).graphicsLayer { alpha = if (enabled) 1f else .4f }
        .heightIn(min = if (dense) 42.dp else 50.dp).clip(shape)
        .then(when {
            danger -> Modifier.background(DF.Error)
            filled -> Modifier.background(gold)
            else -> Modifier.background(DF.Surface).border(1.dp, DF.LineStrong, shape)
        }).padding(horizontal = if (dense) 14.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(20.dp), color)
            Spacer(Modifier.width(8.dp))
        }
        FitText(text, type.labelLarge.copy(fontSize = if (dense) 13.sp else 15.sp), color)
    }
}

@Composable
fun Chip(text: String, selected: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val fill by animateColorAsState(if (selected) DF.Primary else DF.Surface, tween(260), label = "Sfondo")
    val color by animateColorAsState(if (selected) DF.OnPrimary else DF.Text, tween(260), label = "Testo")
    val line by animateColorAsState(if (selected) DF.Primary else DF.Line, tween(260), label = "Bordo")
    Box(modifier.semantics { this[androidx.compose.ui.semantics.SemanticsProperties.Selected] = selected }
        .press(.92f, enabled, onClick = onClick).heightIn(min = 40.dp).clip(CircleShape).background(fill)
        .border(1.dp, line, CircleShape).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        FitText(text, type.labelLarge, color)
    }
}

@Composable
fun Pill(text: String, modifier: Modifier = Modifier, color: Color = DF.Primary) {
    Text(text, modifier.clip(CircleShape).background(color.copy(.14f)).border(1.dp, color.copy(.32f), CircleShape)
        .padding(9.dp, 3.dp), color, style = type.labelSmall, maxLines = 1)
}

/** Titolo con la parola [word] sottolineata a mano, in oro se il titolo contiene altro. */
@Composable
fun Headline(text: String, word: String, style: TextStyle, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start) {
    val start = text.indexOf(word)
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val line = remember(text) { Animatable(0f) }
    LaunchedEffect(text) {
        delay(320)
        line.animateTo(1f, tween(720, easing = Motion.Reveal))
    }
    Text(buildAnnotatedString {
        append(text)
        if (word != text) addStyle(SpanStyle(DF.Primary), start, start + word.length)
    }, modifier.drawWithContent {
        drawContent()
        val l = layout ?: return@drawWithContent
        val from = l.getBoundingBox(start)
        val to = l.getBoundingBox(start + word.length - 1)
        val y = from.bottom - 1.dp.toPx()
        val w = to.right - from.left
        val path = Path().apply {
            moveTo(from.left, y)
            cubicTo(from.left + w * .3f, y - 4.dp.toPx(), from.left + w * .7f, y - 2.dp.toPx(), to.right, y - 3.dp.toPx())
        }
        clipRect(right = from.left + w * line.value + 2.dp.toPx(), bottom = size.height + 6.dp.toPx()) {
            drawPath(path, DF.PrimaryStrong, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }
    }, DF.Text, style = style, textAlign = align, onTextLayout = { layout = it })
}

@Composable
fun Logo(size: Dp) {
    val shape = RoundedCornerShape(size * .27f)
    Image(painterResource(R.drawable.ic_launcher_art), null,
        Modifier.size(size).clip(shape).border(1.dp, DF.Line, shape))
}

/** Avviso Dueffe. [Hub.toast] si azzera da solo, vedi Gallery. */
@Composable
fun ToastHost(h: Hub, modifier: Modifier) {
    var last by remember { mutableStateOf("") }
    h.toast?.let { last = it }
    AnimatedVisibility(h.toast != null, modifier.padding(horizontal = 24.dp),
        enter = slideInVertically(spring(.7f, 400f)) { it } + fadeIn(),
        exit = slideOutVertically { it / 2 } + fadeOut()) {
        val shape = RoundedCornerShape(18.dp)
        Text(last, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.clip(shape).background(DF.SurfaceHigher)
            .border(1.dp, DF.LineStrong, shape).padding(18.dp, 14.dp), DF.Text, style = type.labelLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(close: () -> Unit, overlay: @Composable BoxScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = DF.BgElevated, contentColor = DF.Text, scrimColor = DF.Bg.copy(.7f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = DF.LineStrong) }) {
        Box {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 22.dp),
                content = content)
            overlay()
        }
    }
}

@Composable
fun Picture(item: Media, modifier: Modifier, fit: Boolean = false) {
    val context = LocalContext.current
    val request = remember(item) {
        coil3.request.ImageRequest.Builder(context).data(item.tile)
            .memoryCacheKey("tile-" + item.uri).build()
    }
    AsyncImage(request, item.name, modifier, contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
        error = androidx.compose.ui.graphics.painter.ColorPainter(DF.SurfaceHigher))
}

// ---------- Primo accesso e opzioni ----------

@Composable
fun Welcome(request: () -> Unit, settings: () -> Unit) {
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            val fan = remember { Animatable(0f) }
            LaunchedEffect(Unit) { delay(200); fan.animateTo(1f, spring(.5f, 115f)) }
            Box(Modifier.reveal(0).size(270.dp, 190.dp), contentAlignment = Alignment.Center) {
                listOf(-1, 1, 0).forEach { side ->
                    Box(Modifier.size(116.dp, 140.dp).graphicsLayer {
                        rotationZ = side * 15f * fan.value
                        translationX = side * 64.dp.toPx() * fan.value
                        translationY = (if (side == 0) -8 else 8).dp.toPx() * fan.value
                    }.card(), contentAlignment = Alignment.Center) {
                        if (side == 0) Logo(68.dp)
                        else Icon(if (side < 0) Icons.Rounded.Image else Icons.Rounded.PlayCircle, null,
                            Modifier.offset(x = (side * 26).dp).size(40.dp), DF.Primary)
                    }
                }
            }
            Spacer(Modifier.height(30.dp))
            Headline("Le tue foto, qui", "foto", type.displayMedium, Modifier.reveal(1), TextAlign.Center)
            Text("Scegli quali foto e video mostrare. I file restano sul dispositivo, e se vuoi anche sul tuo NAS.",
                Modifier.reveal(2).padding(vertical = 22.dp), DF.Muted, textAlign = TextAlign.Center, style = type.bodyLarge)
            GoldButton("Scegli foto e video", Modifier.reveal(3).fillMaxWidth(), Icons.Rounded.PhotoLibrary, onClick = request)
            Spacer(Modifier.height(10.dp))
            GoldButton("Apri impostazioni", Modifier.reveal(4).fillMaxWidth(), filled = false, onClick = settings)
        }
    }
}

@Composable
internal fun OptionRow(icon: ImageVector, title: String, detail: String? = null, click: (() -> Unit)? = null) {
    Row((if (click != null) Modifier.press(.97f, onClick = click) else Modifier).fillMaxWidth().heightIn(min = 58.dp)
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), DF.Primary)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, style = type.titleSmall, color = DF.Text)
            if (detail != null) Text(detail, style = type.bodySmall, color = DF.Muted)
        }
        if (click != null) Icon(Icons.Rounded.ChevronRight, null, Modifier.size(20.dp), DF.Muted)
    }
}

@Composable
internal fun Divider() = Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(DF.Line))

@Composable
fun Options(h: Hub, settings: () -> Unit, request: () -> Unit, allowBackup: () -> Unit) {
    Sheet({ h.infoOpen = false }, { ToastHost(h, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Logo(46.dp)
            Column(Modifier.padding(start = 14.dp)) {
                Text("D Gallery", style = type.headlineSmall)
                Text("Versione " + Updater.currentVersion(LocalContext.current), style = type.bodyMedium, color = DF.Muted)
            }
        }
        Spacer(Modifier.height(18.dp))
        UpdateCard(h)
        ServerCard(h, allowBackup)
        Column(Modifier.padding(top = 14.dp).fillMaxWidth().card().padding(18.dp)) {
            Text("Dimensione delle miniature", style = type.titleMedium)
            Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(2 to "Grandi", 3 to "Medie", 5 to "Piccole").forEach { (n, name) ->
                    Chip(name, h.columns == n || n == 5 && h.columns > 3, Modifier.weight(1f)) { h.setCols(n) }
                }
            }
            Text("Tieni premuta una miniatura per selezionare più elementi. Allarga due dita sulla griglia per ingrandirla.",
                style = type.bodySmall, color = DF.Muted)
        }
        Column(Modifier.padding(top = 14.dp).card()) {
            if (h.partial) {
                OptionRow(Icons.Rounded.AddPhotoAlternate, "Scegli altri elementi", "Accesso limitato") { h.infoOpen = false; request() }
                Divider()
            }
            OptionRow(Icons.Rounded.Face, "Persone e animali: " + if (h.recognize) "attivo" else "spento",
                if (h.recognize) "Tocca per spegnere. Gruppi e nomi restano salvati."
                else if (h.server.config != null) "Tocca per far cercare anche a questo telefono. I gruppi stanno sul tuo NAS, uguali su tutti i dispositivi."
                else "Tocca per raggruppare le foto per volto, tutto sul telefono.") { h.toggleRecognize() }
            Divider()
            OptionRow(Icons.Rounded.DeleteOutline, "Cancella volti e nomi") { h.infoOpen = false; h.forgetting = true }
            Divider()
            OptionRow(Icons.Rounded.Fingerprint, "Sezione protetta", if (h.protection.active) "Attiva: si apre solo con il PIN, l’impronta o il volto" else "Attivala per nascondere foto e video dietro a un PIN") {
                h.infoOpen = false
                h.navigate(Route(1, VAULT))
            }
            Divider()
            OptionRow(Icons.Rounded.AutoAwesome, "Rivedi la guida") { h.infoOpen = false; h.intro = true }
            Divider()
            OptionRow(Icons.Rounded.Lock, "Permessi di accesso", click = settings)
        }
    }
}

@Composable
private fun UpdateCard(h: Hub) {
    @Composable fun Progress(title: String, value: Float?) {
        Column(Modifier.fillMaxWidth().card(22.dp).padding(18.dp)) {
            Text(title, Modifier.padding(bottom = 12.dp), style = type.titleSmall)
            val bar = Modifier.fillMaxWidth().height(4.dp)
            if (value == null) LinearProgressIndicator(bar) else LinearProgressIndicator({ value }, bar)
        }
    }
    when (val state = h.update) {
        UpdateState.Checking -> Progress("Controllo aggiornamenti…", null)
        is UpdateState.Downloading -> Progress("Scarico " + state.release.version, state.progress)
        is UpdateState.Available -> Banner("Scarica " + state.release.version, "Nuova versione disponibile") { h.downloadUpdate(state.release) }
        is UpdateState.Ready -> Banner("Installa aggiornamento", "Versione ${state.release.version} pronta") { h.installUpdate(state.file) }
        UpdateState.UpToDate -> Box(Modifier.card(22.dp)) { OptionRow(Icons.Rounded.CheckCircle, "Hai la versione più recente") }
        else -> Box(Modifier.card(22.dp)) { OptionRow(Icons.Rounded.SystemUpdate, "Controlla aggiornamenti") { h.checkUpdate(false) } }
    }
}

/** Fascia oro con riflesso che scorre. */
@Composable
private fun Banner(title: String, detail: String, run: () -> Unit) {
    val x = rememberInfiniteTransition(label = "Fascia")
        .animateFloat(-.5f, 2.5f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "Fascia")
    Row(Modifier.press(.97f, onClick = run).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(gold).drawBehind {
        val c = size.width * x.value
        drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(.45f), Color.Transparent),
            Offset(c - 90.dp.toPx(), 0f), Offset(c, size.height)))
    }.padding(18.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = type.titleMedium, color = DF.OnPrimary)
            Text(detail, style = type.bodySmall, color = DF.OnPrimary)
        }
        Icon(Icons.Rounded.Download, null, tint = DF.OnPrimary)
    }
}
