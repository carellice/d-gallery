package app.dgallery

import android.app.Activity
import android.content.Context
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil3.SingletonImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val VAULT = "protetta"

/** La sezione protetta come la vede la galleria: aperta solo mentre la si guarda. */
class Protection(private val context: Context, private val h: Hub, internal val scope: CoroutineScope) {
    private val nas = NasSafe(context, h.server)
    private val phone = PhoneSafe.get(context)
    private val bodies = listOf(nas, phone).associateWith { Body(context, if (it === nas) "nas" else "telefono") }
    private var chosen by mutableStateOf<Safe?>(null)

    /** Con il NAS le foto protette vanno là. Due solo se prima se n'era attivata una sul telefono. */
    val safes: List<Safe> get() = if (h.server.config == null) listOf(phone) else if (phone.set) listOf(nas, phone) else listOf(nas)
    val safe: Safe get() = chosen?.takeIf { it in safes } ?: safes.firstOrNull { it.set } ?: safes.first()
    val active get() = safes.any { it.set }
    /** Il server collegato è di una versione che non ha la sezione protetta. */
    val outdated get() = safe === nas && h.server.vault == null
    val local get() = safe === phone
    /** L'impronta o il volto aprono questa sezione, su questo telefono. */
    val body: Body get() = bodies.getValue(safe)

    /** Quello che c'è dentro; null quando è chiusa. */
    var items by mutableStateOf<List<Media>?>(null)
        private set
    /** Elementi della galleria da mettere al sicuro appena si entra. */
    var asking by mutableStateOf<List<Media>?>(null)
    /** Fatti e totali, durante un lavoro. */
    var step by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    var options by mutableStateOf(false)
    var destroying by mutableStateOf(false)
    private var jobs = 0

    fun choose(next: Safe) { lock(); chosen = next }

    /** Apre e mostra. */
    suspend fun enter(open: suspend Safe.() -> Unit) {
        val s = safe
        s.open()
        val inside = s.items()
        // Se nel frattempo si è usciti dalla pagina, si richiude.
        if (h.route.folder == VAULT && h.visible) items = inside else s.close()
    }

    suspend fun useBody(activity: Activity, s: Safe) {
        val body = bodies.getValue(s)
        val secret = body.read(activity)
        try { s.open(secret) } catch (e: ServerException) { if (e.status == 403) body.forget(); throw e }
    }

    suspend fun addBody(activity: Activity) { body.keep(activity, safe.secret()) }
    suspend fun removeBody() { body.forget(); safe.forgetSecret() }

    /** Da qui in poi non si vede e non si legge più niente. Un lavoro già partito finisce, a porte chiuse. */
    fun lock() {
        options = false
        if (step == null) asking = null
        if (items == null) return
        val s = safe
        items = null
        if (h.viewer?.items?.any { it.protected } == true) h.viewer = null
        h.selection = emptySet()
        SingletonImageLoader.get(context).memoryCache?.clear()
        scope.launch { if (jobs == 0) s.close() }
    }

    /** Prima di scollegare il server: il suo permesso di aprire con l'impronta non serve più. */
    suspend fun leave() {
        lock()
        bodies.getValue(nas).run { if (ready) forget() }
        runCatching { nas.forgetSecret() }
        chosen = null
    }

    /** La sezione può chiudersi da sola sul server, o cambiare da un altro dispositivo. Chiederlo la tiene aperta mentre la si guarda. */
    suspend fun refresh() {
        if (items == null || safe !== nas || jobs > 0) return
        try {
            val now = nas.items()
            if (items != null) items = now
        } catch (e: ServerException) { if (e.status == 423 || e.status == 404) lock() }
    }

    fun ask(list: List<Media>) {
        val target = safes.first()
        if (target.set) { chosen = target; asking = list; return }
        h.viewer = null
        h.navigate(Route(1, VAULT))
        chosen = target
        h.toast = "Prima attiva la sezione protetta"
    }

    /** Mette al sicuro [asking]. Quello che è già dentro resta dentro anche se il lavoro si interrompe. */
    suspend fun protect(open: suspend Safe.() -> Unit) {
        val list = asking ?: return
        val s = safe
        if (!Access.originals(context) && list.any { !it.remote }) throw VaultException("Manca il permesso di leggere le foto con il loro luogo: concedilo da Permessi di accesso")
        s.open()
        val inside = HashSet<String>()
        jobs++
        step = 0 to list.size
        var trouble: Exception? = null
        try {
            withContext(NonCancellable) {
                try { s.add(list, inside) { step = it to list.size } } catch (e: Exception) { trouble = e }
                step = null
                asking = null
                if (inside.isNotEmpty()) h.hide(inside, count(inside.size, "elemento protetto", "elementi protetti"))
            }
        } finally {
            step = null
            jobs--
            if (items == null) s.close()
        }
        val lost = list.size - inside.size
        h.toast = trouble?.let(::tell) ?: if (inside.isEmpty()) "Non si riesce a leggere questi file: restano in galleria" else return
        if (lost > 0) h.reload()
    }

    private fun work(run: suspend Safe.() -> Unit, done: String) {
        val s = safe
        jobs++
        h.viewer = null
        h.selection = emptySet()
        scope.launch {
            h.toast = try { s.run(); done } catch (e: Exception) { tell(e) }
            jobs--
            if (items == null) s.close() else runCatching { s.items() }.onSuccess { if (items != null) items = it }
            runCatching { h.server.sync() }
            h.reload()
        }
    }

    fun restore(list: List<Media>) = work({ restore(list) }, if (list.size == 1) "Tornato in galleria" else "Tornati in galleria")

    fun erase(list: List<Media>) {
        h.question = Question("Eliminare per sempre?", "Elementi selezionati: ${list.size}. Qui non c’è un cestino: questa operazione è irreversibile.",
            listOf(Choice("Elimina per sempre", true) { work({ erase(list) }, "Eliminato per sempre") }))
    }

    suspend fun destroy(password: String) {
        val s = safe
        s.destroy(password)
        bodies.getValue(s).run { if (ready) forget() }
        lock()
        destroying = false
        h.toast = "Sezione protetta eliminata"
    }

    companion object {
        /** Cosa dire di un errore; vuoto se è stata una rinuncia. */
        fun tell(e: Exception): String = when (e) {
            is kotlinx.coroutines.CancellationException -> throw e
            is ServerException, is VaultException -> e.message.orEmpty()
            is java.io.IOException -> "Spazio insufficiente sul telefono"
            else -> "Operazione non riuscita"
        }
    }
}

/** Niente schermate, registrazioni o anteprima tra le app recenti quando c'è di mezzo la sezione protetta. */
@Composable
fun Discreet(on: Boolean) {
    val window = LocalActivity.current!!.window
    DisposableEffect(on) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

@Composable
fun ProtectedPage(h: Hub, route: Route) {
    val p = h.protection
    Column(Modifier.fillMaxSize()) {
        if (p.safes.size > 1) Row(Modifier.padding(horizontal = 20.dp).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            p.safes.forEach { s -> Chip(s.name, s === p.safe, Modifier.weight(1f)) { if (s !== p.safe) p.choose(s) } }
        }
        if (p.items != null) {
            if (h.leftovers.isNotEmpty()) Row(Modifier.press(.97f) { h.askLeftovers() }.padding(horizontal = 20.dp).padding(bottom = 10.dp)
                .fillMaxWidth().card(18.dp).padding(14.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Warning, null, Modifier.size(20.dp), DF.Primary)
                Text(count(h.leftovers.size, "originale è ancora sul telefono, in chiaro", "originali sono ancora sul telefono, in chiaro"),
                    Modifier.padding(start = 10.dp), DF.Text, style = type.titleSmall)
            }
            Timeline(h, route)
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(24.dp).padding(bottom = gridBottom()),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.reveal(0).size(104.dp).card(28.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Lock, null, Modifier.size(46.dp), DF.Primary)
            }
            Spacer(Modifier.height(22.dp))
            Column(Modifier.widthIn(max = 360.dp), Arrangement.spacedBy(12.dp)) {
                key(p.safe) {
                    if (p.outdated) {
                        Title("Aggiorna il server")
                        Center("Il server D Gallery a cui sei collegato non ha ancora la sezione protetta: arriva con la versione 1.2.0.")
                    } else if (p.safe.set) Unlock(h, "Sezione protetta") { p.enter(it) } else SetUp(h)
                }
            }
        }
    }
}

/** Sopra tutto il resto: si arriva qui sia dalla pagina sia mentre si protegge qualcosa dalla galleria. */
@Composable
fun ProtectedDialogs(h: Hub) {
    val p = h.protection
    p.asking?.let { Protecting(h, it) }
    if (p.options) ProtectedOptions(h)
    if (p.destroying) Destroy(h)
}

@Composable private fun Title(text: String) = Text(text, Modifier.fillMaxWidth(), DF.Text, style = type.headlineSmall, textAlign = TextAlign.Center)
@Composable private fun Center(text: String, color: androidx.compose.ui.graphics.Color = DF.Muted) = Text(text, Modifier.fillMaxWidth(), color, style = type.bodyMedium, textAlign = TextAlign.Center)

/** Un modulo che lavora una volta sola e racconta cosa è andato storto. Il lavoro continua anche se la pagina cambia sotto di lui: è proprio quello che fa aprire la sezione. */
private class Form(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    fun run(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try { work() } catch (e: Exception) { error = Protection.tell(e) } finally { busy = false }
        }
    }
}

@Composable private fun rememberForm(h: Hub) = remember { Form(h.protection.scope) }
@Composable private fun Trouble(form: Form) { if (form.error.isNotEmpty()) Text(form.error, Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, DF.Error, style = type.bodyMedium, textAlign = TextAlign.Center) }

@Composable
private fun Pin(value: String, hint: String, done: (() -> Unit)? = null, change: (String) -> Unit) =
    Field(value, hint, KeyboardType.NumberPassword, done != null, done ?: {}) { change(it.filter(Char::isDigit).take(12)) }

/** Si entra con il PIN, o con l'impronta o il volto. */
@Composable
private fun Unlock(h: Hub, title: String, detail: String? = null, button: String = "Apri", enter: suspend (suspend Safe.() -> Unit) -> Unit) {
    val p = h.protection
    val activity = LocalActivity.current!!
    val form = rememberForm(h)
    var pin by remember { mutableStateOf("") }
    Title(title)
    if (detail != null) Center(detail)
    val submit = {
        val typed = pin
        pin = ""
        if (typed.length >= 6) form.run { enter { open(typed) } }
    }
    Pin(pin, "PIN", submit) { pin = it }
    Trouble(form)
    GoldButton(if (form.busy) "Un momento…" else button, Modifier.fillMaxWidth(), Icons.Rounded.LockOpen, enabled = !form.busy && pin.length >= 6, onClick = submit)
    if (p.body.ready) GoldButton("Usa impronta o volto", Modifier.fillMaxWidth(), Icons.Rounded.Fingerprint, filled = false, enabled = !form.busy) {
        form.run { enter { p.useBody(activity, this) } }
    }
    if (!p.local) Plain(h)
    GoldButton("PIN dimenticato?", Modifier.fillMaxWidth(), filled = false, dense = true) { p.destroying = true }
}

/** Senza HTTPS il PIN e le foto attraversano la rete così come sono. */
@Composable
private fun Plain(h: Hub) {
    if (h.server.config?.url?.startsWith("http://") == true)
        Text("Il server non è in HTTPS: chi controlla la tua rete può leggere il PIN. Meglio collegarsi all’indirizzo sicuro.", Modifier.fillMaxWidth(), DF.Muted, style = type.bodySmall, textAlign = TextAlign.Center)
}

@Composable
private fun NewPin(h: Hub, button: String, save: suspend (String) -> Unit) {
    val form = rememberForm(h)
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    Pin(pin, "Nuovo PIN, da 6 a 12 cifre") { pin = it }
    val submit = { if (pin != again) form.error = "I due PIN non coincidono" else form.run { save(pin) } }
    Pin(again, "Ripeti il PIN", submit) { again = it }
    Trouble(form)
    GoldButton(if (form.busy) "Un momento…" else button, Modifier.fillMaxWidth(), Icons.Rounded.Lock, enabled = !form.busy && pin.length >= 6, onClick = submit)
}

@Composable
private fun SetUp(h: Hub) {
    val p = h.protection
    Title("Sezione protetta")
    Center(if (p.local) "Le foto e i video che metti qui spariscono dalla galleria e restano cifrati su questo telefono. Si aprono solo con il PIN, o con la tua impronta o il tuo volto."
        else "Le foto e i video che metti qui spariscono dalla galleria e vengono cifrati sul tuo NAS. Si aprono solo con il PIN, o con l’impronta e il volto dei dispositivi che scegli tu.")
    Center(if (p.local) "Se dimentichi il PIN, disinstalli l’app o perdi il telefono non c’è modo di recuperarle." else "Se dimentichi il PIN non c’è modo di recuperarle.", DF.Primary)
    if (!p.local) Plain(h)
    NewPin(h, "Attiva la sezione protetta") { pin ->
        p.enter { create(pin) }
        h.toast = "Sezione protetta attiva"
    }
}

@Composable
private fun ProtectedOptions(h: Hub) {
    val p = h.protection
    val activity = LocalActivity.current!!
    val context = LocalContext.current
    val form = rememberForm(h)
    var pin by remember { mutableStateOf(false) }
    Sheet({ p.options = false }, { ToastHost(h, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)) }) {
        Text("Sezione protetta", style = type.headlineMedium)
        Spacer(Modifier.height(16.dp))
        Column(Modifier.card()) {
            if (p.body.ready || remember { Body.can(context) }) {
                OptionRow(Icons.Rounded.Fingerprint, if (p.body.ready) "Togli impronta o volto" else "Apri con impronta o volto",
                    if (p.body.ready) "Attivi su questo telefono" else "Solo su questo telefono, con le impronte e i volti che lo sbloccano. Il PIN continua a valere.") {
                    form.run {
                        val on = p.body.ready
                        if (on) p.removeBody() else p.addBody(activity)
                        h.toast = if (on) "Ora serve sempre il PIN" else "Impronta o volto attivi su questo telefono"
                    }
                }
                Divider()
            }
            OptionRow(Icons.Rounded.Edit, "Cambia PIN", if (p.local) null else "Chiude la sezione su tutti gli altri dispositivi") { pin = true }
            Divider()
            OptionRow(Icons.Rounded.DeleteForever, "Elimina la sezione protetta", "Prima riporta in galleria quello che vuoi tenere") { p.options = false; p.destroying = true }
        }
        Spacer(Modifier.height(12.dp))
        Trouble(form)
    }
    if (pin) Dialog({ pin = false }) {
        Column(Modifier.widthIn(max = 420.dp).card().padding(22.dp), Arrangement.spacedBy(12.dp)) {
            var current by remember { mutableStateOf("") }
            Text("Cambia PIN", color = DF.Text, style = type.headlineSmall)
            Pin(current, "PIN attuale") { current = it }
            NewPin(h, "Cambia PIN") { new ->
                p.safe.changePin(current, new)
                pin = false
                h.toast = "PIN cambiato"
            }
        }
    }
}

/** Sparisce tutto quello che c'è dentro. */
@Composable
private fun Destroy(h: Hub) {
    val p = h.protection
    val form = rememberForm(h)
    var password by remember { mutableStateOf("") }
    Dialog({ p.destroying = false }) {
        Column(Modifier.widthIn(max = 420.dp).card().padding(22.dp), Arrangement.spacedBy(12.dp)) {
            Text("Eliminare la sezione protetta?", color = DF.Text, style = type.headlineSmall)
            Text((if (p.items == null) "Il PIN non si può recuperare: senza, le foto protette non le apre nessuno. Puoi solo ricominciare. " else "") +
                "La sezione e tutto quello che contiene vengono eliminati per sempre" + if (p.local) "." else ", su ogni dispositivo.", color = DF.Muted, style = type.bodyMedium)
            if (p.safe.password) Field(password, "Password del tuo account", KeyboardType.Password, last = true) { password = it }
            Trouble(form)
            GoldButton("Elimina tutto", Modifier.fillMaxWidth(), danger = true, enabled = !form.busy && (password.isNotEmpty() || !p.safe.password)) { form.run { p.destroy(password) } }
            GoldButton("Annulla", Modifier.fillMaxWidth(), filled = false) { p.destroying = false }
        }
    }
}

@Composable
internal fun RowScope.ProtectedActions(h: Hub, items: () -> List<Media>) {
    Action(Icons.Rounded.LockOpen, "Togli da qui", Modifier.weight(1f), DF.Primary) { h.protection.restore(items()) }
    Action(Icons.Rounded.DeleteForever, "Elimina per sempre", Modifier.weight(1f), DF.Error) { h.protection.erase(items()) }
}

/** Elementi della galleria che stanno per entrare: la sezione si apre solo per il tempo che serve. */
@Composable
private fun Protecting(h: Hub, list: List<Media>) {
    val p = h.protection
    Dialog({ if (p.step == null) p.asking = null }) {
        Column(Modifier.widthIn(max = 420.dp).card().verticalScroll(rememberScrollState()).padding(22.dp), Arrangement.spacedBy(12.dp)) {
            val step = p.step
            if (step != null) {
                Title("Metto al sicuro ${minOf(step.first + 1, step.second)} di ${step.second}")
                LinearProgressIndicator({ step.first.toFloat() / step.second }, Modifier.fillMaxWidth().height(4.dp))
                Center("Lascia l’app aperta fino alla fine.")
            } else Unlock(h, "Proteggere ${count(list.size, "elemento", "elementi")}?", "Quello che proteggi sparisce dalla galleria e dagli album" + (if (p.local) "" else ", anche sul NAS e sugli altri dispositivi") +
                ", e si ritrova solo nella sezione protetta." + if (list.any { !it.remote }) " Alla fine Android chiede di eliminare gli originali dal telefono: conferma, o le altre app continueranno a vederli." else "", "Proteggi") { p.protect(it) }
        }
    }
}
