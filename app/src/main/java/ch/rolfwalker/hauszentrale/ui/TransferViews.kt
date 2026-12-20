package ch.rolfwalker.hauszentrale.ui

import ch.rolfwalker.hauszentrale.system.Device

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.sync.Transfer
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private val box = Modifier.fillMaxWidth().background(Hz.glass, RoundedCornerShape(14.dp)).padding(16.dp)

@Composable
private fun CheckCode(code: String, tv: Boolean) =
    Text(code, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = if (tv) 64.sp else 48.sp, color = Hz.accent, letterSpacing = 2.sp)

/** TV side: wait for a phone, show the check code, show what came in and take it on confirmation. */
@Composable
fun ReceiveScreen(tv: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var attempt by remember { mutableStateOf(0) }
    var event by remember { mutableStateOf<Transfer.RxEvent?>(null) }
    var answer by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var done by remember { mutableStateOf<Boolean?>(null) }
    val receiver = remember(attempt) { Transfer.Receiver(ctx) }

    LaunchedEffect(attempt) {
        done = null
        receiver.run({ event = it }) { _ ->
            val d = CompletableDeferred<Boolean>(); answer = d
            d.await().also { done = it; answer = null }
        }
    }
    DisposableEffect(attempt) { onDispose { receiver.stop(); answer?.complete(false) } }

    BackHandler(onBack = onBack)
    Page(if (tv) "Übernehmen" else "Empfangen", onBack, tv) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (val e = event) {
                null -> Text("Wird vorbereitet …", color = Hz.muted)
                is Transfer.RxEvent.Waiting -> Column(box, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Bereit zum Empfangen", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
                    Text("Auf dem Handy: Hauszentrale → Einstellungen → «An Fernseher senden». Oder auf einer eingerichteten Box: Einstellungen → «An andere Box senden». Dort erscheint dieses Gerät als «${Device.name()}».", fontSize = 13.sp, color = Hz.muted)
                    Text("Adresse von Hand: ${e.address}", fontSize = 12.sp, color = Hz.faint)
                }
                is Transfer.RxEvent.Code -> Column(box, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Verbunden mit ${e.from}", fontSize = 13.sp, color = Hz.muted)
                    CheckCode(e.code, tv)
                    Text("Steht auf dem anderen Gerät derselbe Code? Dann dort bestätigen.", fontSize = 13.sp, color = Hz.text)
                }
                is Transfer.RxEvent.Received -> Column(box, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (done) {
                        true -> { Text("Übernommen", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Hz.ok); Text("Die Verbindungen werden jetzt neu geladen.", fontSize = 13.sp, color = Hz.muted) }
                        false -> Text("Verworfen, nichts geändert.", fontSize = 14.sp, color = Hz.muted)
                        null -> {
                            // start on the safe choice and ignore presses right after the question appears
                            val shownAt = remember(e) { System.currentTimeMillis() }
                            val discard = remember { FocusRequester() }
                            LaunchedEffect(e) { runCatching { discard.requestFocus() } }
                            fun guarded(block: () -> Unit) = { if (System.currentTimeMillis() - shownAt > 1000) block() }
                            Text("Von ${e.from} empfangen:", fontSize = 13.sp, color = Hz.muted)
                            Transfer.describe(e.payload).ifEmpty { listOf("(keine Verbindungen)") }.forEach { Text("• $it", fontSize = 14.sp, color = Hz.text) }
                            Text("Vorhandene Einträge auf diesem Gerät werden damit ersetzt.", fontSize = 11.sp, color = Hz.faint)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ActionButton("Übernehmen", guarded { answer?.complete(true) }, primary = true)
                                ActionButton("Verwerfen", guarded { answer?.complete(false) }, Modifier.focusRequester(discard))
                            }
                        }
                    }
                }
                is Transfer.RxEvent.Failed -> Column(box, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(e.text, fontSize = 14.sp, color = Hz.warnText)
                }
            }
            if (event is Transfer.RxEvent.Failed || done != null) ActionButton("Nochmals empfangen", { event = null; attempt++ })
        }
    }
}

/** Phone side: find a waiting TV (or enter its address), compare the code, send. */
@Composable
fun SendScreen(tv: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val found = remember { mutableStateListOf<Triple<String, String, Int>>() }
    var manual by remember { mutableStateOf("") }
    var sender by remember { mutableStateOf<Transfer.Sender?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val done = remember { mutableStateListOf<String>() }

    DisposableEffect(Unit) {
        val f = Transfer.Finder(ctx) { n, h, p -> scope.launch { if (found.none { it.first == n }) found += Triple(n, h, p) else found.replaceAll { if (it.first == n) Triple(n, h, p) else it } } }
        f.start()
        onDispose { f.stop(); sender?.close() }
    }

    fun connect(host: String, port: Int) {
        busy = true; status = "Verbinde …"
        scope.launch {
            runCatching { Transfer.Sender.connect(host, port) }
                .onSuccess { sender = it; status = null }
                .onFailure { status = "Keine Verbindung: ${it.message ?: "Fehler"}" }
            busy = false
        }
    }

    BackHandler(onBack = onBack)
    Page(if (tv) "An andere Box senden" else "An Fernseher senden", onBack, tv) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val s = sender
            if (s == null) {
                Column(box, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Gesendet wird", fontSize = 13.sp, color = Hz.muted)
                    Transfer.preview(pairNotify = !tv, box = tv).ifEmpty { listOf("Noch nichts eingerichtet") }.forEach { Text("• $it", fontSize = 13.sp, color = Hz.text) }
                }
                Text(if (tv) "Auf der neuen Box: Hauszentrale → Einstellungen → «Übernehmen» öffnen. Danach erscheint sie hier. Mehrere Boxen nacheinander, jede mit eigenem Prüfcode." else "Am Fernseher: Hauszentrale → Einstellungen → «Übernehmen» öffnen. Danach erscheint er hier.", fontSize = 12.sp, color = Hz.muted)
                if (found.isEmpty()) Text("Suche im Netzwerk …", fontSize = 13.sp, color = Hz.faint)
                found.forEach { (n, h, p) -> ActionButton(if (n in done) "✓ $n (eingerichtet)" else n, { if (!busy) connect(h, p) }, Modifier.fillMaxWidth(), primary = n !in done) }
                HzField("Adresse von Hand (IP:Port)", manual, { manual = it })
                ActionButton("Verbinden", {
                    val host = manual.substringBeforeLast(':').trim(); val port = manual.substringAfterLast(':').trim().toIntOrNull()
                    if (host.isNotBlank() && port != null && !busy) connect(host, port) else status = "Adresse im Format 192.168.5.29:41234"
                })
            } else {
                Column(box, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Verbunden mit ${s.peer}", fontSize = 13.sp, color = Hz.muted)
                    CheckCode(s.code, tv)
                    Text(if (tv) "Zeigt die andere Box denselben Code?" else "Zeigt der Fernseher denselben Code?", fontSize = 14.sp, color = Hz.text)
                    if (!busy && status == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton("Ja, senden", {
                            busy = true; status = "Gesendet. Bitte am Fernseher «Übernehmen» wählen …"
                            scope.launch {
                                status = runCatching { s.send(true, pairNotify = !tv, box = tv) }.fold({ if (it) { found.firstOrNull { f -> s.peer.endsWith(f.first.removePrefix("Hauszentrale ")) }?.let { f -> done += f.first }; "Übernommen. ${s.peer} ist eingerichtet." } else "Dort verworfen." }, { "Fehlgeschlagen: ${it.message ?: "Fehler"}" })
                                busy = false
                            }
                        }, primary = true)
                        ActionButton("Nein, abbrechen", { scope.launch { runCatching { s.send(false) } }; sender = null; status = "Abgebrochen. Codes stimmten nicht überein." })
                    }
                }
            }
            status?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Übernommen")) Hz.ok else Hz.muted) }
            if (s != null && !busy && status != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tv && status?.startsWith("Übernommen") == true) ActionButton("Nächste Box", { sender = null; status = null }, primary = true)
                ActionButton("Fertig", onBack)
            }
        }
    }
}
