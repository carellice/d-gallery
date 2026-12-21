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

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign

val day = lightColorScheme(
    surface = Color(0xFFF9FAF7), onSurface = Color(0xFF172824),
    primary = Color(0xFF006B58), onPrimary = Color.White,
    primaryContainer = Color(0xFFBDF2D9), onPrimaryContainer = Color(0xFF003B2F),
    surfaceVariant = Color(0xFFE9EFEA), onSurfaceVariant = Color(0xFF53665F)
)
val night = darkColorScheme(
    surface = Color(0xFF111916), onSurface = Color(0xFFF2F6F1),
    primary = Color(0xFF8EE6C4), onPrimary = Color(0xFF003B2F),
    primaryContainer = Color(0xFF164D40), onPrimaryContainer = Color(0xFFBDF2D9),
    surfaceVariant = Color(0xFF202D28), onSurfaceVariant = Color(0xFFA8BEB3)
)
val colors @Composable get() = MaterialTheme.colorScheme
val book = FontFamily.Serif
val rose = Color(0xFFFF566C)

@Composable
fun Tool(icon: ImageVector, label: String, tint: Color = LocalContentColor.current, run: () -> Unit) {
    IconButton(onClick = run) { Icon(icon, label, tint = tint) }
}

@Composable
fun Picture(item: Media, modifier: Modifier, fit: Boolean = false) {
    val context = LocalContext.current
    val request = remember(item) {
        coil3.request.ImageRequest.Builder(context).data(item.uri)
            .memoryCacheKey("tile-" + item.uri).build()
    }
    AsyncImage(request, item.name, modifier, contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
        error = androidx.compose.ui.graphics.painter.ColorPainter(Color(0xFF657771)))
}

@Composable
fun Welcome(request: () -> Unit, settings: () -> Unit) {
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            val reveal = remember { Animatable(0f) }
            LaunchedEffect(Unit) { reveal.animateTo(1f, spring(.72f, 115f)) }
            Box(Modifier.size(200.dp, 166.dp), contentAlignment = Alignment.Center) {
                listOf(Color(0xFFFCB68C), Color(0xFF96C5EC), Color(0xFF096953)).forEachIndexed { i, c ->
                    Box(Modifier.size(104.dp, 124.dp).graphicsLayer {
                        rotationZ = (i - 1) * 17f * reveal.value
                        translationX = (i - 1) * 32.dp.toPx() * reveal.value
                    }.background(colors.surface, RoundedCornerShape(20.dp)).padding(4.dp)
                        .background(c, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Landscape, null, Modifier.size(58.dp), Color.White)
                    }
                }
            }
            Text("D Gallery", fontFamily = book, fontSize = 38.sp)
            Text("Scegli quali foto e video mostrare. I file restano sul dispositivo.",
                Modifier.padding(vertical = 22.dp), textAlign = TextAlign.Center, color = colors.onSurfaceVariant)
            Button(request, Modifier.fillMaxWidth().height(54.dp)) { Text("Scegli foto e video") }
            TextButton(settings) { Text("Apri impostazioni") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Options(h: Hub, settings: () -> Unit, request: () -> Unit) {
    ModalBottomSheet(onDismissRequest = { h.infoOpen = false }, containerColor = colors.surface) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 26.dp)) {
            Text("D Gallery  " + Updater.currentVersion(LocalContext.current), fontFamily = book, fontSize = 26.sp)
            Text("Dimensione delle miniature", Modifier.padding(top = 20.dp, bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(2 to "Grandi", 3 to "Medie", 5 to "Piccole").forEach { (n, name) ->
                    FilterChip(h.columns == n || n == 5 && h.columns > 3, { h.setCols(n) }, { Text(name) })
                }
            }
            Text("Tieni premuta una miniatura per selezionare più elementi. Allarga due dita sulla griglia per ingrandirla.",
                Modifier.padding(vertical = 12.dp), color = colors.onSurfaceVariant)
            if (h.partial) TextButton({ h.infoOpen = false; request() }) { Text("Scegli altri elementi") }
            TextButton({ h.infoOpen = false; h.intro = true }) { Text("Rivedi la guida") }
            TextButton(settings) { Text("Permessi di accesso") }
            when (val state = h.update) {
                UpdateState.Checking -> LinearProgressIndicator()
                UpdateState.UpToDate -> Text("Hai la versione più recente")
                is UpdateState.Available -> Button({ h.downloadUpdate(state.release) }) { Text("Scarica " + state.release.version) }
                is UpdateState.Ready -> Button({ h.installUpdate(state.file) }) { Text("Installa aggiornamento") }
                is UpdateState.Downloading -> LinearProgressIndicator(progress = { state.progress })
                else -> TextButton({ h.checkUpdate(false) }) { Text("Controlla aggiornamenti") }
            }
        }
    }
}
