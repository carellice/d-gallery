package app.dgallery

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs
import kotlin.math.roundToInt

/** Una parola letta in una foto. [corners]: i quattro angoli in senso orario, da quello in alto a sinistra, da 0 a 1 della foto. */
class Word(val text: String, val after: String, val corners: List<Offset>) {
    /** Quanto dista [p] dalla parola, 0 se è dentro. [size] è la foto sullo schermo: la parola può essere inclinata. */
    internal fun distance(p: Offset, size: Size): Float {
        val (a, b, _, d) = corners.map { Offset(it.x * size.width, it.y * size.height) }
        fun beyond(side: Offset): Float {
            val length = side.getDistance().coerceAtLeast(1e-3f)
            val at = ((p - a).x * side.x + (p - a).y * side.y) / length
            return abs(at - length / 2) - length / 2
        }
        return Offset(beyond(b - a).coerceAtLeast(0f), beyond(d - a).coerceAtLeast(0f)).getDistance()
    }
}

internal fun List<Word>.text(range: IntRange? = null) = (if (range == null) this else slice(range)).joinToString("") { it.text + it.after }.trim()

/** Il testo di una foto, nell'ordine in cui si legge. Il modello sta nell'app: la foto non esce dal telefono. Non va chiamata dal thread principale. */
internal fun words(photo: Bitmap): List<Word> = reader().use { words(photo, it) }

/** Da chiudere. Chi legge molte foto di seguito ne tiene aperto uno solo. */
internal fun reader() = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

internal fun words(photo: Bitmap, reader: TextRecognizer): List<Word> {
    val blocks = Tasks.await(reader.process(InputImage.fromBitmap(photo, 0))).textBlocks
    // Se il foglio è di traverso o capovolto, le righe arrivano nell'ordine della foto: si rimettono in quello della scritta.
    val turn = blocks.flatMap { it.lines }.groupingBy { (it.angle / 90).roundToInt() and 3 }.eachCount().maxByOrNull { it.value }?.key ?: 0
    fun down(box: Rect?) = if (box == null) 0 else when (turn) { 1 -> -box.centerX(); 2 -> -box.centerY(); 3 -> box.centerX(); else -> 0 }
    return blocks.sortedBy { down(it.boundingBox) }.flatMap { block -> block.lines.sortedBy { down(it.boundingBox) } }
        // Foglie, stoffe e grate a volte sembrano lettere: il lettore stesso ne è poco sicuro.
        .filter { line -> line.confidence >= .5f && line.text.count { it.isLetterOrDigit() } > 1 }
        .flatMap { line ->
            line.elements.mapIndexedNotNull { i, e ->
                e.cornerPoints?.let { c -> Word(e.text, if (i == line.elements.lastIndex) "\n" else " ", c.map { Offset(it.x / photo.width.toFloat(), it.y / photo.height.toFloat()) }) }
            }
        }
}

/** Le parole sopra la foto, larga e alta [real]: un tocco ne sceglie una, trascinando si arriva fin dove serve. */
@Composable
internal fun Words(words: List<Word>, real: Size, zoom: Float, chosen: IntRange?, choose: (IntRange?) -> Unit) {
    val now by rememberUpdatedState(chosen)
    val scale by rememberUpdatedState(zoom)
    val tell by rememberUpdatedState(choose)
    fun fitted(room: Size) = real * minOf(room.width / real.width.coerceAtLeast(1f), room.height / real.height.coerceAtLeast(1f))
    fun corner(room: Size, photo: Size) = Offset((room.width - photo.width) / 2, (room.height - photo.height) / 2)
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = words.text() }.pointerInput(words, real) {
        val room = Size(size.width.toFloat(), size.height.toFloat())
        val photo = fitted(room)
        val corner = corner(room, photo)
        fun nearest(p: Offset) = words.indices.minBy { words[it].distance(p - corner, photo) }
        awaitEachGesture {
            val down = awaitFirstDown()
            val first = nearest(down.position)
            if (words[first].distance(down.position - corner, photo) > 12.dp.toPx() / scale) {
                // Un tocco fuori dal testo toglie la scelta; se non c'è, resta alla foto.
                waitForUpOrCancellation()?.let { if (now != null) { it.consume(); tell(null) } }
                return@awaitEachGesture
            }
            val before = now
            down.consume()
            tell(first..first)
            do {
                val event = awaitPointerEvent()
                // Due dita: si sta ingrandendo la foto.
                if (event.changes.size > 1) { tell(before); break }
                val to = nearest(event.changes[0].position)
                event.changes[0].consume()
                tell(minOf(first, to)..maxOf(first, to))
            } while (event.changes[0].pressed)
        }
    }) {
        val photo = fitted(size)
        val corner = corner(size, photo)
        words.forEachIndexed { i, word ->
            val path = Path().apply {
                word.corners.forEachIndexed { n, c -> (corner + Offset(c.x * photo.width, c.y * photo.height)).let { if (n == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
                close()
            }
            drawPath(path, DF.Primary, if (chosen != null && i in chosen) .55f else .28f)
        }
    }
}
