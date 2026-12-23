package app.dgallery

import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlin.math.abs

@Composable
internal fun Editor(m: Media, finish: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initial = Edit(end = m.duration)
    var edit by remember { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var seek by remember { mutableLongStateOf(0) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(seek) {
        if (seek > 0) delay(125)
        try {
            bitmap = withContext(Dispatchers.IO) { frame(context, m, seek, true) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "Anteprima non disponibile" }
        catch (_: OutOfMemoryError) { error = "Immagine troppo grande" }
    }
    fun save() {
        busy = true
        error = null
        scope.launch {
            try {
                exportCopy(context, m, edit)
                finish(true)
            } catch (e: CancellationException) { throw e }
            catch (_: OutOfMemoryError) { error = "Memoria insufficiente per questa foto" }
            catch (_: Exception) { error = "Copia non salvata. Verifica lo spazio libero e il formato del file." }
            finally { busy = false }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) save() else error = "Consenti la scrittura per salvare una copia"
    }
    BackHandler { if (!busy) finish(false) }
    Surface(Modifier.fillMaxSize(), color = DF.Bg) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tool(Icons.Rounded.Close, "Annulla", enabled = !busy) { finish(false) }
                Spacer(Modifier.weight(1f))
                GoldButton("Ripristina", filled = false, dense = true, enabled = !busy && edit != initial) {
                    edit = initial; seek = 0; error = null
                }
                GoldButton("Salva copia", icon = Icons.Rounded.Check, dense = true, enabled = !busy && bitmap != null && edit != initial) {
                    if (Build.VERSION.SDK_INT <= 28) permission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    else save()
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
            error?.let { Text(it, Modifier.padding(20.dp, 10.dp), DF.Error, style = type.bodyMedium) }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val landscape = maxWidth > maxHeight * 1.4f
                val preview = @Composable { modifier: Modifier ->
                    Box(modifier.padding(20.dp), contentAlignment = Alignment.Center) {
                        val image = bitmap
                        if (image != null) {
                            val rotated = remember(image, edit.turns) { image.rotated(edit.turns) }
                            CropPreview(rotated, edit.crop, !busy) { edit = edit.copy(crop = it) }
                        } else if (error == null) CircularProgressIndicator()
                    }
                }
                val tools = @Composable { modifier: Modifier ->
                    Column(modifier.padding(14.dp, 8.dp).card().verticalScroll(rememberScrollState()).padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (busy) "Salvataggio in corso…" else "Trascina gli angoli per ritagliare", color = DF.Muted, style = type.bodyMedium)
                        Row(Modifier.padding(top = 8.dp)) {
                            Action(Icons.Rounded.RotateRight, "Ruota", Modifier.weight(1f), enabled = !busy) {
                                val c = edit.crop
                                edit = edit.copy(turns = (edit.turns + 1) % 4,
                                    crop = Rect(1-c.bottom, c.left, 1-c.top, c.right))
                            }
                            Action(Icons.Rounded.CropSquare, "Quadrato", Modifier.weight(1f), enabled = !busy && bitmap != null) {
                                val image = bitmap ?: return@Action
                                val ratio = if (edit.turns % 2 == 0) image.width.toFloat()/image.height else image.height.toFloat()/image.width
                                val x = (1 - minOf(1f, 1/ratio))/2
                                val y = (1 - minOf(1f, ratio))/2
                                edit = edit.copy(crop = Rect(x,y,1-x,1-y))
                            }
                            Action(Icons.Rounded.CropFree, "Intera", Modifier.weight(1f), enabled = !busy) { edit = edit.copy(crop = whole) }
                            if (m.video) Action(if (edit.mute) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                                if (edit.mute) "Senza audio" else "Audio", Modifier.weight(1f),
                                if (edit.mute) DF.Primary else DF.Text, !busy) { edit = edit.copy(mute = !edit.mute) }
                        }
                        if (m.video && m.duration > 0) {
                            Text("Taglia · ${stamp(edit.start)} – ${stamp(edit.end)}", Modifier.padding(top = 10.dp), DF.Text, style = type.titleSmall)
                            GoldRange(edit.start.toFloat()..edit.end.toFloat(), { range ->
                                val start = range.start.toLong()
                                val end = range.endInclusive.toLong().coerceAtMost(m.duration)
                                if (end - start >= minOf(250L, m.duration)) {
                                    seek = if (start != edit.start) start else (end - 40).coerceAtLeast(0)
                                    edit = edit.copy(start = start, end = end)
                                }
                            }, Modifier.widthIn(max = 540.dp), !busy, 0f..m.duration.toFloat())
                        }
                    }
                }
                if (landscape) Row {
                    preview(Modifier.weight(1f).fillMaxHeight())
                    tools(Modifier.width(300.dp).align(Alignment.CenterVertically))
                } else Column {
                    preview(Modifier.fillMaxWidth().weight(1f))
                    tools(Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * .54f))
                }
            }
        }
    }
}

private fun stamp(ms: Long) = MediaStoreRepo.duration(ms) + "." + (ms / 100 % 10)

@Composable
private fun CropPreview(image: Bitmap, crop: Rect, enabled: Boolean, change: (Rect) -> Unit) {
    val latest by rememberUpdatedState(crop)
    val update by rememberUpdatedState(change)
    Box(Modifier.aspectRatio(image.width.toFloat() / image.height)) {
        Image(image.asImageBitmap(), "Anteprima", Modifier.fillMaxSize())
        Canvas(Modifier.matchParentSize().pointerInput(image, enabled) {
            if (!enabled) return@pointerInput
            var left = false
            var top = false
            var move = false
            detectDragGestures(onDragStart = {
                val x = it.x / size.width
                val y = it.y / size.height
                left = x < latest.center.x
                top = y < latest.center.y
                move = latest.contains(Offset(x,y)) &&
                    abs(x - (if (left) latest.left else latest.right)) * size.width > 26.dp.toPx() &&
                    abs(y - (if (top) latest.top else latest.bottom)) * size.height > 26.dp.toPx()
            }) { event, delta ->
                event.consume()
                val dx = delta.x / size.width
                val dy = delta.y / size.height
                val c = latest
                update(if (move) c.translate(Offset(dx.coerceIn(-c.left,1-c.right),dy.coerceIn(-c.top,1-c.bottom)))
                else Rect(if (left) (c.left+dx).coerceIn(0f,(c.right-.1f).coerceAtLeast(0f)) else c.left,
                    if (top) (c.top+dy).coerceIn(0f,(c.bottom-.1f).coerceAtLeast(0f)) else c.top,
                    if (!left) (c.right+dx).coerceIn((c.left+.1f).coerceAtMost(1f),1f) else c.right,
                    if (!top) (c.bottom+dy).coerceIn((c.top+.1f).coerceAtMost(1f),1f) else c.bottom))
            }
        }) {
            val r = Rect(size.width*crop.left, size.height*crop.top, size.width*crop.right, size.height*crop.bottom)
            clipRect(r.left, r.top, r.right, r.bottom, ClipOp.Difference) { drawRect(DF.Bg.copy(.7f)) }
            drawRect(DF.Primary, r.topLeft, r.size, style = Stroke(2.dp.toPx()))
            for (i in 1..2) {
                val x = r.left + r.width*i/3
                val y = r.top + r.height*i/3
                drawLine(DF.Secondary.copy(.45f), Offset(x,r.top), Offset(x,r.bottom))
                drawLine(DF.Secondary.copy(.45f), Offset(r.left,y), Offset(r.right,y))
            }
            for (p in listOf(r.topLeft,r.topRight,r.bottomLeft,r.bottomRight)) {
                drawCircle(DF.Bg, 9.dp.toPx(), p)
                drawCircle(DF.Primary, 7.dp.toPx(), p)
            }
        }
    }
}
