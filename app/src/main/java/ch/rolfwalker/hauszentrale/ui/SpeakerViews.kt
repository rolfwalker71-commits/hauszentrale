package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.HomeAssistant
import ch.rolfwalker.hauszentrale.home.HubScreen
import ch.rolfwalker.hauszentrale.home.Speakers
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.launch

/** Bottom chip: what plays where, else just how many speakers there are. */
fun speakerChip(st: Speakers.State): Pair<String, Boolean?>? {
    if (!HomeAssistant.configured() || st.speakers.isEmpty()) return null
    val on = st.speakers.filter { it.playing }
    return ("Lautsprecher · " + when {
        on.isEmpty() -> "aus"
        on.size == 1 -> on[0].name + ": " + on[0].what().take(24)
        else -> "${on.size} spielen"
    }) to if (on.isEmpty()) null else true
}

@Composable
fun SpeakerCard(st: Speakers.State, focused: Boolean, modifier: Modifier) {
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.Speaker, "Lautsprecher")
        val on = st.speakers.filter { it.active }
        if (on.isEmpty()) Text("Nichts läuft", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
        on.take(3).forEach { s -> Text("${s.name}: ${s.what()}", fontSize = 13.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Text("Radio, Lautstärke, Durchsage", fontSize = 11.sp, color = Hz.muted)
    }
}

private val Phrases = listOf("Essen ist fertig", "Bitte kurz kommen", "Wir müssen los", "Gute Nacht")

/** Hubs and speakers: what plays, pause, volume, radio, information on a Hub, and announcements. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeakerScreen(tv: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    DisposableEffect(Unit) { Speakers.acquireView(); onDispose { Speakers.releaseView() } }
    val st by Speakers.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    var radioFor by remember { mutableStateOf<Speakers.Speaker?>(null) }
    val first = remember { FocusRequester() }
    fun run(ok: String? = null, block: suspend () -> String?) = scope.launch { val e = block(); msg = e ?: ok }
    LaunchedEffect(st.speakers.isNotEmpty()) { if (tv) runCatching { first.requestFocus() } }

    Page("Lautsprecher", onBack, tv) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!HomeAssistant.configured()) { Text("Noch nicht eingerichtet: Einstellungen → Home Assistant", fontSize = 13.sp, color = Hz.muted); return@Column }
            (st.error ?: msg)?.let { Text(it, fontSize = 12.sp, color = if (st.error != null) Hz.warnText else Hz.text) }
            if (st.speakers.isEmpty() && st.error == null) Text(if (st.updatedAt == 0L) "Lade …" else "Home Assistant kennt keine Lautsprecher. Dort die Integration «Google Cast» hinzufügen.", fontSize = 13.sp, color = Hz.muted)
            st.speakers.forEachIndexed { i, s ->
                val shape = RoundedCornerShape(14.dp)
                val info: @Composable (Modifier) -> Unit = { m ->
                    Row(m, verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (s.tv) Icons.Outlined.Tv else Icons.Outlined.Speaker, null, tint = if (s.playing) Hz.ok else Hz.muted, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(s.name, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(s.what(), fontSize = 12.sp, color = if (s.active) Hz.text else Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            s.model?.let { Text(it, fontSize = 10.5.sp, color = Hz.faint, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
                val buttons: @Composable () -> Unit = {
                    FlowRow(Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        ActionButton("Radio", { radioFor = s }, if (i == 0) Modifier.focusRequester(first) else Modifier)
                        ActionButton("−", { run { Speakers.step(s, false) } })
                        Text(s.volume?.let { "${Math.round(it * 100)} %" } ?: "–", fontSize = 13.sp, color = Hz.text)
                        ActionButton("+", { run { Speakers.step(s, true) } })
                        if (s.active) ActionButton(if (s.playing) "Pause" else "Weiter", { run { Speakers.playPause(s) } }, primary = true)
                        if (s.active) ActionButton("Aus", { run { Speakers.stop(s.id) } })
                        // unknown model: offer it, the Hub simply refuses if it has no screen
                        if (s.hub || (s.model == null && !s.tv)) {
                            val pinned = tv && s.id in Settings.hubPinned
                            if (tv) ActionButton(if (pinned) "Infos dauernd: ein" else "Infos dauernd", {
                                msg = if (pinned) "Anzeige wird beendet …" else "Anzeige wird erstellt …"
                                run(when {
                                    pinned -> "«${s.name}» zeigt die Infos nicht mehr dauernd"
                                    HubScreen.night() -> "Eingeschaltet, erscheint nach der Ruhezeit um %02d:00".format(Settings.speakQuietTo)
                                    s.active -> "Eingeschaltet, erscheint auf «${s.name}», sobald nichts mehr läuft"
                                    else -> "«${s.name}» zeigt die Infos jetzt dauernd"
                                }) { HubScreen.pin(ctx, s.id, !pinned) }
                            }, primary = pinned)
                            if (!pinned && s.page) ActionButton("Infos ausblenden", { run { Speakers.stop(s.id) } })
                            else if (!pinned) ActionButton("Infos 5 Min.", { msg = "Anzeige wird erstellt …"; run("Für 5 Minuten auf «${s.name}»") { HubScreen.show(ctx, s.id) } })
                        }
                    }
                }
                val box = Modifier.fillMaxWidth().background(Hz.glass, shape).border(1.dp, Hz.glassBorder, shape).padding(12.dp)
                if (tv) Row(box, verticalAlignment = Alignment.CenterVertically) { info(Modifier.width(300.dp)); Spacer(Modifier.width(12.dp)); if (s.available) buttons() }
                else Column(box, verticalArrangement = Arrangement.spacedBy(10.dp)) { info(Modifier.fillMaxWidth()); if (s.available) buttons() }
            }
            if (st.speakers.isNotEmpty()) {
                val names = st.speakers.filter { it.id in ch.rolfwalker.hauszentrale.data.Settings.speakTo }.joinToString(", ") { it.name }
                Text("Durchsage" + if (names.isEmpty()) "" else " an $names", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.padding(top = 4.dp))
                if (names.isEmpty()) Text("Lautsprecher wählen: Einstellungen → Lautsprecher und Durchsagen", fontSize = 12.sp, color = Hz.muted)
                else {
                    fun say(t: String) { msg = "Durchsage läuft …"; run("Gesprochen: «$t»") { Speakers.blocked(Speakers.Kind.MANUAL) ?: Speakers.speak(t) } }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Phrases.forEach { t -> ActionButton(t, { say(t) }) } }
                    var own by remember { mutableStateOf("") }
                    HzField("Eigener Text", own, { own = it.take(200) }, Modifier.fillMaxWidth(), keyboardType = androidx.compose.ui.text.input.KeyboardType.Text)
                    ActionButton("Sprechen", { if (own.isNotBlank()) { say(own.trim()); own = "" } }, primary = true)
                }
            }
        }
    }
    radioFor?.let { s -> RadioDialog(s, { radioFor = null }) { r -> radioFor = null; msg = "${r.name} startet …"; run("${r.name} auf «${s.name}»") { Speakers.radio(s.id, r) } } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RadioDialog(s: Speakers.Speaker, onDismiss: () -> Unit, onPick: (Speakers.Station) -> Unit) {
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(420.dp).background(Color(0xF2161B23), RoundedCornerShape(16.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Radio auf «${s.name}»", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Hz.text)
            FlowRow(Modifier.verticalScroll(rememberScrollState()).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Speakers.stations().forEachIndexed { i, r -> ActionButton(r.name, { onPick(r) }, if (i == 0) Modifier.focusRequester(first) else Modifier) }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}
