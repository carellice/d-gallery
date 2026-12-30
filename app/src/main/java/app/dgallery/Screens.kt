package app.dgallery

import android.content.ActivityNotFoundException
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private val sections = listOf("Galleria" to Icons.Rounded.PhotoLibrary, "Album" to Icons.Rounded.CollectionsBookmark,
    "Preferiti" to Icons.Rounded.Favorite)

internal fun count(n: Int, one: String, many: String) = "$n " + if (n == 1) one else many

@Composable
fun Library(h: Hub, request: () -> Unit) {
    val holder = rememberSaveableStateHolder()
    val selecting = h.selection.isNotEmpty()
    BoxWithConstraints(Modifier.fillMaxSize()
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        val wide = maxWidth >= 740.dp && maxHeight >= 430.dp
        Row {
            if (wide) Sidebar(h, selecting)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Header(h)
                if (h.partial && !selecting && !h.searching) {
                    Row(Modifier.press(.97f, onClick = request).padding(horizontal = 20.dp).padding(bottom = 10.dp)
                        .fillMaxWidth().card(18.dp).padding(14.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AddPhotoAlternate, null, Modifier.size(20.dp), DF.Primary)
                        Text("Accesso limitato · Scegli altri elementi", Modifier.padding(start = 10.dp), DF.Text, style = type.titleSmall)
                    }
                }
                AnimatedContent(h.route, Modifier.weight(1f).fillMaxWidth(), label = "Sezione",
                    transitionSpec = {
                        val dir = if (targetState.folder != null || targetState.tab > initialState.tab) 1 else -1
                        (slideInHorizontally(tween(460, easing = Motion.Reveal)) { dir * it / 12 } + fadeIn(tween(300, 60))) togetherWith
                            (slideOutHorizontally(tween(300)) { -dir * it / 12 } + fadeOut(tween(160)))
                    }) { route ->
                    CompositionLocalProvider(LocalFloating provides (!wide || selecting)) {
                        holder.SaveableStateProvider("${route.tab}/${route.folder}") {
                            when {
                                !h.loaded -> Skeleton()
                                h.failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    GoldButton("Riprova a leggere la galleria", icon = Icons.Rounded.Refresh) { h.reload() }
                                }
                                route == Route(1) -> Folders(h)
                                route.folder == PLACES -> PlacesPage(h)
                                route.folder == VAULT -> ProtectedPage(h, route)
                                route.folder == CLEANUP -> CleanupPage(h)
                                route.folder == PEOPLE -> PeoplePage(h)
                                else -> Timeline(h, route)
                            }
                        }
                    }
                }
            }
        }
        val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        if (selecting || !wide && !typing) {
            // Sfuma i contenuti che scorrono dietro la barra.
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(130.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, DF.Bg.copy(.92f)))))
            val shape = RoundedCornerShape(28.dp)
            Box(Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                .padding(horizontal = 20.dp, vertical = 12.dp).widthIn(max = 420.dp).fillMaxWidth().height(68.dp)
                .clip(shape).background(Brush.verticalGradient(listOf(DF.SurfaceHigh, DF.BgElevated)))
                .border(1.dp, DF.Line, shape)) {
                AnimatedContent(selecting, label = "Barra fluttuante") { if (it) Actions(h) else BottomNav(h) }
            }
        }
    }
}

@Composable
private fun bottomInset() = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
@Composable
internal fun gridBottom() = bottomInset() + if (LocalFloating.current) 104.dp else 24.dp
private val LocalFloating = staticCompositionLocalOf { false }

@Composable
private fun Skeleton() {
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.padding(6.dp, 14.dp).size(150.dp, 26.dp).clip(RoundedCornerShape(10.dp)).shimmer())
        repeat(4) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(3) { Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(14.dp)).shimmer()) }
            }
        }
    }
}

@Composable
private fun Header(h: Hub) {
    val folder = h.folder(h.route.folder)
    val bin = h.route.folder == TRASH
    val group = h.groups.find { it.album.id == h.route.folder }
    val vault = h.route.folder == VAULT
    val title = folder?.name ?: sections[h.route.tab].first
    val detail = when {
        !h.loaded -> ""
        vault && h.protection.items == null -> "Chiusa"
        h.route.folder == CLEANUP -> count(h.similar.size, "gruppo di foto simili", "gruppi di foto simili")
        h.route.folder == PLACES -> count(h.places.size, "posto", "posti")
        h.route.folder == PEOPLE -> h.groups.partition { it.subject.animal }.let { (animals, people) ->
            listOfNotNull(count(people.size, "persona", "persone").takeIf { people.isNotEmpty() }, count(animals.size, "animale", "animali").takeIf { animals.isNotEmpty() })
        }.joinToString(" · ").ifEmpty { "Nessuno, per ora" }
        folder != null -> count(folder.items.size, "elemento", "elementi")
        h.route.tab == 1 -> count(h.albums.size, "cartella", "cartelle")
        h.route.tab == 2 -> remember(h.all, h.favorites) { count(h.all.count(h::isFavorite), "elemento", "elementi") }
        else -> count(h.gallery.size, "elemento", "elementi") + (Backup.progress?.let { " · backup $it" } ?: if (h.server.paused) " · backup in pausa" else "")
    }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp).heightIn(min = 84.dp),
        verticalAlignment = Alignment.CenterVertically) {
        when {
            h.selection.isNotEmpty() -> {
                Tool(Icons.Rounded.Close, "Annulla") { h.selection = emptySet() }
                Text(count(h.selection.size, "selezionato", "selezionati"), Modifier.padding(start = 12.dp),
                    DF.Text, style = type.headlineSmall)
            }
            h.searching -> {
                val focus = remember { FocusRequester() }
                Tool(Icons.AutoMirrored.Rounded.ArrowBack, "Indietro") { h.back() }
                val shape = RoundedCornerShape(16.dp)
                Row(Modifier.weight(1f).padding(horizontal = 8.dp).height(52.dp).clip(shape).background(DF.Bg)
                    .border(1.dp, DF.Primary, shape).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(h.query, { h.query = it }, Modifier.weight(1f).focusRequester(focus),
                        singleLine = true, textStyle = type.bodyLarge.copy(color = DF.Text),
                        cursorBrush = SolidColor(DF.Primary), decorationBox = { field ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (h.query.isBlank()) Text(if (h.route == Route(1)) "Cerca album" else if (h.route.folder == PLACES) "Cerca luogo" else if (h.route.folder == PEOPLE) "Cerca per nome" else "Testo, album, luogo o mese",
                                    color = DF.Muted, style = type.bodyLarge)
                                field()
                            }
                        })
                    if (h.query.isNotEmpty()) Box(Modifier.size(48.dp).press { h.query = "" }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Close, "Cancella", Modifier.size(20.dp), DF.Muted)
                    }
                }
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
            else -> {
                if (h.route.folder != null) Tool(Icons.AutoMirrored.Rounded.ArrowBack, "Album") { h.back() }
                Column(Modifier.weight(1f).padding(start = if (folder != null) 12.dp else 0.dp, end = 8.dp)) {
                    if (h.route.folder == PEOPLE) FitText(title, type.headlineMedium, DF.Text)
                    else if (folder != null) Text(title, color = DF.Text, style = type.headlineMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    else Headline(title, title, type.displaySmall)
                    Text(detail, Modifier.padding(top = 2.dp), DF.Muted, style = type.bodyMedium, maxLines = 1)
                }
                if (group != null) Tool(Icons.Rounded.Edit, "Cambia nome", DF.Primary) { h.naming = group.subject }
                if (bin && h.trash.isNotEmpty()) {
                    Tool(Icons.Rounded.DeleteForever, "Svuota cestino", DF.Error) { h.erase(h.trash) }
                }
                if (h.route != Route(1) && h.route.folder != PLACES && h.route.folder != PEOPLE && h.route.folder != CLEANUP && !bin && !vault && h.all.isNotEmpty()) {
                    Tool(Icons.Rounded.Slideshow, "Presentazione", DF.Primary) {
                        val items = when {
                            h.route.folder != null -> folder?.items.orEmpty()
                            h.route.tab == 2 -> h.all.filter(h::isFavorite)
                            else -> h.gallery
                        }
                        if (items.isEmpty()) h.toast = "Nessun elemento da mostrare"
                        else h.slides = Slides(title, items)
                    }
                }
                if (vault && h.protection.items == null) return@Row
                if (vault) Tool(Icons.Rounded.Lock, "Chiudi a chiave", DF.Primary) { h.protection.lock() }
                if (h.route.folder != CLEANUP) Tool(Icons.Rounded.Search, "Cerca") { h.searching = true }
                Tool(Icons.Rounded.Tune, "Opzioni") { if (vault) h.protection.options = true else h.infoOpen = true }
            }
        }
    }
}

@Composable
private fun Sidebar(h: Hub, selecting: Boolean) {
    val shape = RoundedCornerShape(28.dp)
    Column(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 14.dp + bottomInset()).width(224.dp).fillMaxHeight()
        .clip(shape).background(Brush.verticalGradient(listOf(DF.SurfaceHigh, DF.BgElevated))).border(1.dp, DF.Line, shape)
        .verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(Modifier.padding(6.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo(38.dp)
            Text("D Gallery", Modifier.padding(start = 12.dp), DF.Text, style = type.titleLarge)
        }
        Spacer(Modifier.height(10.dp))
        @Composable fun Entry(active: Boolean, run: () -> Unit, content: @Composable RowScope.(Color) -> Unit) {
            val fill by animateFloatAsState(if (active) 1f else 0f, tween(260), label = "Sfondo")
            val tint by animateColorAsState(if (active) DF.OnPrimary else DF.Muted, tween(260), label = "Testo")
            Row(Modifier.padding(vertical = 2.dp).semantics { selected = active }.press(.97f, !selecting, Role.Tab, onClick = run)
                .fillMaxWidth().height(52.dp).clip(RoundedCornerShape(18.dp)).background(gold, alpha = fill)
                .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) { content(tint) }
        }
        sections.forEachIndexed { i, (name, icon) ->
            Entry(h.route == Route(i), { h.navigate(Route(i)) }) { tint ->
                Icon(icon, null, Modifier.padding(horizontal = 4.dp).size(24.dp), tint)
                Text(name, Modifier.padding(start = 10.dp), tint, style = type.labelLarge)
            }
        }
        Text("Album", Modifier.padding(start = 10.dp, top = 20.dp, bottom = 6.dp), DF.Text, style = type.titleMedium)
        if (h.hasTrash) Entry(h.route.folder == TRASH, { h.navigate(Route(1, TRASH)) }) { tint ->
            Icon(Icons.Rounded.DeleteOutline, null, Modifier.padding(horizontal = 4.dp).size(24.dp), tint)
            Text("Cestino", Modifier.padding(start = 10.dp), tint, style = type.labelLarge)
        }
        if (h.screenshots.isNotEmpty()) Entry(h.route.folder == SCREENSHOTS, { h.navigate(Route(1, SCREENSHOTS)) }) { tint ->
            Icon(Icons.Rounded.Screenshot, null, Modifier.padding(horizontal = 4.dp).size(24.dp), tint)
            Text("Screenshot", Modifier.padding(start = 10.dp), tint, style = type.labelLarge)
        }
        if (h.gallery.isNotEmpty()) Entry(h.route.folder == CLEANUP, { h.navigate(Route(1, CLEANUP)) }) { tint ->
            Icon(Icons.Rounded.CleaningServices, null, Modifier.padding(horizontal = 4.dp).size(24.dp), tint)
            Text("Pulizia", Modifier.padding(start = 10.dp), tint, style = type.labelLarge)
        }
        if (h.places.isNotEmpty()) Entry(h.route.folder == PLACES, { h.navigate(Route(1, PLACES)) }) { tint ->
            Icon(Icons.Rounded.Place, null, Modifier.padding(horizontal = 4.dp).size(24.dp), tint)
            Text("Luoghi", Modifier.padding(start = 10.dp), tint, style = type.labelLarge)
        }
        if (h.groups.isNotEmpty()) Entry(h.route.folder == PEOPLE, { h.navigate(Route(1, PEOPLE)) }) { tint ->
            Icon(Icons.Rounded.Face, null, Modifier.padding(horizontal = 4.dp).size(24.dp), tint)
            Text("Persone e animali", Modifier.padding(start = 10.dp), tint, style = type.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (h.protection.active) Entry(h.route.folder == VAULT, { h.navigate(Route(1, VAULT)) }) { tint ->
            Icon(Icons.Rounded.Lock, null, Modifier.padding(horizontal = 4.dp).size(24.dp), tint)
            Text("Protetta", Modifier.padding(start = 10.dp), tint, style = type.labelLarge)
        }
        h.albums.take(10).forEach { a ->
            Entry(h.route.folder == a.id, { h.navigate(Route(1, a.id)) }) { tint ->
                Picture(a.items.first(), Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)))
                Text(a.name, Modifier.weight(1f).padding(start = 10.dp), tint, style = type.labelLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** L'indicatore dorato si allunga come una goccia: il bordo verso cui va arriva prima. */
@Composable
private fun BottomNav(h: Hub) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(6.dp)) {
        val slot = maxWidth / sections.size
        val tab = h.route.tab
        val memory = remember { intArrayOf(tab) }
        val forward = remember(tab) { (tab > memory[0]).also { memory[0] = tab } }
        val fast = tween<Dp>(260, easing = Motion.Reveal)
        val slow = tween<Dp>(620, easing = Motion.Reveal)
        val left by animateDpAsState(slot * tab, if (forward) slow else fast, label = "Sinistra")
        val right by animateDpAsState(slot * (tab + 1), if (forward) fast else slow, label = "Destra")
        Box(Modifier.offset(x = left).width((right - left).coerceAtLeast(0.dp)).fillMaxHeight()
            .clip(RoundedCornerShape(22.dp)).background(gold))
        Row(Modifier.fillMaxSize()) {
            sections.forEachIndexed { i, (name, icon) ->
                val active = i == tab
                val bounce = remember { Animatable(1f) }
                val tilt = remember { Animatable(0f) }
                LaunchedEffect(active) {
                    if (active) {
                        launch { bounce.snapTo(.6f); bounce.animateTo(1f, spring(.35f, 500f)) }
                        launch { tilt.snapTo(-14f); tilt.animateTo(0f, spring(.3f, 300f)) }
                    }
                }
                val tint by animateColorAsState(if (active) DF.OnPrimary else DF.Muted, tween(260), label = "Testo")
                Column(Modifier.weight(1f).fillMaxHeight().semantics { selected = active }
                    .press(.94f, role = Role.Tab) { h.navigate(Route(i)) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(icon, null, Modifier.size(24.dp).graphicsLayer {
                        scaleX = bounce.value; scaleY = bounce.value; rotationZ = tilt.value
                    }, tint)
                    FitText(name, type.labelSmall, tint)
                }
            }
        }
    }
}

@Composable
private fun Actions(h: Hub) {
    Row(Modifier.fillMaxSize().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (h.route.folder == TRASH) {
            TrashActions(h) { h.selected() }
            return@Row
        }
        if (h.route.folder == VAULT) {
            ProtectedActions(h) { h.selected() }
            return@Row
        }
        Action(Icons.Rounded.Share, "Condividi", Modifier.weight(1f)) { h.share(h.selected()) }
        val fav = h.selection.isNotEmpty() && h.favorites.containsAll(h.selection)
        Action(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Preferiti", Modifier.weight(1f), DF.Primary) {
            h.toggleFavorite(h.selected())
            h.selection = emptySet()
        }
        if (h.selected().any { it.remote }) Action(Icons.Rounded.Download, "Scarica", Modifier.weight(1f)) { h.download(h.selected()) }
        if (h.protection.active) Action(Icons.Rounded.Lock, "Proteggi", Modifier.weight(1f)) { h.protection.ask(h.selected()) }
        Action(Icons.Rounded.DeleteOutline, "Elimina", Modifier.weight(1f), DF.Error) { h.remove(h.selected()) }
    }
}

/** Nel cestino si può solo riprendere o eliminare per sempre. Android chiede conferma per entrambe. */
@Composable
internal fun RowScope.TrashActions(h: Hub, items: () -> List<Media>) {
    Action(Icons.Rounded.RestoreFromTrash, "Ripristina", Modifier.weight(1f), DF.Primary) { h.restore(items()) }
    Action(Icons.Rounded.DeleteForever, "Elimina per sempre", Modifier.weight(1f), DF.Error) { h.erase(items()) }
}

/** Il nome di una persona o di un animale: scritto, o preso da un contatto del telefono. */
@Composable
fun NameDialog(h: Hub, subject: Subject) {
    var name by remember(subject.id) { mutableStateOf(subject.name) }
    val context = LocalContext.current
    // La rubrica del telefono dà accesso al solo contatto toccato: non serve il permesso di leggerli tutti.
    val contact = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val picked = try {
            context.contentResolver.query(uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: SecurityException) { null }
        if (picked.isNullOrBlank()) h.toast = "Questo contatto non ha un nome" else name = picked
    }
    val focus = remember { FocusRequester() }
    androidx.compose.ui.window.Dialog({ h.naming = null }) {
        Column(Modifier.widthIn(max = 420.dp).card().padding(22.dp)) {
            Text(if (subject.animal) "Come si chiama questo animale?" else "Chi è?", color = DF.Text, style = type.headlineSmall)
            val shape = RoundedCornerShape(16.dp)
            BasicTextField(name, { name = it }, Modifier.padding(top = 16.dp).fillMaxWidth().height(52.dp).clip(shape).background(DF.Bg)
                .border(1.dp, DF.Primary, shape).focusRequester(focus), singleLine = true, textStyle = type.bodyLarge.copy(color = DF.Text),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions { h.rename(subject, name) },
                cursorBrush = SolidColor(DF.Primary), decorationBox = { field ->
                    Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                        if (name.isEmpty()) Text("Nome", color = DF.Muted, style = type.bodyLarge)
                        field()
                    }
                })
            Text("Due gruppi con lo stesso nome diventano uno solo.", Modifier.padding(top = 10.dp), DF.Muted, style = type.bodySmall)
            if (!subject.animal) GoldButton("Scegli dai contatti", Modifier.padding(top = 14.dp).fillMaxWidth(), Icons.Rounded.Contacts, filled = false) {
                try { contact.launch(null) } catch (_: ActivityNotFoundException) { h.toast = "Su questo telefono non c’è una rubrica" }
            }
            Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GoldButton("Annulla", Modifier.weight(1f), filled = false) { h.naming = null }
                GoldButton("Salva", Modifier.weight(1f)) { h.rename(subject, name) }
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
