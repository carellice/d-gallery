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

import android.Manifest.permission.*
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.lifecycle.lifecycleScope
import coil3.*
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder

class App : Application(), SingletonImageLoader.Factory {
    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
        .components { add(VideoFrameDecoder.Factory()) }.crossfade(160).build()
}

class MainActivity : ComponentActivity() {
    private lateinit var hub: Hub
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hub = Hub(applicationContext, lifecycleScope)
        hub.start()
        setContent { Gallery(hub, ::access) }
    }

    private fun access() {
        fun allowed(name: String) = checkSelfPermission(name) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val selected = Build.VERSION.SDK_INT >= 34 && allowed(READ_MEDIA_VISUAL_USER_SELECTED)
        val images = if (Build.VERSION.SDK_INT >= 33) allowed(READ_MEDIA_IMAGES) else allowed(READ_EXTERNAL_STORAGE)
        val videos = if (Build.VERSION.SDK_INT >= 33) allowed(READ_MEDIA_VIDEO) else images
        hub.photos = images || selected
        hub.clips = videos || selected
        hub.partial = !(images && videos)
        hub.reload()
    }

    override fun onResume() { super.onResume(); access() }
    override fun onDestroy() { hub.stop(); super.onDestroy() }
}

@Composable
private fun Gallery(h: Hub, refresh: () -> Unit) {
    val activity = androidx.activity.compose.LocalActivity.current as MainActivity
    val dark = isSystemInDarkTheme()
    val lightBars = !dark && h.viewer == null
    DisposableEffect(lightBars) {
        val style = if (lightBars) SystemBarStyle.light(0, 0) else SystemBarStyle.dark(0)
        activity.enableEdgeToEdge(style, style)
        onDispose {}
    }
    val permission = rememberLauncherForActivityResult(RequestMultiplePermissions()) { refresh() }
    val legacy = rememberLauncherForActivityResult(RequestPermission()) {
        if (it) h.delete(h.confirm) else { h.confirm = emptyList(); h.toast = "Scrittura non consentita" }
    }
    val trash = rememberLauncherForActivityResult(StartIntentSenderForResult()) {
        h.afterDelete(it.resultCode == android.app.Activity.RESULT_OK)
    }
    LaunchedEffect(h.pendingRequest) {
        h.pendingRequest?.let {
            try { trash.launch(IntentSenderRequest.Builder(it).build()) }
            catch (_: Exception) { h.afterDelete(false); h.toast = "Cestino non disponibile" }
        }
    }
    val settings = {
        activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + activity.packageName)))
    }
    val request = {
        permission.launch(when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO)
            else -> arrayOf(READ_EXTERNAL_STORAGE)
        })
    }
    BackHandler(h.viewer != null || h.route != Route() || h.selection.isNotEmpty() || h.searching) { h.back() }
    MaterialTheme(colorScheme = if (dark) night else day) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                if (!h.granted) Welcome(request, settings)
                else Library(h, request)

                AnimatedContent(h.viewer, contentKey = { it != null }, label = "Visore",
                    transitionSpec = {
                        (fadeIn(tween(190)) + scaleIn(tween(310), initialScale = .45f, transformOrigin = targetState?.origin ?: TransformOrigin.Center)) togetherWith
                            (fadeOut(tween(170)) + scaleOut(tween(220), targetScale = .55f, transformOrigin = initialState?.origin ?: TransformOrigin.Center))
                    }) { state ->
                    if (state != null) Viewer(h, state) else Spacer(Modifier.fillMaxSize())
                }
                if (h.infoOpen) Options(h, settings, request)
                if (h.confirm.isNotEmpty()) AlertDialog(
                    onDismissRequest = { h.confirm = emptyList() },
                    title = { Text("Eliminare definitivamente?") },
                    text = { Text("Elementi selezionati: " + h.confirm.size + ". Questa operazione è irreversibile.") },
                    confirmButton = { TextButton(onClick = {
                        if (Build.VERSION.SDK_INT <= 28) legacy.launch(WRITE_EXTERNAL_STORAGE) else h.delete(h.confirm)
                    }) { Text("Elimina") } },
                    dismissButton = { TextButton(onClick = { h.confirm = emptyList() }) { Text("Annulla") } }
                )
                LaunchedEffect(h.toast) {
                    h.toast?.let { android.widget.Toast.makeText(activity, it, android.widget.Toast.LENGTH_SHORT).show() }
                    h.toast = null
                }
            }
        }
    }
}

fun Hub.remove(items: List<Media>) {
    if (Build.VERSION.SDK_INT >= 30) delete(items) else confirm = items
}
