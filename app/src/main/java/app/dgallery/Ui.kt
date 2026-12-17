package app.dgallery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object Palette {
    val ink = Color(0xFF07051A)
    val panel = Color(0xFF14122A)
    val raised = Color(0xFF1C1938)
    val line = Color(0x1FFFFFFF)
    val text = Color(0xFFF6F3FF)
    val muted = Color(0xFFA09CC2)
    val faint = Color(0xFF5F5C80)
    val coral = Color(0xFFFF6A88)
    val amber = Color(0xFFFFC15E)
    val cyan = Color(0xFF4DE1FF)
    val violet = Color(0xFFA070FF)
    val danger = Color(0xFFFF7A7A)
    val brandColors = listOf(coral, amber, cyan)
    val brand = Brush.linearGradient(brandColors)
}

object Type {
    val hero = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Black, letterSpacing = (-1).sp, color = Palette.text)
    val title = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.4).sp, color = Palette.text)
    val name = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
    val body = TextStyle(fontSize = 14.sp, color = Palette.muted, lineHeight = 20.sp)
    val small = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Palette.muted, letterSpacing = 0.3.sp)
    val label = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Palette.muted, letterSpacing = 1.6.sp)
}

/** Sfondo vivo: tre nebulose che derivano piano, nei colori del marchio. */
@Composable
fun Aurora(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "aurora")
    val phase by t.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(28000, easing = LinearEasing)), label = "phase")
    Canvas(modifier.fillMaxSize()) {
        drawRect(Palette.ink)
        fun blob(color: Color, cx: Float, cy: Float, r: Float) = drawCircle(
            Brush.radialGradient(listOf(color.copy(alpha = 0.26f), color.copy(alpha = 0f)), Offset(cx, cy), r), r, Offset(cx, cy),
        )
        val w = size.width
        val h = size.height
        val r = maxOf(w, h * 0.6f)
        blob(Palette.coral, w * (0.12f + 0.15f * sin(phase)), h * (0.06f + 0.05f * cos(phase * 2)), r * 0.8f)
        blob(Palette.amber, w * (0.95f + 0.08f * cos(phase)), h * (0.22f + 0.08f * sin(phase)), r * 0.55f)
        blob(Palette.cyan, w * (0.4f + 0.2f * cos(phase + 1)), h * (1f + 0.04f * sin(phase * 2)), r * 0.8f)
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.ink.copy(alpha = 0.65f), Palette.ink)))
    }
}

/** Pressione a molla: si rimpicciolisce sotto il dito e torna su con un rimbalzo. */
@Composable
fun Modifier.bouncy(scaleTo: Float = 0.94f, onLongPress: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) scaleTo else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "press")
    val click by rememberUpdatedState(onClick)
    val long by rememberUpdatedState(onLongPress)
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .pointerInput(onLongPress != null) {
            detectTapGestures(
                onPress = {
                    val press = PressInteraction.Press(it)
                    source.emit(press)
                    val released = tryAwaitRelease()
                    source.emit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
                },
                onLongPress = if (onLongPress != null) { _: Offset -> long?.invoke() } else null,
                onTap = { click() },
            )
        }
}

/** Ingresso a cascata: i primi elementi arrivano uno dopo l'altro, dal basso. */
@Composable
fun Modifier.appear(index: Int): Modifier {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (index < 24) delay(index * 28L)
        anim.animateTo(1f, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessLow))
    }
    return graphicsLayer {
        alpha = anim.value.coerceIn(0f, 1f)
        translationY = (1f - anim.value) * 50f
        val s = 0.9f + 0.1f * anim.value
        scaleX = s; scaleY = s
    }
}

/** Il marchio: una D che si disegna da sola e un diaframma che ruota aprendosi al centro. */
@Composable
fun Logo(progress: Float, modifier: Modifier = Modifier, spin: Float = 0f) {
    Canvas(modifier) {
        val s = size.minDimension
        val stroke = s * 0.11f
        val brush = Brush.linearGradient(Palette.brandColors, Offset(s * 0.15f, s * 0.1f), Offset(s * 0.85f, s * 0.9f))
        val left = s * 0.2f
        val top = s * 0.12f
        val bottom = s * 0.88f
        val h = bottom - top
        val flat = left + h * 0.22f
        val body = (progress * 1.6f).coerceIn(0f, 1f)
        val path = Path().apply {
            moveTo(left, bottom)
            lineTo(left, top)
            lineTo(flat, top)
            arcTo(Rect(flat - h / 2, top, flat + h / 2, bottom), -90f, 180f, false)
            close()
        }
        val measure = PathMeasure().apply { setPath(path, false) }
        val partial = Path()
        measure.getSegment(0f, measure.length * body, partial, true)
        drawPath(partial, brush, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Diaframma: cerchio e sei lame che entrano ruotando.
        val p = ((progress - 0.45f) / 0.55f).coerceIn(0f, 1f)
        if (p > 0f) {
            val c = Offset(left + h * 0.36f, top + h / 2)
            val r = h * 0.2f * (0.4f + 0.6f * p)
            val thin = stroke * 0.32f
            drawCircle(brush, r, c, alpha = p, style = Stroke(thin))
            rotate(spin + (1f - p) * 120f, c) {
                for (i in 0 until 6) {
                    val a = (i * 60f) * (PI / 180f).toFloat()
                    val start = Offset(c.x + r * cos(a), c.y + r * sin(a))
                    // Corde da 100°: sei insieme lasciano al centro il foro esagonale del diaframma.
                    val b = a + 1.75f
                    val end = Offset(c.x + r * cos(b), c.y + r * sin(b))
                    drawLine(brush, start, end, thin, StrokeCap.Round, alpha = p)
                }
            }
        }
    }
}

@Composable
fun IconBtn(icon: ImageVector, desc: String, modifier: Modifier = Modifier, tint: Color = Palette.text, size: Dp = 44.dp, onClick: () -> Unit) {
    Box(modifier.size(size).clip(CircleShape).bouncy(0.86f, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, tint = tint, modifier = Modifier.size(size * 0.52f))
    }
}

/** Tasto tondo su vetro scuro, per i comandi sopra le foto. */
@Composable
fun GlassBtn(icon: ImageVector, desc: String, modifier: Modifier = Modifier, tint: Color = Palette.text, size: Dp = 46.dp, onClick: () -> Unit) {
    Box(
        modifier.size(size).clip(CircleShape).background(Color(0x99100E22)).border(1.dp, Palette.line, CircleShape).bouncy(0.86f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = tint, modifier = Modifier.size(size * 0.48f)) }
}

@Composable
fun GradientPill(text: String, icon: ImageVector?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(CircleShape).background(Palette.brand).bouncy(0.92f, onClick = onClick).padding(horizontal = 26.dp, vertical = 15.dp),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, tint = Palette.ink, modifier = Modifier.size(20.dp))
                Gap(w = 8.dp)
            }
            Text(text, style = Type.name.copy(color = Palette.ink, fontWeight = FontWeight.ExtraBold))
        }
    }
}

@Composable
fun Toast(message: String?, modifier: Modifier = Modifier) {
    var last by remember { mutableStateOf("") }
    if (message != null) last = message
    AnimatedVisibility(
        message != null, modifier.statusBarsPadding().padding(top = 12.dp),
        enter = slideInVertically(spring(0.6f, Spring.StiffnessMediumLow)) { -it * 2 } + fadeIn(),
        exit = slideOutVertically { -it * 2 } + fadeOut(),
    ) {
        Box(
            Modifier.clip(CircleShape).background(Palette.raised).border(1.dp, Palette.line, CircleShape).padding(horizontal = 18.dp, vertical = 11.dp),
        ) { Text(last, style = Type.name.copy(fontSize = 14.sp)) }
    }
}

@Composable
fun Gap(h: Dp = 0.dp, w: Dp = 0.dp) = Spacer(Modifier.height(h).width(w))

val CardShape = RoundedCornerShape(26.dp)
