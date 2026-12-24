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
import androidx.compose.ui.window.Dialog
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
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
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
    DueffeTheme {
        Surface(Modifier.fillMaxSize(), color = DF.Bg) {
            Box(Modifier.fillMaxSize()) {
                Aurora(still = h.viewer != null || h.slides != null)
                if (h.intro) {
                    Guide(h::finishIntro)
                    return@Box
                }
                if (!h.granted) Welcome(request, settings)
                else Library(h, request)

                h.viewer?.let { Viewer(h, it) }
                h.slides?.let { slides ->
                    if (h.granted) Box(Modifier.fillMaxSize().background(Color.Black)) {
                        SlidePlayer(slides) { h.slides = null }
                    }
                }
                if (h.infoOpen) Options(h, settings, request)
                h.naming?.let { NameDialog(h, it) }
                if (h.forgetting) Dialog({ h.forgetting = false }) {
                    Column(Modifier.widthIn(max = 420.dp).card().padding(22.dp)) {
                        Text("Cancellare volti e nomi?", color = DF.Text, style = type.headlineSmall)
                        Text("Spariscono i gruppi e i nomi che hai dato, e il riconoscimento si spegne. Le foto non si toccano.",
                            Modifier.padding(top = 8.dp), DF.Muted, style = type.bodyMedium)
                        Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GoldButton("Annulla", Modifier.weight(1f), filled = false) { h.forgetting = false }
                            GoldButton("Cancella", Modifier.weight(1f), danger = true) { h.forgetFaces() }
                        }
                    }
                }
                if (h.confirm.isNotEmpty()) Dialog({ h.confirm = emptyList() }) {
                    Column(Modifier.widthIn(max = 420.dp).card().padding(22.dp)) {
                        Icon(Icons.Rounded.DeleteForever, null, Modifier.size(34.dp), DF.Error)
                        Text("Eliminare definitivamente?", Modifier.padding(top = 14.dp, bottom = 8.dp),
                            DF.Text, style = type.headlineSmall)
                        Text("Elementi selezionati: " + h.confirm.size + ". Questa operazione è irreversibile.",
                            color = DF.Muted, style = type.bodyMedium)
                        Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GoldButton("Annulla", Modifier.weight(1f), filled = false) { h.confirm = emptyList() }
                            GoldButton("Elimina", Modifier.weight(1f), danger = true) {
                                if (Build.VERSION.SDK_INT <= 28) legacy.launch(WRITE_EXTERNAL_STORAGE) else h.delete(h.confirm)
                            }
                        }
                    }
                }
                ToastHost(h, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 104.dp))
                LaunchedEffect(h.toast) {
                    if (h.toast != null) kotlinx.coroutines.delay(2600)
                    h.toast = null
                }
            }
        }
    }
}

fun Hub.remove(items: List<Media>) {
    if (Build.VERSION.SDK_INT >= 30) delete(items) else confirm = items
}
