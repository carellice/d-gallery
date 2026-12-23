package app.dgallery

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch

private data class Lesson(val title: String, val gold: String, val copy: String)

private val lessons = listOf(
    Lesson("Ogni giorno, una storia", "storia",
        "In Galleria trovi foto e video in ordine di scatto. Scegli Foto o Video per filtrarli. Allarga due dita sulla griglia per ingrandire le miniature."),
    Lesson("Un tocco per aprire", "tocco",
        "Scorri di lato per sfogliare. Tocca due volte una foto per ingrandirla e trascinala in basso per chiuderla. Per un video premi Play."),
    Lesson("I ricordi da tenere", "ricordi",
        "In Album trovi cartelle e ricordi. Tocca il cuore per aggiungere una foto ai Preferiti. Tieni premuta una miniatura per selezionare e condividere più elementi.")
)

@Composable
internal fun Guide(finish: () -> Unit) {
    val pager = rememberPagerState { lessons.size }
    val scope = rememberCoroutineScope()
    fun go(page: Int) {
        scope.launch { pager.animateScrollToPage(page, animationSpec = tween(420)) }
    }
    BackHandler { if (pager.currentPage == 0) finish() else go(pager.currentPage - 1) }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        val wide = maxWidth > maxHeight && maxWidth >= 600.dp
        Column(Modifier.widthIn(max = 940.dp).fillMaxSize().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                Logo(36.dp)
                Text("D Gallery", Modifier.weight(1f).padding(start = 12.dp), DF.Text, style = type.titleLarge)
                if (pager.currentPage < lessons.lastIndex) GoldButton("Salta", filled = false, dense = true, onClick = finish)
            }
            HorizontalPager(pager, Modifier.weight(1f), pageSpacing = 24.dp) { i ->
                val t = remember { Animatable(0f) }
                val current = pager.settledPage == i
                LaunchedEffect(current) {
                    t.snapTo(0f)
                    if (current) t.animateTo(1f, tween(1700, easing = LinearEasing))
                }
                val words = @Composable {
                    Column(Modifier.widthIn(max = 430.dp).padding(horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Headline(lessons[i].title, lessons[i].gold, type.displayMedium, align = TextAlign.Center)
                        Spacer(Modifier.height(18.dp))
                        Text(lessons[i].copy, color = DF.Muted, style = type.bodyLarge, textAlign = TextAlign.Center)
                    }
                }
                if (wide) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Illustration(i, t) }
                        Box(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) { words() }
                    }
                } else {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Illustration(i, t)
                        Spacer(Modifier.height(26.dp))
                        words()
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (pager.currentPage > 0) Tool(Icons.AutoMirrored.Rounded.ArrowBack, "Indietro") { go(pager.currentPage - 1) }
                Row(Modifier.weight(1f).padding(start = if (pager.currentPage > 0) 12.dp else 0.dp).semantics { contentDescription = "Passaggio ${pager.currentPage + 1} di 3" },
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    lessons.indices.forEach { index ->
                        val active = pager.currentPage == index
                        val w by animateDpAsState(if (active) 26.dp else 8.dp, label = "Pagina")
                        Box(Modifier.size(w, 8.dp).background(if (active) DF.Primary else DF.SurfaceHigher, CircleShape))
                    }
                }
                val last = pager.currentPage == lessons.lastIndex
                GoldButton(if (last) "Inizia" else "Avanti", Modifier.widthIn(min = 132.dp),
                    if (last) Icons.Rounded.Check else null) {
                    if (last) finish() else go(pager.currentPage + 1)
                }
            }
        }
    }
}

private val skies = listOf(
    listOf(0xFF6B4E1C, 0xFFFFD98A, 0xFF7A4A12, 0xFF2A1A08),
    listOf(0xFF8A3E1E, 0xFFFFB45C, 0xFF6E2C14, 0xFF26100A),
    listOf(0xFF2B2417, 0xFFB98A3A, 0xFF3B2E17, 0xFF120E07),
    listOf(0xFFB8862B, 0xFFFFF0AD, 0xFF8C6420, 0xFF3A290C)
).map { palette -> palette.map { Color(it) } }

@Composable
private fun Illustration(page: Int, clock: Animatable<Float, AnimationVector1D>) {
    fun phase(start: Float, span: Float) =
        FastOutSlowInEasing.transform(((clock.value - start) / span).coerceIn(0f, 1f))
    Box(Modifier.widthIn(max = 390.dp).fillMaxWidth().aspectRatio(1.28f),
        contentAlignment = Alignment.Center) {
        val count = if (page == 0) 4 else 3
        repeat(count) { i ->
            val sky = skies[(i + page) % skies.size]
            Box(Modifier.fillMaxWidth(if (page == 0) .36f else .64f)
                .aspectRatio(if (page == 0) 1.1f else 1.25f)
                .graphicsLayer {
                    val enter = phase(i * .08f, .52f)
                    val spread = phase(.19f, .64f)
                    alpha = enter
                    if (page == 0) {
                        translationX = (if (i % 2 == 0) -1 else 1) * size.width * .52f * spread
                        translationY = (if (i < 2) -1 else 1) * size.height * .52f * spread
                        rotationZ = (i - 1.5f) * 12 * (1 - spread)
                    } else {
                        val fan = if (page == 1) 1 - spread else spread
                        translationX = (i - 1) * size.width * .21f * fan
                        rotationZ = (i - 1) * 14 * fan
                    }
                    scaleX = .74f + enter * .26f + if (page == 1 && i == 2) spread * .32f else 0f
                    scaleY = scaleX
                }.card(20.dp).padding(5.dp).clip(RoundedCornerShape(15.dp))) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    drawRect(Brush.verticalGradient(sky.take(2), endY = h * .72f))
                    drawCircle(Color(0xFFFFF1C0), h * .14f,
                        Offset(w * (.25f + i * .15f), h * (.52f - .24f * phase(.18f, .8f))))
                    repeat(2) { layer ->
                        val y = h * (.55f + layer * .2f)
                        val wave = if ((layer + i) % 2 == 0) .25f else -.28f
                        val hill = Path().apply {
                            moveTo(0f, y)
                            cubicTo(w * .35f, y + h * wave, w * .6f, y - h * wave, w, y)
                            lineTo(w, h); lineTo(0f, h); close()
                        }
                        drawPath(hill, sky[2 + layer])
                    }
                }
            }
        }
        if (page != 0) {
            Box(Modifier.align(if (page == 2) Alignment.BottomCenter else Alignment.Center)
                .graphicsLayer {
                    val f = phase(.53f, .44f)
                    scaleX = f + .19f * kotlin.math.sin(f * 3.14159f)
                    scaleY = scaleX
                    alpha = f
                }.size(66.dp).background(gold, CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (page == 2) Icons.Rounded.Favorite else Icons.Rounded.PlayArrow, null,
                    Modifier.size(36.dp), tint = DF.OnPrimary)
            }
        }
    }
}
