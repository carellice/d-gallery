package app.dgallery

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import kotlinx.coroutines.delay

class App : Application(), SingletonImageLoader.Factory {
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .crossfade(220)
            .build()
}

class MainActivity : ComponentActivity() {
    private lateinit var hub: Hub

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        hub = Hub(applicationContext, lifecycleScope)
        refreshPermission()
        hub.start()
        hub.checkUpdate(silent = true)
        setContent { Root(hub, ::refreshPermission) }
    }

    /** Tornando dalle impostazioni il permesso può essere cambiato. */
    override fun onResume() {
        super.onResume()
        val before = hub.granted to hub.partial
        refreshPermission()
        if (before != (hub.granted to hub.partial)) hub.reload()
    }

    override fun onDestroy() {
        hub.stop()
        super.onDestroy()
    }

    private fun refreshPermission() {
        fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
        val full = if (Build.VERSION.SDK_INT >= 33) has(Manifest.permission.READ_MEDIA_IMAGES) || has(Manifest.permission.READ_MEDIA_VIDEO)
        else has(Manifest.permission.READ_EXTERNAL_STORAGE)
        val partial = Build.VERSION.SDK_INT >= 34 && !full && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        hub.granted = full || partial
        hub.partial = partial
    }
}

val mediaPermissions: Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

@Composable
private fun Root(hub: Hub, refresh: () -> Unit) {
    val context = LocalContext.current
    var intro by remember { mutableStateOf(true) }
    var asked by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { delay(1500); intro = false }
    LaunchedEffect(hub.toast) { if (hub.toast != null) { delay(2200); hub.toast = null } }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh()
        hub.reload()
    }
    val system = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        hub.afterDelete(it.resultCode == android.app.Activity.RESULT_OK)
    }
    LaunchedEffect(hub.pendingRequest) {
        hub.pendingRequest?.let { system.launch(IntentSenderRequest.Builder(it).build()) }
    }
    BackHandler(hub.viewer != null || hub.infoOpen || hub.selection.isNotEmpty() || hub.album != null || hub.tab != 0) { hub.back() }

    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.ink)) {
        val wide = maxWidth >= 720.dp
        Aurora()
        if (!hub.granted) PermissionScreen {
            // Dopo due rifiuti Android non chiede più: si va alle impostazioni dell'app.
            if (asked >= 2) context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ) else { asked++; permission.launch(mediaPermissions) }
        } else {
            Box(Modifier.fillMaxSize().padding(start = if (wide) 108.dp else 0.dp)) {
                AnimatedContent(
                    hub.tab,
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (slideInHorizontally(spring(0.86f, Spring.StiffnessLow)) { it * dir / 4 } + fadeIn(tween(260))) togetherWith
                            (slideOutHorizontally(tween(260)) { -it * dir / 6 } + fadeOut(tween(180)))
                    },
                    label = "tab",
                ) { tab ->
                    when (tab) {
                        0 -> if (hub.loaded && hub.all.isEmpty()) Empty() else PhotosScreen(hub, wide)
                        1 -> AlbumsScreen(hub, wide)
                        else -> FavoritesScreen(hub, wide)
                    }
                }
            }
            // Velo in alto: il contenuto che scorre sotto la barra di stato resta leggibile.
            Box(
                Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(
                    Brush.verticalGradient(listOf(Palette.ink, Palette.ink.copy(alpha = 0f))),
                ),
            )
            val selecting = hub.selection.isNotEmpty()
            if (wide) {
                AnimatedVisibility(!selecting, Modifier.align(Alignment.CenterStart).padding(start = 16.dp), enter = slideInHorizontally { -it * 2 } + fadeIn(), exit = slideOutHorizontally { -it * 2 } + fadeOut()) {
                    NavBar(hub, vertical = true)
                }
            } else {
                AnimatedVisibility(!selecting, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp), enter = slideInVertically { it * 2 } + fadeIn(), exit = slideOutVertically { it * 2 } + fadeOut()) {
                    NavBar(hub, vertical = false)
                }
            }
            AnimatedVisibility(selecting, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp), enter = slideInVertically(spring(0.7f)) { it * 2 } + fadeIn(), exit = slideOutVertically { it * 2 } + fadeOut()) {
                SelectionBar(hub)
            }
            AnimatedVisibility(hub.infoOpen, enter = fadeIn(tween(1)), exit = fadeOut(tween(220))) { InfoSheet(hub) }
            hub.viewer?.let { Viewer(hub, it) }
        }
        Toast(hub.toast, Modifier.align(Alignment.TopCenter))
        AnimatedVisibility(intro, enter = fadeIn(), exit = fadeOut(tween(500)) + scaleOut(targetScale = 1.15f)) { Intro() }
    }
}

@Composable
private fun Empty() {
    Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Logo(1f, Modifier.size(110.dp))
        Gap(h = 20.dp)
        Text("Ancora niente qui", style = Type.title)
        Gap(h = 6.dp)
        Text("Scatta una foto: apparirà subito.", style = Type.body)
    }
}

/** Apertura: la D si disegna, il diaframma ruota e si apre, poi arriva il nome. */
@Composable
private fun Intro() {
    val draw = remember { Animatable(0f) }
    val word = remember { Animatable(0f) }
    val spin by rememberInfiniteTransition(label = "intro").animateFloat(0f, 360f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "s")
    LaunchedEffect(Unit) {
        draw.animateTo(1f, tween(1000))
        word.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow))
    }
    Box(Modifier.fillMaxSize().background(Palette.ink), contentAlignment = Alignment.Center) {
        Aurora()
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Logo(draw.value, Modifier.size(130.dp), spin = spin)
            Gap(h = 18.dp)
            Text(
                "D Gallery",
                style = Type.hero.copy(fontSize = 40.sp, brush = Palette.brand),
                modifier = Modifier.graphicsLayer { alpha = word.value.coerceIn(0f, 1f); translationY = (1 - word.value) * 40f },
            )
        }
    }
}
