package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import ch.rolfwalker.hauszentrale.sync.Notify
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.delay

private val Quick = listOf("Essen ist fertig", "Bitte kurz kommen", "Ich gehe jetzt", "Bin gleich zurück", "Gute Nacht")

/** Phone: a short announcement to every paired TV, shown as a large card over whatever runs there. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnnounceCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var tvs by remember { mutableStateOf(Notify.tvs()) }
    LifecycleResumeEffect(Unit) { tvs = Notify.tvs(); onPauseOrDispose {} }
    if (tvs.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sent) { if (sent != null) { delay(4000); sent = null } }
    fun send(t: String) {
        val msg = t.trim().take(200)
        if (msg.isEmpty()) return
        Notify.send(ctx, "Durchsage", "Durchsage", msg, kind = "announce")
        sent = "«$msg» an " + tvs.joinToString(", ") { it.name }
        text = ""
    }
    GlassCard(modifier) {
        Focusable({ open = !open }, Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Campaign, null, tint = Hz.accent, modifier = Modifier.padding(end = 10.dp))
                Text("Durchsage an alle Fernseher", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.weight(1f))
                Text(if (open) "schliessen" else "öffnen", fontSize = 12.sp, color = Hz.muted)
            }
        }
        sent?.let { Text("Gesendet: $it", fontSize = 12.sp, color = Hz.ok, modifier = Modifier.padding(top = 6.dp)) }
        if (open) {
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Quick.forEach { q -> ActionButton(q, { send(q) }) }
            }
            HzField("Eigener Text", text, { text = it.take(200) }, Modifier.fillMaxWidth().padding(top = 10.dp), keyboardType = KeyboardType.Text)
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                ActionButton("Senden", { send(text) }, primary = true, icon = Icons.AutoMirrored.Outlined.Send)
                Text("  Erscheint 20 Sekunden oben auf jedem Fernseher, auch über Filmen.", fontSize = 11.sp, color = Hz.muted)
            }
        }
    }
}

private val TimerMinutes = listOf(3, 5, 8, 10, 12, 15, 20, 30, 45, 60)

/** Phone: kitchen timer that runs on every paired TV (status bar over any app, card and beeps at the end). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KitchenTimerCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var tvs by remember { mutableStateOf(Notify.tvs()) }
    LifecycleResumeEffect(Unit) { tvs = Notify.tvs(); onPauseOrDispose {} }
    if (tvs.isEmpty()) return
    androidx.compose.runtime.LaunchedEffect(Unit) { ch.rolfwalker.hauszentrale.home.KitchenTimer.init(ctx) }
    val timer by ch.rolfwalker.hauszentrale.home.KitchenTimer.state.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    var label by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("") }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timer) { while (timer != null) { now = System.currentTimeMillis(); delay(1000) } }
    fun start(min: Int) {
        if (min <= 0) return
        val sec = (min * 60).coerceAtMost(12 * 3600)
        ch.rolfwalker.hauszentrale.home.KitchenTimer.start(ctx, sec, label)
        Notify.send(ctx, "Timer", label.trim().take(30), sec.toString(), kind = "timer")
        open = false
    }
    GlassCard(modifier) {
        Focusable({ open = !open }, Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Timer, null, tint = Pink, modifier = Modifier.padding(end = 10.dp))
                Text("Küchentimer auf dem Fernseher", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.weight(1f))
                timer?.let { t -> Text(ch.rolfwalker.hauszentrale.home.KitchenTimer.format(t.leftSec(now)), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Pink) }
                    ?: Text(if (open) "schliessen" else "öffnen", fontSize = 12.sp, color = Hz.muted)
            }
        }
        timer?.let { t ->
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text((t.label.ifBlank { "Timer" }) + " läuft auf " + tvs.joinToString(", ") { it.name }, fontSize = 12.sp, color = Hz.muted, modifier = Modifier.weight(1f))
                ActionButton("Stopp", {
                    ch.rolfwalker.hauszentrale.home.KitchenTimer.stop(ctx)
                    Notify.send(ctx, "Timer", "", "", kind = "timer-stop")
                })
            }
        }
        if (open) {
            HzField("Wofür (freiwillig)", label, { label = it.take(30) }, Modifier.fillMaxWidth().padding(top = 10.dp), keyboardType = KeyboardType.Text)
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TimerMinutes.forEach { m -> ActionButton("$m Min.", { start(m) }) }
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                HzField("Minuten", minutes, { minutes = it.filter { c -> c.isDigit() }.take(3) }, Modifier.weight(1f), keyboardType = KeyboardType.Number)
                Spacer(Modifier.width(10.dp))
                ActionButton("Starten", { start(minutes.toIntOrNull() ?: 0) }, primary = true)
            }
            Text("Läuft oben rechts auf jedem Fernseher mit, auch über Filmen; am Ende kommt eine Karte mit Ton.", fontSize = 11.sp, color = Hz.muted, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
