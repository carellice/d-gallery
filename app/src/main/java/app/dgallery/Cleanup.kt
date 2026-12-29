package app.dgallery

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Le foto quasi uguali. Che aspetto ha una foto sta in pochi caratteri, con gli stessi passi di PWA/server/src/look.ts,
 * così il telefono e il server danno la stessa risposta; i gruppi seguono le regole di similar() in PWA/shared/media.ts.
 */
object Similar {
    /** Il lato lungo a cui si guarda ogni foto. */
    const val SIDE = 1024
    private const val N = 9

    /** Quali parti sono più chiare di quelle accanto (128 bit) e il colore medio; poi la nitidezza, che vale solo tra foto simili. */
    fun look(photo: Bitmap, megapixels: Double): Pair<String, Float> {
        val w = photo.width; val h = photo.height
        val argb = IntArray(w * h).also { photo.getPixels(it, 0, w, 0, 0, w, h) }
        val grey = FloatArray(w * h)
        val cells = DoubleArray(N * N); val sizes = IntArray(N * N)
        val color = LongArray(3)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val c = argb[i]
            val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
            color[0] += r.toLong(); color[1] += g.toLong(); color[2] += b.toLong()
            grey[i] = (r * 299 + g * 587 + b * 114) / 1000f
            val cell = y * N / h * N + x * N / w
            cells[cell] += grey[i].toDouble(); sizes[cell]++
        }
        fun at(y: Int, x: Int) = cells[y * N + x] / sizes[y * N + x].coerceAtLeast(1)
        val look = buildString {
            for (down in 0..1) for (y in 0 until N - 1) {
                var bits = 0
                // Un livello di differenza è rumore: un cielo uniforme deve dare sempre gli stessi bit.
                for (x in 0 until N - 1) bits = bits shl 1 or if (at(y, x) - at(y + down, x + 1 - down) > 1) 1 else 0
                append("%02x".format(bits))
            }
            color.forEach { append("%02x".format((it.toDouble() / (w * h)).roundToInt())) }
        }
        // Dove la foto è a fuoco i bordi sono netti: quanto varia il Laplaciano dice quanto è nitida.
        var sum = 0.0; var squares = 0.0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val edge = (4 * grey[i] - grey[i - 1] - grey[i + 1] - grey[i - w] - grey[i + w]).toDouble()
            sum += edge; squares += edge * edge
        }
        val n = ((w - 2) * (h - 2)).coerceAtLeast(1)
        return look to (sqrt((squares / n - (sum / n) * (sum / n)).coerceAtLeast(0.0)) * sqrt(megapixels)).toFloat()
    }

    /** Bit diversi, su 128: la stessa scena scattata di nuovo, e una copia della stessa foto. Due foto qualsiasi ne hanno 45 o più. */
    private const val SCENE = 26
    private const val COPY = 7
    /** Gli scatti della stessa scena sono vicini nel tempo. */
    private const val PAUSE = 10 * 60_000L

    private class Seen(val m: Media) {
        val bits = LongArray(2) { m.look.substring(it * 16, it * 16 + 16).toULong(16).toLong() }
        val color = IntArray(3) { m.look.substring(32 + it * 2, 34 + it * 2).toInt(16) }
        val shape = ln(maxOf(m.width, m.height).toDouble() / minOf(m.width, m.height))
    }

    private fun distance(a: Seen, b: Seen) = (a.bits[0] xor b.bits[0]).countOneBits() + (a.bits[1] xor b.bits[1]).countOneBits()

    /** Una copia può essere più piccola o più compressa, ma ha la stessa forma e gli stessi colori. */
    private fun copies(a: Seen, b: Seen) = distance(a, b) <= COPY && a.color.indices.all { abs(a.color[it] - b.color[it]) <= 12 } && abs(a.shape - b.shape) < .03

    /**
     * Le foto quasi uguali, insieme: prima la migliore, poi le altre per data. Le preferite vengono prima di tutte, poi le
     * più nitide. Un gruppo si confronta solo col suo primo scatto, o girando piano la fotocamera si legherebbero due viste
     * che non hanno niente in comune.
     */
    fun groups(items: List<Media>, favorites: Set<String>): List<List<Media>> {
        val byDate = compareBy<Media> { it.date }.thenBy { it.key }
        val photos = items.filter { it.look.length == 38 && !it.video && it.expires == 0L && it.width > 0 && it.height > 0 }.sortedWith(byDate).map(::Seen)
        val groups = ArrayList<MutableList<Seen>>()
        var open = emptyList<MutableList<Seen>>()
        for (photo in photos) {
            open = open.filter { photo.m.date - it.last().m.date <= PAUSE }
            val near = open.map { it to distance(it[0], photo) }.filter { it.second <= SCENE }.minByOrNull { it.second }?.first
            if (near != null) near += photo
            else mutableListOf(photo).let { groups += it; open = open + listOf(it) }
        }
        // Le copie possono avere qualsiasi data. Con al massimo 7 bit diversi, almeno uno degli 8 pezzi da 16 bit è uguale.
        val buckets = HashMap<Int, MutableList<MutableList<Seen>>>()
        val left = groups.filter { group ->
            val keys = (0 until 8).map { i -> i to (group[0].bits[i / 4] ushr (i % 4 * 16) and 0xffff).toInt() }
                .filter { it.second != 0 && it.second != 0xffff }.map { it.first shl 16 or it.second }
            val twin = keys.firstNotNullOfOrNull { k -> buckets[k]?.find { copies(it[0], group[0]) } }
            if (twin != null) twin += group else keys.forEach { buckets.getOrPut(it) { ArrayList() } += group }
            twin == null
        }
        val best = compareByDescending<Media> { it.key in favorites }.thenByDescending { it.quality }.thenByDescending { it.size }
        return left.filter { it.size > 1 }.map { g ->
            val list = g.map { it.m }.sortedWith(byDate)
            val first = list.minWith(best)
            listOf(first) + (list - first)
        }.sortedByDescending { it[0].date }
    }
}

/** Le foto quasi uguali, con la migliore già scelta. Quello che se ne va passa da «Elimina», come da ogni altra parte. */
@Composable
fun CleanupPage(h: Hub) {
    val groups = h.similar
    /** Le scelte diverse dal consiglio: per ogni gruppo, cosa tenere. */
    val choices = remember { mutableStateMapOf<String, Set<String>>() }
    fun id(g: List<Media>) = g.map { it.key }.sorted().joinToString()
    fun kept(g: List<Media>) = choices[id(g)] ?: g.filterIndexed { i, m -> i == 0 || h.isFavorite(m) }.mapTo(HashSet()) { it.key }
    fun out(g: List<Media>) = kept(g).let { stays -> g.filter { it.key !in stays } }
    val columns = if (LocalConfiguration.current.screenWidthDp >= 600) 6 else 3
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, gridBottom()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (groups.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(vertical = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.CleaningServices, null, Modifier.size(46.dp), DF.Primary)
                Text("Niente da pulire", Modifier.padding(top = 18.dp, bottom = 8.dp), DF.Text, style = type.headlineSmall)
                Text("Quando fai più scatti della stessa cosa, o salvi due volte la stessa foto, li trovi qui insieme.", color = DF.Muted,
                    style = type.bodyMedium, textAlign = TextAlign.Center)
            }
        } else item {
            Text("Scatti quasi uguali. Tengo la foto più nitida e grande, o le tue preferite: tocca una foto per cambiare idea.", color = DF.Muted, style = type.bodyMedium)
            val leaving = groups.flatMap(::out)
            if (groups.size > 1 && leaving.isNotEmpty()) GoldButton("Tieni solo le migliori · libera ${MediaStoreRepo.bytes(leaving.sumOf { it.size })}",
                Modifier.padding(top = 14.dp).fillMaxWidth(), Icons.Rounded.CleaningServices) {
                h.question = Question("Pulire tutti i gruppi?", "Foto da eliminare: ${leaving.size}, da ${groups.size} gruppi. In ognuno resta quella che hai scelto.",
                    listOf(Choice("Pulisci", true) { h.remove(leaving) }))
            }
        }
        items(groups, key = ::id) { g ->
            val stays = kept(g)
            Column(Modifier.animateItem().fillMaxWidth().card().padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(count(g.size, "foto simile", "foto simili"), color = DF.Text, style = type.titleMedium)
                        Text(MediaStoreRepo.dayLabel(g[0].date), color = DF.Muted, style = type.bodySmall)
                    }
                    Row(Modifier.press { h.viewer = ViewerState(g, 0) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Fullscreen, null, Modifier.size(20.dp), DF.Primary)
                        Text("Confronta", Modifier.padding(start = 6.dp), DF.Primary, style = type.labelLarge)
                    }
                }
                Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    g.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { m ->
                                Shot(m, h, m.key in stays, m === g[0], Modifier.weight(1f)) {
                                    val next = if (m.key in stays) stays - m.key else stays + m.key
                                    if (next.isEmpty()) h.toast = "Tienine almeno una" else choices[id(g)] = next
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val leaving = out(g)
                    GoldButton("Tieni tutte", Modifier.weight(1f), filled = false, dense = true) { h.keepAll(g) }
                    GoldButton(if (leaving.isEmpty()) "Elimina" else "Elimina ${leaving.size}", Modifier.weight(1f), dense = true, enabled = leaving.isNotEmpty(), danger = true) { h.remove(leaving) }
                }
            }
        }
    }
}

@Composable
private fun Shot(m: Media, h: Hub, stays: Boolean, best: Boolean, modifier: Modifier, toggle: () -> Unit) {
    val light by animateFloatAsState(if (stays) 1f else .4f, label = "Luce")
    val shape = RoundedCornerShape(14.dp)
    val dark = Modifier.background(DF.Bg.copy(.78f), CircleShape)
    Box(modifier.aspectRatio(1f).then(thumbnail(h, m)).semantics {
        selected = stays
        contentDescription = "${m.name}: " + (if (stays) "da tenere" else "da eliminare") + if (best) ", la migliore" else ""
    }.press(onClick = toggle).clip(shape).background(DF.SurfaceHigher).then(if (stays) Modifier.border(2.dp, DF.Primary, shape) else Modifier)) {
        Picture(m, Modifier.fillMaxSize().graphicsLayer { alpha = light })
        Icon(if (stays) Icons.Rounded.Check else Icons.Rounded.DeleteOutline, null, Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp)
            .then(if (stays) Modifier.background(gold, CircleShape) else dark).padding(4.dp), if (stays) DF.OnPrimary else DF.Error)
        if (best) Row(Modifier.align(Alignment.BottomStart).padding(6.dp).then(dark).padding(start = 5.dp, end = 8.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Star, null, Modifier.size(13.dp), DF.Primary)
            Text("Migliore", Modifier.padding(start = 3.dp), DF.Primary, style = type.labelSmall, maxLines = 1)
        }
    }
}
