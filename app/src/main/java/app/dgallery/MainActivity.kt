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
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.intercept.Interceptor
import coil3.request.CachePolicy
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import okhttp3.OkHttpClient

class App : Application(), SingletonImageLoader.Factory {
    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
        .components {
            add(VideoFrameDecoder.Factory())
            // Quello che sta nella sezione protetta non si scrive mai in chiaro sul telefono.
            add(Interceptor { chain ->
                if ("/api/vault/" !in chain.request.data.toString()) chain.proceed()
                else chain.withRequest(chain.request.newBuilder().diskCachePolicy(CachePolicy.DISABLED).build()).proceed()
            })
            // Il cookie della sessione va solo al server collegato, mai a chi un reindirizzamento indicasse.
            val server = Server.get(this@App)
            add(OkHttpNetworkFetcherFactory(callFactory = {
                OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
                    val cookie = server.cookie(chain.request().url.toString())
                    chain.proceed(if (cookie == null) chain.request() else chain.request().newBuilder().header("Cookie", cookie).build())
                }.build()
            }))
        }.crossfade(160).build()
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
        val access = Access.of(this)
        hub.photos = access.photos
        hub.clips = access.clips
        hub.partial = access.partial
        hub.reload()
    }

    override fun onResume() { super.onResume(); access(); hub.visible = true; hub.refresh() }
    override fun onPause() { super.onPause(); hub.visible = false }
    override fun onStop() { hub.protection.lock(); super.onStop() }
    override fun onDestroy() { hub.stop(); super.onDestroy() }
}

@Composable
private fun Gallery(h: Hub, refresh: () -> Unit) {
    val activity = androidx.activity.compose.LocalActivity.current as MainActivity
    val permission = rememberLauncherForActivityResult(RequestMultiplePermissions()) { refresh() }
    val legacy = rememberLauncherForActivityResult(RequestPermission()) {
        val run = h.writing
        h.writing = null
        if (it) run?.invoke() else h.toast = "Scrittura non consentita"
    }
    LaunchedEffect(h.writing) { if (h.writing != null) legacy.launch(WRITE_EXTERNAL_STORAGE) }
    val backup = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        if (Access.originals(activity)) h.backUp() else h.toast = "Senza il permesso il backup resta fermo"
    }
    val allowBackup = {
        backup.launch(buildList {
            if (Build.VERSION.SDK_INT >= 29) add(ACCESS_MEDIA_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(POST_NOTIFICATIONS)
        }.toTypedArray())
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
            Build.VERSION.SDK_INT >= 34 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED, ACCESS_MEDIA_LOCATION)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, ACCESS_MEDIA_LOCATION)
            Build.VERSION.SDK_INT >= 29 -> arrayOf(READ_EXTERNAL_STORAGE, ACCESS_MEDIA_LOCATION)
            else -> arrayOf(READ_EXTERNAL_STORAGE)
        })
    }
    // Chi ha già dato le foto a una versione precedente: per il luogo Android non chiede altro, è dello stesso gruppo.
    LaunchedEffect(h.granted) { if (h.granted && !h.partial && !Access.originals(activity)) permission.launch(arrayOf(ACCESS_MEDIA_LOCATION)) }
    BackHandler(h.viewer != null || h.route != Route() || h.selection.isNotEmpty() || h.searching) { h.back() }
    DueffeTheme {
        Discreet(h.route.folder == VAULT || h.protection.asking != null)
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
                if (h.infoOpen) Options(h, settings, request, allowBackup)
                if (h.serverOpen) ServerSheet(h, allowBackup)
                h.naming?.let { NameDialog(h, it) }
                ProtectedDialogs(h)
                if (h.forgetting) Dialog({ h.forgetting = false }) {
                    Column(Modifier.widthIn(max = 420.dp).card().padding(22.dp)) {
                        Text("Cancellare volti e nomi?", color = DF.Text, style = type.headlineSmall)
                        Text("Spariscono i gruppi e i nomi che hai dato" + (if (h.server.config != null) ", anche dal NAS e dagli altri dispositivi" else "") + ", e il riconoscimento si spegne. Le foto non si toccano.",
                            Modifier.padding(top = 8.dp), DF.Muted, style = type.bodyMedium)
                        Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GoldButton("Annulla", Modifier.weight(1f), filled = false) { h.forgetting = false }
                            GoldButton("Cancella", Modifier.weight(1f), danger = true) { h.forgetFaces() }
                        }
                    }
                }
                h.question?.let { q ->
                    Dialog({ h.question = null }) {
                        Column(Modifier.widthIn(max = 420.dp).card().padding(22.dp)) {
                            Text(q.title, color = DF.Text, style = type.headlineSmall)
                            Text(q.text, Modifier.padding(top = 8.dp, bottom = 12.dp), DF.Muted, style = type.bodyMedium)
                            q.choices.forEach { choice ->
                                GoldButton(choice.text, Modifier.padding(top = 10.dp).fillMaxWidth(), danger = choice.danger) { h.question = null; choice.run() }
                            }
                            GoldButton("Annulla", Modifier.padding(top = 10.dp).fillMaxWidth(), filled = false) { h.question = null }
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
