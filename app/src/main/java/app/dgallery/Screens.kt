package app.dgallery

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlin.math.absoluteValue

private val gradientText = Type.hero.copy(brush = Palette.brand)

// ---------- Foto ----------

@Composable
fun PhotosScreen(hub: Hub, wide: Boolean) {
    val items = remember(hub.all, hub.filter) {
        when (hub.filter) {
            1 -> hub.all.filter { !it.video }
            2 -> hub.all.filter { it.video }
            else -> hub.all
        }
    }
    val photos = remember(hub.all) { hub.all.count { !it.video } }
    MediaGrid(hub, items, wide, top = PaddingValues(top = 0.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "hero", contentType = "hero") {
            Column(Modifier.statusBarsPadding().padding(top = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp).appear(0)) {
                    Column(Modifier.weight(1f)) {
                        Text("D Gallery", style = gradientText)
                        Text("$photos foto · ${hub.all.size - photos} video", style = Type.body)
                    }
                    LogoButton { hub.infoOpen = true }
                }
                if (hub.partial) LimitedBanner(Modifier.padding(top = 14.dp).appear(1))
                if (hub.memories.isNotEmpty()) {
                    Text("RICORDI", style = Type.label, modifier = Modifier.padding(start = 6.dp, top = 22.dp, bottom = 10.dp).appear(1))
                    Memories(hub, wide, Modifier.appear(2))
                }
                Segmented(listOf("Tutto", "Foto", "Video"), hub.filter, Modifier.padding(top = 20.dp).appear(3)) { hub.filter = it }
            }
        }
    }
}

/** Il logo piccolo in alto: gira piano e apre le informazioni. */
@Composable
private fun LogoButton(onClick: () -> Unit) {
    val spin by rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "s")
    Box(
        Modifier.size(50.dp).clip(CircleShape).background(Palette.panel).border(1.dp, Palette.line, CircleShape).bouncy(0.86f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Logo(1f, Modifier.size(32.dp), spin = spin) }
}

@Composable
private fun LimitedBanner(modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Palette.amber.copy(alpha = 0.12f))
            .border(1.dp, Palette.amber.copy(alpha = 0.3f), RoundedCornerShape(18.dp)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Lock, null, tint = Palette.amber, modifier = Modifier.size(20.dp))
        Gap(w = 12.dp)
        Text("Vedi solo le foto che hai scelto. Consenti l'accesso a tutte dalle impostazioni dell'app.", style = Type.small.copy(color = Palette.text))
    }
}

/** Ricordi: card grandi che scorrono da sole, con le foto che si muovono piano (effetto Ken Burns). */
@Composable
private fun Memories(hub: Hub, wide: Boolean, modifier: Modifier) {
    val list = hub.memories
    val pager = rememberPagerState { list.size }
    LaunchedEffect(list.size) {
        while (list.size > 1) {
            delay(5200)
            if (!pager.isScrollInProgress) pager.animateScrollToPage((pager.currentPage + 1) % list.size, animationSpec = tween(900, easing = FastOutSlowInEasing))
        }
    }
    val drift by rememberInfiniteTransition(label = "kb").animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse), label = "d")
    HorizontalPager(
        pager,
        modifier.fillMaxWidth().height(if (wide) 300.dp else 230.dp),
        contentPadding = PaddingValues(end = if (wide) 360.dp else 44.dp),
        pageSpacing = 12.dp,
        beyondViewportPageCount = 1,
    ) { page ->
        val mem = list[page]
        val off = (pager.currentPage - page + pager.currentPageOffsetFraction)
        val cover = mem.items.first()
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer {
                    val f = 1f - 0.08f * off.absoluteValue.coerceAtMost(1f)
                    scaleX = f; scaleY = f
                    rotationY = off.coerceIn(-1f, 1f) * 8f
                    cameraDistance = 12 * density
                }
                .clip(CardShape).background(Palette.panel)
                .bouncy(0.96f) { hub.open(mem.items, 0, fromTile = false) },
        ) {
            AsyncImage(
                cover.uri, null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val s = 1.08f + 0.12f * drift
                    scaleX = s; scaleY = s
                    translationX = (drift - 0.5f) * 40f + off * 120f
                },
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color(0xE6070519))))
            Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
                Text(mem.title, style = Type.title.copy(fontSize = 26.sp, color = Color.White))
                Text(mem.subtitle, style = Type.body.copy(color = Color.White.copy(alpha = 0.8f)))
            }
            Row(
                Modifier.align(Alignment.TopEnd).padding(14.dp).clip(CircleShape).background(Color(0x66000000)).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = Palette.amber, modifier = Modifier.size(14.dp))
                Gap(w = 6.dp)
                Text("${mem.items.size}", style = Type.small.copy(color = Color.White, fontWeight = FontWeight.Bold))
            }
        }
    }
}

/** Selettore a segmenti con l'indicatore a gradiente che scivola a molla. */
@Composable
fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val seg = 86.dp
    val x by animateDpAsState(seg * selected, spring(0.7f, Spring.StiffnessMediumLow), label = "seg")
    Box(modifier.clip(CircleShape).background(Palette.panel).border(1.dp, Palette.line, CircleShape).padding(4.dp)) {
        Box(Modifier.offset(x = x).size(seg, 38.dp).clip(CircleShape).background(Palette.brand))
        Row {
            options.forEachIndexed { i, label ->
                Box(
                    Modifier.size(seg, 38.dp).clip(CircleShape)
                        .clickable(remember { MutableInteractionSource() }, null) { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    val c by animateColorAsState(if (i == selected) Palette.ink else Palette.muted, label = "c")
                    Text(label, style = Type.small.copy(color = c, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp))
                }
            }
        }
    }
}

// ---------- Album ----------

@Composable
fun AlbumsScreen(hub: Hub, wide: Boolean) {
    AnimatedContent(
        hub.album,
        transitionSpec = {
            if (targetState != null) (fadeIn(tween(260)) + scaleIn(initialScale = 0.9f, animationSpec = spring(0.8f, Spring.StiffnessLow))) togetherWith
                (fadeOut(tween(200)) + scaleOut(targetScale = 1.06f))
            else (fadeIn(tween(260)) + scaleIn(initialScale = 1.06f)) togetherWith (fadeOut(tween(200)) + scaleOut(targetScale = 0.9f))
        },
        label = "album",
    ) { open ->
        if (open == null) AlbumList(hub, wide) else AlbumDetail(hub, open, wide)
    }
}

@Composable
private fun AlbumList(hub: Hub, wide: Boolean) {
    val videos = remember(hub.all) { hub.all.filter { it.video } }
    val list = remember(hub.albums, videos) {
        (if (videos.isNotEmpty()) listOf(Album("__video", "Video", videos)) else emptyList()) + hub.albums
    }
    LazyVerticalGrid(
        GridCells.Adaptive(if (wide) 190.dp else 150.dp),
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 140.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.statusBarsPadding().padding(top = 14.dp, bottom = 6.dp).appear(0)) {
                Text("Album", style = gradientText)
                Text("${hub.albums.size} cartelle", style = Type.body)
            }
        }
        itemsIndexed(list, key = { _, a -> a.id }) { i, a ->
            AlbumCard(a, Modifier.appear(i + 1)) { hub.album = a }
        }
    }
}

@Composable
private fun AlbumCard(a: Album, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.bouncy(0.95f, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(CardShape).background(Palette.panel)) {
            AsyncImage(a.items.first().uri, a.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            // Una seconda foto in piccolo, come un mazzo di stampe.
            a.items.getOrNull(1)?.let {
                AsyncImage(
                    it.uri, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp).size(46.dp)
                        .graphicsLayer { rotationZ = 8f }.clip(RoundedCornerShape(12.dp))
                        .border(2.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(12.dp)),
                )
            }
            if (a.id == "__video") Box(
                Modifier.align(Alignment.TopStart).padding(10.dp).size(30.dp).clip(CircleShape).background(Palette.brand),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.PlayArrow, null, tint = Palette.ink, modifier = Modifier.size(18.dp)) }
        }
        Text(a.name, style = Type.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
        Text("${a.items.size}", style = Type.small, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun AlbumDetail(hub: Hub, a: Album, wide: Boolean) {
    MediaGrid(hub, a.items, wide) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "albumhead") {
            Row(Modifier.statusBarsPadding().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassBtn(Icons.Rounded.ArrowBack, "Indietro") { hub.album = null }
                Gap(w = 14.dp)
                Column {
                    Text(a.name, style = gradientText.copy(fontSize = 28.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${a.items.size} elementi", style = Type.body)
                }
            }
        }
    }
}

// ---------- Preferiti ----------

@Composable
fun FavoritesScreen(hub: Hub, wide: Boolean) {
    val items = remember(hub.all, hub.favorites) { hub.all.filter { it.key in hub.favorites } }
    if (items.isEmpty()) {
        val beat by rememberInfiniteTransition(label = "beat").animateFloat(
            1f, 1.18f, infiniteRepeatable(keyframes { durationMillis = 1200; 1f at 0; 1.18f at 140; 1f at 300; 1.12f at 440; 1f at 640 }), label = "b",
        )
        Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Rounded.Favorite, null, tint = Palette.coral, modifier = Modifier.size(84.dp).graphicsLayer { scaleX = beat; scaleY = beat })
            Gap(h = 20.dp)
            Text("Nessun preferito", style = Type.title)
            Gap(h = 6.dp)
            Text("Tocca il cuore su una foto o un video per ritrovarlo qui.", style = Type.body, textAlign = TextAlign.Center)
        }
        return
    }
    MediaGrid(hub, items, wide) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "favhead") {
            Column(Modifier.statusBarsPadding().padding(top = 14.dp, start = 6.dp).appear(0)) {
                Text("Preferiti", style = gradientText)
                Text("${items.size} elementi", style = Type.body)
            }
        }
    }
}

// ---------- Navigazione ----------

private data class Dest(val label: String, val icon: ImageVector)

private val dests = listOf(
    Dest("Foto", Icons.Rounded.PhotoLibrary),
    Dest("Album", Icons.Rounded.Collections),
    Dest("Preferiti", Icons.Rounded.Favorite),
)

/** Barra flottante su vetro, con la pillola a gradiente che scivola sulla scheda attiva. Verticale su tablet. */
@Composable
fun NavBar(hub: Hub, vertical: Boolean, modifier: Modifier = Modifier) {
    val item = 74.dp
    val pos by animateDpAsState(item * hub.tab, spring(0.68f, Spring.StiffnessMediumLow), label = "nav")
    val shape = RoundedCornerShape(30.dp)
    Box(modifier.clip(shape).background(Color(0xE6100E24)).border(1.dp, Palette.line, shape).padding(6.dp)) {
        Box(
            Modifier.then(if (vertical) Modifier.offset(y = pos) else Modifier.offset(x = pos))
                .size(item, 58.dp).clip(RoundedCornerShape(24.dp)).background(Palette.brand),
        )
        val content: @Composable () -> Unit = {
            dests.forEachIndexed { i, d ->
                val active = hub.tab == i
                val c by animateColorAsState(if (active) Palette.ink else Palette.muted, label = "nc")
                val lift by animateFloatAsState(if (active) 1.12f else 1f, spring(0.4f), label = "nl")
                Column(
                    Modifier.size(item, 58.dp).clip(RoundedCornerShape(24.dp))
                        .clickable(remember { MutableInteractionSource() }, null) {
                            if (hub.tab == i) hub.album = null
                            hub.tab = i
                        },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Icon(d.icon, d.label, tint = c, modifier = Modifier.size(22.dp).graphicsLayer { scaleX = lift; scaleY = lift })
                    Text(d.label, style = Type.small.copy(color = c, fontSize = 11.sp, fontWeight = FontWeight.Bold))
                }
            }
        }
        if (vertical) Column { content() } else Row { content() }
    }
}

/** Barra della selezione: quanti, condividi, preferito, elimina. Prende il posto della navigazione. */
@Composable
fun SelectionBar(hub: Hub, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(30.dp)
    Row(
        modifier.clip(shape).background(Color(0xF0100E24)).border(1.dp, Palette.line, shape).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(Icons.Rounded.Close, "Annulla", size = 48.dp) { hub.selection = emptySet() }
        AnimatedContent(hub.selection.size, transitionSpec = {
            (slideInVertically { if (targetState > initialState) it else -it } + fadeIn()) togetherWith
                (slideOutVertically { if (targetState > initialState) -it else it } + fadeOut())
        }, label = "count") { n ->
            Text("$n", style = Type.title.copy(fontSize = 20.sp), modifier = Modifier.widthIn(min = 36.dp))
        }
        Gap(w = 8.dp)
        IconBtn(Icons.Rounded.Share, "Condividi", size = 48.dp) { hub.share(hub.selected()) }
        IconBtn(Icons.Rounded.FavoriteBorder, "Preferiti", tint = Palette.coral, size = 48.dp) { hub.toggleFavorite(hub.selected()) }
        IconBtn(Icons.Rounded.Delete, "Elimina", tint = Palette.danger, size = 48.dp) { hub.delete(hub.selected()) }
    }
}

// ---------- Permesso ----------

@Composable
fun PermissionScreen(onAsk: () -> Unit) {
    val spin by rememberInfiniteTransition(label = "p").animateFloat(0f, 360f, infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "s")
    val draw = remember { Animatable(0f) }
    LaunchedEffect(Unit) { draw.animateTo(1f, tween(1400)) }
    Box(Modifier.fillMaxSize()) {
        Aurora()
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Logo(draw.value, Modifier.size(150.dp), spin = spin)
            Gap(h = 30.dp)
            Text("I tuoi ricordi,\nin un posto bellissimo.", style = Type.hero.copy(fontSize = 30.sp, textAlign = TextAlign.Center))
            Gap(h = 14.dp)
            Text(
                "D Gallery ha bisogno di vedere foto e video del telefono. Restano sul telefono: niente account, niente cloud.",
                style = Type.body, textAlign = TextAlign.Center,
            )
            Gap(h = 34.dp)
            GradientPill("Consenti accesso", Icons.Rounded.PhotoLibrary, onClick = onAsk)
        }
    }
}

// ---------- Informazioni ----------

@Composable
fun InfoSheet(hub: Hub) {
    val context = LocalContext.current
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, spring(0.78f, Spring.StiffnessLow)) }
    fun openUrl(url: String) = context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    val spin by rememberInfiniteTransition(label = "i").animateFloat(0f, 360f, infiniteRepeatable(tween(12000, easing = LinearEasing)), label = "s")
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f * shown.value))
            .clickable(remember { MutableInteractionSource() }, null) { hub.infoOpen = false },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth()
                .graphicsLayer { translationY = (1f - shown.value) * 900f }
                .clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)).background(Palette.panel)
                .clickable(remember { MutableInteractionSource() }, null) {}
                .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(Palette.faint))
            Gap(h = 20.dp)
            Logo(shown.value.coerceIn(0f, 1f), Modifier.size(84.dp), spin = spin)
            Gap(h = 10.dp)
            Text("D Gallery", style = gradientText.copy(fontSize = 28.sp))
            Text("Versione ${Updater.currentVersion(context)}", style = Type.small)
            Gap(h = 20.dp)
            val photos = hub.all.count { !it.video }
            val total = remember(hub.all) { hub.all.sumOf { it.size } }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("$photos", "foto", Modifier.weight(1f))
                Stat("${hub.all.size - photos}", "video", Modifier.weight(1f))
                Stat(MediaStoreRepo.bytes(total), "spazio", Modifier.weight(1f))
            }
            Gap(h = 18.dp)
            UpdateRow(hub)
            Gap(h = 22.dp)
            Text("LA FAMIGLIA D", style = Type.label, modifier = Modifier.fillMaxWidth())
            Gap(h = 10.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Family("D Music", Palette.coral, Modifier.weight(1f)) { openUrl("https://github.com/carellice/d-music") }
                Family("D Note", Palette.cyan, Modifier.weight(1f)) { openUrl("https://github.com/carellice/d-note") }
                Family("D Home", Palette.violet, Modifier.weight(1f)) { openUrl("https://github.com/carellice/hommaterial") }
            }
            Gap(h = 14.dp)
            Text(
                "Codice sorgente su GitHub", style = Type.small.copy(color = Palette.cyan, fontWeight = FontWeight.Bold),
                modifier = Modifier.clip(CircleShape).clickable { openUrl("https://github.com/carellice/d-gallery") }.padding(10.dp),
            )
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(Palette.raised).padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = Type.title.copy(fontSize = 19.sp), maxLines = 1)
        Text(label, style = Type.small)
    }
}

@Composable
private fun Family(name: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(CircleShape).background(color.copy(alpha = 0.14f)).border(1.dp, color.copy(alpha = 0.4f), CircleShape)
            .bouncy(0.92f, onClick = onClick).padding(vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) { Text(name, style = Type.small.copy(color = Palette.text, fontWeight = FontWeight.Bold)) }
}

@Composable
private fun UpdateRow(hub: Hub) {
    val u = hub.update
    val (label, action) = when (u) {
        UpdateState.Idle -> "Controlla aggiornamenti" to { hub.checkUpdate(silent = false) }
        UpdateState.Checking -> "Controllo in corso…" to {}
        UpdateState.UpToDate -> "Sei all'ultima versione" to { hub.checkUpdate(silent = false) }
        is UpdateState.Available -> "Scarica la versione ${u.release.version}" to { hub.downloadUpdate(u.release) }
        is UpdateState.Downloading -> "Download ${(u.progress * 100).toInt()}%" to {}
        is UpdateState.Ready -> "Installa la versione ${u.release.version}" to { hub.installUpdate(u.file) }
    }
    val progress = (u as? UpdateState.Downloading)?.progress ?: 0f
    val shape = RoundedCornerShape(20.dp)
    Box(Modifier.fillMaxWidth().height(54.dp).clip(shape).background(Palette.raised).border(1.dp, Palette.line, shape).bouncy(0.97f, onClick = action)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(Palette.brand))
        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (u is UpdateState.UpToDate) Icons.Rounded.CheckCircle else Icons.Rounded.SystemUpdate, null, tint = Palette.cyan, modifier = Modifier.size(20.dp))
            Gap(w = 12.dp)
            Text(label, style = Type.name.copy(fontSize = 15.sp))
        }
    }
}
