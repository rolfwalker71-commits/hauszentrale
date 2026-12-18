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
