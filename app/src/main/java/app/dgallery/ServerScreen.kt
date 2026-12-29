package app.dgallery

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Il backup nelle opzioni: a che punto è, cosa salva, quanto spazio si può liberare. */
@Composable
internal fun ServerCard(h: Hub, allowBackup: () -> Unit) {
    val server = h.server
    val config = server.config
    Column(Modifier.padding(top = 14.dp).card()) {
        if (config == null) {
            OptionRow(Icons.Rounded.CloudUpload, "Backup sul tuo NAS", "Salva foto e video sul server D Gallery di casa, poi libera spazio sul telefono: restano visibili qui.") {
                h.infoOpen = false
                h.serverOpen = true
            }
            return@Column
        }
        val context = LocalContext.current
        val progress = Backup.progress
        val todo = h.unsaved
        val blocked = !Access.originals(context)
        OptionRow(if (server.problem != null || blocked || server.paused) Icons.Rounded.CloudOff else if (todo == 0) Icons.Rounded.CloudDone else Icons.Rounded.CloudUpload, "Backup", when {
            progress != null -> "Salvo $progress" + if (progress.part > 0) " · ${(progress.part * 100).toInt()}%" else ""
            blocked -> "Serve un permesso per copiare le foto con il luogo in cui sono state scattate. Tocca per darlo."
            server.paused -> "In pausa" + (if (todo > 0) ", " + count(todo, "elemento da salvare", "elementi da salvare") else "") + ". Tocca per riprendere."
            server.problem != null -> "${server.problem}. Tocca per riprovare."
            todo == 0 -> "Tutto al sicuro sul NAS"
            else -> count(todo, "elemento da salvare", "elementi da salvare") + if (Backup.waiting(context)) ", appena c’è il Wi-Fi" else ". Tocca per farlo ora."
        }) { if (blocked) allowBackup() else h.backUp() }
        progress?.let { p ->
            LinearProgressIndicator({ (p.done + p.part) / p.total }, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).height(4.dp))
        }
        if (!blocked) {
            Divider()
            if (server.paused) OptionRow(Icons.Rounded.PlayArrow, "Riprendi il backup", "Le nuove foto e i nuovi video restano solo sul telefono") { h.backUp() }
            else OptionRow(Icons.Rounded.Pause, "Metti in pausa il backup", "Si ferma finché non lo riprendi") { h.pauseBackup() }
        }
        Divider()
        val free = h.freeable
        OptionRow(Icons.Rounded.CleaningServices, "Libera spazio sul telefono",
            if (free.isEmpty()) "Qui trovi quanto puoi liberare dopo il backup"
            else "${MediaStoreRepo.bytes(free.sumOf { it.size })} già al sicuro sul NAS, " + count(free.size, "elemento", "elementi"),
            if (free.isEmpty()) null else ({
                h.infoOpen = false
                h.question = Question("Liberare ${MediaStoreRepo.bytes(free.sumOf { it.size })}?",
                    "Tolgo dal telefono ${count(free.size, "elemento", "elementi")} che il NAS conferma di avere. Li vedrai ancora qui, dal server, quando è raggiungibile. Android ti chiederà conferma.",
                    listOf(Choice("Libera spazio") { h.free(free) }))
            }))
        Divider()
        OptionRow(Icons.Rounded.Folder, "Cartelle da salvare", folderNames(h)) { h.infoOpen = false; h.serverOpen = true }
        Divider()
        OptionRow(Icons.Rounded.SignalCellularAlt, "Anche con i dati mobili: " + if (server.mobile) "sì" else "no",
            if (server.mobile) "Tocca per usare solo il Wi-Fi" else "Il backup aspetta il Wi-Fi") {
            server.allowMobile(!server.mobile)
            Backup.schedule(context)
        }
        Divider()
        OptionRow(Icons.Rounded.Dns, "Scollega il server", config.username + " · " + config.url + if (server.free > 0) " · ${MediaStoreRepo.bytes(server.free)} liberi" else "") { h.infoOpen = false; h.disconnect() }
    }
}

private fun folderNames(h: Hub): String = if (h.server.everything) "Tutte, anche quelle nuove" else
    (listOf("Camera") + h.all.map { it.bucket }.distinct().filter { it.lowercase() in h.server.folders }).distinctBy { it.lowercase() }.joinToString(", ")

/** Collega il server; quando è collegato, le cartelle da salvare. */
@Composable
internal fun ServerSheet(h: Hub, allowBackup: () -> Unit) {
    Sheet({ h.serverOpen = false }) {
        if (h.server.config == null) Connect(h) else FolderChoice(h, allowBackup)
    }
}

@Composable
private fun Connect(h: Hub) {
    val server = h.server
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(server.lastUrl) }
    var user by remember { mutableStateOf(server.lastUsername) }
    var password by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var create by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Text("Il tuo NAS", color = DF.Text, style = type.headlineMedium)
    Text("Scrivi l’indirizzo con cui apri D Gallery nel browser, e l’account che usi lì.",
        Modifier.padding(top = 8.dp, bottom = 16.dp), DF.Muted, style = type.bodyMedium)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Ho un account", !create, Modifier.weight(1f)) { create = false }
            Chip("Creane uno", create, Modifier.weight(1f)) { create = true }
        }
        Field(url, "Indirizzo, es. casaos.tuonome.ts.net", KeyboardType.Uri) { url = it }
        if (url.trim().startsWith("http://", ignoreCase = true))
            Text("Senza HTTPS la password e le foto passano in chiaro: usalo solo in casa.", color = DF.Primary, style = type.bodySmall)
        Field(user, "Nome utente", KeyboardType.Ascii) { user = it }
        Field(password, "Password", KeyboardType.Password, last = !create) { password = it }
        if (create) Field(invite, "Codice di invito", KeyboardType.Ascii, last = true) { invite = it }
        error?.let { Text(it, color = DF.Error, style = type.bodyMedium) }
        val ready = !busy && url.isNotBlank() && user.isNotBlank() && password.isNotEmpty() && (!create || invite.isNotBlank())
        GoldButton(if (busy) "Collego…" else if (create) "Crea account e collega" else "Collega", Modifier.fillMaxWidth(), enabled = ready) {
            busy = true
            error = null
            scope.launch {
                try {
                    server.connect(url, user, password, if (create) invite else null)
                    h.navigate(Route())
                    h.reload()
                } catch (e: ServerException) { error = e.message }
                catch (_: IllegalArgumentException) { error = "Indirizzo non valido" }
                catch (_: java.net.MalformedURLException) { error = "Indirizzo non valido" }
                busy = false
            }
        }
    }
}

@Composable
private fun FolderChoice(h: Hub, allowBackup: () -> Unit) {
    val server = h.server
    var chosen by remember { mutableStateOf(server.folders) }
    var everything by remember { mutableStateOf(server.everything) }
    val local = remember(h.all) { h.all.filter { !it.remote }.groupBy { it.bucket.lowercase() }.values.sortedWith(compareByDescending<List<Media>> { it[0].bucket.equals("Camera", true) }.thenByDescending { it.size }) }
    Text("Cosa salvare", color = DF.Text, style = type.headlineMedium)
    Text("Le foto e i video di queste cartelle vanno sul NAS da soli, quando c’è il Wi-Fi. La fotocamera c’è sempre.",
        Modifier.padding(top = 8.dp, bottom = 16.dp), DF.Muted, style = type.bodyMedium)
    if (h.partial) Text("Hai dato accesso solo ad alcune foto: il backup vede solo quelle. Puoi cambiarlo da Permessi di accesso.",
        Modifier.padding(bottom = 16.dp), DF.Primary, style = type.bodyMedium)
    Column(Modifier.card()) {
        Row(Modifier.semantics { stateDescription = if (everything) "Attivo" else "Non attivo" }
            .press(.97f, role = Role.Checkbox) { everything = !everything }
            .fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(44.dp).padding(10.dp), DF.Primary)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text("Tutte le cartelle", color = DF.Text, style = type.titleSmall)
                Text("Anche quelle che nasceranno dopo", color = DF.Muted, style = type.bodySmall)
            }
            Check(everything)
        }
        local.forEach { items ->
            Divider()
            val name = items[0].bucket
            val key = name.lowercase()
            val fixed = key == Server.CAMERA
            val on = everything || key in chosen
            Row(Modifier.semantics { contentDescription = name; stateDescription = if (on) "Salvata" else "Non salvata" }
                .press(.97f, !fixed && !everything, Role.Checkbox) { chosen = if (on) chosen - key else chosen + key }
                .fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Picture(items.first(), Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(name, color = DF.Text, style = type.titleSmall)
                    Text(count(items.size, "elemento", "elementi") + " · " + MediaStoreRepo.bytes(items.sumOf { it.size }), color = DF.Muted, style = type.bodySmall)
                }
                Check(on)
            }
        }
    }
    GoldButton("Salva e avvia il backup", Modifier.padding(top = 18.dp).fillMaxWidth(), Icons.Rounded.CloudUpload) {
        server.chooseFolders(chosen, everything)
        h.serverOpen = false
        allowBackup()
    }
}

@Composable
private fun Check(on: Boolean) = Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, Modifier.size(26.dp), if (on) DF.Primary else DF.Muted)

@Composable
internal fun Field(value: String, hint: String, keyboard: KeyboardType, last: Boolean = false, done: () -> Unit = {}, change: (String) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    BasicTextField(value, change, Modifier.fillMaxWidth().height(52.dp).clip(shape).background(DF.Bg).border(1.dp, DF.LineStrong, shape)
        .semantics { contentDescription = hint }, singleLine = true, textStyle = type.bodyLarge.copy(color = DF.Text),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { defaultKeyboardAction(ImeAction.Done); done() }), cursorBrush = SolidColor(DF.Primary),
        visualTransformation = if (keyboard == KeyboardType.Password || keyboard == KeyboardType.NumberPassword) PasswordVisualTransformation() else VisualTransformation.None,
        decorationBox = { field ->
            Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, color = DF.Muted, style = type.bodyLarge, maxLines = 1)
                field()
            }
        })
}
