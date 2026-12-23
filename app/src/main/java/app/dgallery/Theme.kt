package app.dgallery

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Token del design system Dueffe (DS.md di dueffe-home): solo scuro, superfici calde, testo avorio, accento oro. */
object DF {
    val Bg = Color(0xFF050505)
    val BgElevated = Color(0xFF0B0A08)
    val Surface = Color(0xFF11100D)
    val SurfaceHigh = Color(0xFF1A1711)
    val SurfaceHigher = Color(0xFF242016)
    val SurfaceContainer = Color(0xF012100C)
    val Text = Color(0xFFFFFAF0)
    val Muted = Color(0xFFB8AA8D)
    val Line = Color(0x29FFDC80)
    val LineStrong = Color(0x57FFD84D)
    val Primary = Color(0xFFFFD84D)
    val PrimaryStrong = Color(0xFFFFB800)
    val Secondary = Color(0xFFFFF0AD)
    val OnPrimary = Color(0xFF161006)
    val Success = Color(0xFFA8F0B0)
    val Error = Color(0xFFFF9B85)
}

object Motion {
    val Reveal = CubicBezierEasing(.22f, .78f, .16f, 1f)
    val Letter = CubicBezierEasing(.16f, .86f, .24f, 1f)
    val Standard = CubicBezierEasing(.4f, 0f, .2f, 1f)
}

@OptIn(ExperimentalTextApi::class)
private fun family(file: Int, vararg weights: Int) = FontFamily(weights.map {
    Font(file, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})

private val display = family(R.font.bricolage, 600, 700, 800)
private val body = family(R.font.inter, 400, 500, 600)

private fun style(family: FontFamily, weight: Int, size: Int, line: Int, spacing: Double = 0.0) = TextStyle(
    fontFamily = family, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.em)

private val typography = Typography(
    displayLarge = style(display, 800, 48, 48, -.035),
    displayMedium = style(display, 800, 38, 40, -.03),
    displaySmall = style(display, 700, 30, 34, -.02),
    headlineMedium = style(display, 700, 26, 30, -.02),
    headlineSmall = style(display, 700, 22, 26, -.01),
    titleLarge = style(display, 600, 20, 24),
    titleMedium = style(display, 600, 16, 20),
    titleSmall = style(body, 600, 14, 18),
    bodyLarge = style(body, 400, 16, 24),
    bodyMedium = style(body, 400, 14, 20),
    bodySmall = style(body, 400, 12, 16),
    labelLarge = style(body, 600, 14, 18),
    labelMedium = style(body, 600, 12, 16),
    labelSmall = style(body, 500, 11, 14, .04),
)

private val scheme = darkColorScheme(
    primary = DF.Primary, onPrimary = DF.OnPrimary,
    primaryContainer = DF.SurfaceHigher, onPrimaryContainer = DF.Secondary,
    secondary = DF.Secondary, onSecondary = DF.OnPrimary,
    secondaryContainer = DF.SurfaceHigher, onSecondaryContainer = DF.Secondary,
    background = DF.Bg, onBackground = DF.Text,
    surface = DF.Surface, onSurface = DF.Text,
    surfaceVariant = DF.SurfaceHigh, onSurfaceVariant = DF.Muted,
    surfaceContainer = DF.Surface, surfaceContainerHigh = DF.SurfaceHigh, surfaceContainerHighest = DF.SurfaceHigher,
    outline = DF.LineStrong, outlineVariant = DF.Line, error = DF.Error,
)

val type @Composable get() = MaterialTheme.typography

@Composable
fun DueffeTheme(content: @Composable () -> Unit) = MaterialTheme(scheme, typography = typography, content = content)
