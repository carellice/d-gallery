package app.dgallery

import android.content.Context
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

data class Slides(val title: String, val media: List<Media>)

private const val origin = "https://appassets.androidplatform.net"

internal class SlideContent(private val context: Context, private val slides: Slides) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

    private fun playlist(): ByteArrayInputStream {
        val items = JSONArray()
        slides.media.forEachIndexed { index, m ->
            items.put(JSONObject().put("id", index + 1).put("name", m.name).put("rel", m.name)
                .put("mtime", m.date).put("type", if (m.video) "video" else "image"))
        }
        return JSONObject().put("name", slides.title).put("items", items).toString().byteInputStream()
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
        fun missing() = WebResourceResponse("text/plain", null, 404, "Missing", emptyMap(), null)
        if (!request.url.toString().startsWith("$origin/")) return missing()
        val path = request.url.path?.drop(1) ?: return missing()
        return try {
            val result = when {
                path == "playlist" -> WebResourceResponse("application/json", "UTF-8", playlist())
                path.startsWith("media/") -> {
                    val index = path.substringAfter('/').toInt() - 1
                    val range = request.requestHeaders.entries.find { it.key.equals("Range", true) }?.value
                    stream(slides.media[index], range)
                }
                path == "fonts/inter.ttf" -> WebResourceResponse("font/ttf", null, context.resources.openRawResource(R.font.inter))
                path == "fonts/bricolage.ttf" -> WebResourceResponse("font/ttf", null, context.resources.openRawResource(R.font.bricolage))
                else -> {
                    val type = when (path) {
                        "index.html" -> "text/html"
                        "styles.css" -> "text/css"
                        "js/icons.js","js/ui.js","js/platform.js","js/settings.js","js/transitions.js","js/player.js" -> "application/javascript"
                        else -> return missing()
                    }
                    WebResourceResponse(type, "UTF-8", context.assets.open("slides/$path"))
                }
            }
            result.responseHeaders = result.responseHeaders.orEmpty() + ("Cache-Control" to "no-store")
            result
        } catch (_: Exception) { missing() }
    }

    /** Dal server arriva già a pezzi, con le sue intestazioni; delle foto la versione per lo schermo. */
    private fun remote(m: Media, range: String?): WebResourceResponse {
        val conn = Server.get(context).stream(m.screen.takeUnless { m.video } ?: m.uri, range)
        check(conn.responseCode in 200..299)
        val headers = listOf("Content-Length", "Content-Range", "Accept-Ranges").mapNotNull { name -> conn.getHeaderField(name)?.let { name to it } }.toMap()
        return WebResourceResponse(conn.contentType, null, conn.responseCode, if (conn.responseCode == 206) "Partial Content" else "OK", headers, conn.inputStream)
    }

    internal fun stream(m: Media, range: String?): WebResourceResponse {
        if (m.remote) return remote(m, range)
        val parts = range?.let { Regex("bytes=([0-9]+)-([0-9]*)").matchEntire(it)?.groupValues }
        val start = parts?.get(1)?.toLong() ?: 0L
        val end = minOf(parts?.get(2)?.toLongOrNull() ?: Long.MAX_VALUE, m.size - 1)
        val headers = mutableMapOf("Accept-Ranges" to "bytes")
        if (m.size > 0) {
            require(start <= end)
            headers["Content-Length"] = (end - start + 1).toString()
            if (parts != null) headers["Content-Range"] = "bytes $start-$end/${m.size}"
        }
        val input = checkNotNull(context.contentResolver.openInputStream(m.uri))
        try {
            var skipped = 0L
            while (skipped < start) skipped += input.skip(start - skipped).also { check(it > 0) }
            val bounded = object : java.io.FilterInputStream(input) {
                var left = if (m.size > 0) end - start + 1 else Long.MAX_VALUE
                override fun read(): Int = if (left <= 0) -1 else super.read().also { if (it >= 0) left-- }
                override fun read(b: ByteArray, off: Int, len: Int): Int =
                    if (left <= 0) -1 else super.read(b, off, minOf(left, len.toLong()).toInt()).also { if (it > 0) left -= it }
            }
            return if (headers.containsKey("Content-Range"))
                WebResourceResponse(m.mime, null, 206, "Partial Content", headers, bounded)
            else WebResourceResponse(m.mime, null, 200, "OK", headers, bounded)
        } catch (e: Exception) { input.close(); throw e }
    }
}

@Suppress("SetJavaScriptEnabled")
@Composable
fun SlidePlayer(slides: Slides, close: () -> Unit) {
    val window = LocalActivity.current!!.window
    val bars = WindowCompat.getInsetsController(window, window.decorView)
    val mask = WindowInsetsCompat.Type.systemBars()
    var web by remember { mutableStateOf<WebView?>(null) }
    BackHandler {
        web?.evaluateJavascript("typeof galleryBack === 'function' && (galleryBack(),true)") {
            if (it != "true") close()
        } ?: close()
    }
    LifecycleResumeEffect(web) {
        web?.onResume()
        onPauseOrDispose {
            web?.evaluateJavascript("typeof Player !== 'undefined' && Player.pause()", null)
            web?.onPause()
        }
    }
    AndroidView(modifier = Modifier.fillMaxSize().displayCutoutPadding().systemBarsPadding(),
        factory = { ctx ->
            WebView(ctx).apply {
                web = this
                setBackgroundColor(android.graphics.Color.BLACK)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkLoads = true
                    mediaPlaybackRequiresUserGesture = false
                }
                webViewClient = SlideContent(ctx, slides)
                addJavascriptInterface(object {
                    @JavascriptInterface fun exit() { post { close() } }
                    @JavascriptInterface fun awake(on: Boolean) { post { keepScreenOn = on } }
                    @JavascriptInterface fun fullscreen(on: Boolean) {
                        post { if (isAttachedToWindow && on) bars.hide(mask) else bars.show(mask) }
                    }
                }, "Gallery")
                loadUrl("$origin/index.html")
            }
        }, onRelease = {
            web = null
            bars.show(mask)
            it.removeJavascriptInterface("Gallery")
            it.destroy()
        })
}
