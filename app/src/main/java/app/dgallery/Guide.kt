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

private data class Lesson(val title: String, val copy: String)

private val lessons = listOf(
    Lesson("Ogni giorno, una storia",
        "In Galleria trovi foto e video in ordine di scatto. Scegli Foto o Video per filtrarli. Allarga due dita sulla griglia per ingrandire le miniature."),
    Lesson("Un tocco per aprire",
        "Scorri di lato per sfogliare. Tocca due volte una foto per ingrandirla e trascinala in basso per chiuderla. Per un video premi Play."),
    Lesson("I ricordi da tenere",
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
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("D Gallery", Modifier.weight(1f), fontFamily = book, fontSize = 24.sp)
                if (pager.currentPage < lessons.lastIndex) TextButton(finish) { Text("Salta") }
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
                        Text(lessons[i].title, fontSize = 30.sp, lineHeight = 35.sp, fontFamily = book,
                            textAlign = TextAlign.Center)
                        Spacer(Modifier.height(14.dp))
                        Text(lessons[i].copy, color = colors.onSurfaceVariant, fontSize = 16.sp,
                            lineHeight = 23.sp, textAlign = TextAlign.Center)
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
                Row(Modifier.weight(1f).semantics { contentDescription = "Passaggio ${pager.currentPage + 1} di 3" },
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    lessons.indices.forEach { index ->
                        val active = pager.currentPage == index
                        val w by animateDpAsState(if (active) 26.dp else 8.dp, label = "Pagina")
                        Box(Modifier.size(w, 8.dp).background(if (active) colors.primary else colors.onSurface.copy(.22f), CircleShape))
                    }
                }
                Button({
                    if (pager.currentPage == lessons.lastIndex) finish() else go(pager.currentPage + 1)
                }, Modifier.heightIn(min = 52.dp)) {
                    Text(if (pager.currentPage == lessons.lastIndex) "Inizia" else "Avanti")
                    Icon(Icons.Rounded.ChevronRight, null)
                }
            }
        }
    }
}

private val skies = listOf(
    listOf(0xFF85C6CE, 0xFFFFE6B9, 0xFF409B96, 0xFF125B5F),
    listOf(0xFFE97867, 0xFFFFCC8B, 0xFFC55D49, 0xFF783749),
    listOf(0xFF746CA7, 0xFFFCD4C1, 0xFF73638C, 0xFF343458),
    listOf(0xFF8BD0B1, 0xFFFFF3B1, 0xFF378574, 0xFF104D45)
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
                }.shadow(5.dp, RoundedCornerShape(18.dp))
                .background(Color.White).padding(4.dp).clip(RoundedCornerShape(14.dp))) {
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
                }.size(62.dp).background(Color.White.copy(.94f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (page == 2) Icons.Rounded.Favorite else Icons.Rounded.PlayArrow, null,
                    Modifier.size(36.dp), tint = if (page == 2) rose else Color(0xFF006B58))
            }
        }
    }
}
