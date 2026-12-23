package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.HomeAssistant
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Text for the bottom chip: "Handys · 78 % · 34 %" (lowest first), or null if Home Assistant is not set up. */
fun phonesChip(st: HomeAssistant.State): Pair<String, Boolean?>? {
    if (!st.configured) return null
    if (st.updatedAt == 0L) return (if (st.error != null) "Handys: ${st.error}" else "Handys: lädt …") to (if (st.error != null) false else null)
    val list = st.shown
    if (list.isEmpty()) return "Handys: keines" to null
    val low = list.any { it.battery != null && !it.charging && it.battery <= Settings.haBatteryAt }
    return ("Handys · " + list.sortedBy { it.battery ?: 101 }.take(3).joinToString(" · ") { p -> (p.battery?.let { "$it %" } ?: "–") + if (p.charging) "⚡" else "" }) to !low
}

private fun whenText(i: Instant): String {
    val t = i.atZone(ZoneId.systemDefault()).toLocalDateTime()
    val d = t.toLocalDate()
    val day = when (d) { LocalDate.now() -> "heute"; LocalDate.now().plusDays(1) -> "morgen"; else -> Fmt.dayShort(d) + " %02d.%02d.".format(d.dayOfMonth, d.monthValue) }
    return "$day ${Fmt.time(t)}"
}

private fun agoText(i: Instant?): String {
    i ?: return "–"
    val min = java.time.Duration.between(i, Instant.now()).toMinutes()
    return when { min < 1 -> "gerade eben"; min < 60 -> "vor $min Min"; min < 24 * 60 -> "vor ${min / 60} h"; else -> whenText(i) }
}

/** One card per phone: battery, charging, next alarm, Wi-Fi, last report. */
@Composable
fun PhonesScreen(tv: Boolean, onBack: () -> Unit) {
    DisposableEffect(Unit) { HomeAssistant.acquireView(); onDispose { HomeAssistant.releaseView() } }
    val st by HomeAssistant.state.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(onBack = onBack)
    val first = remember { FocusRequester() }
    Page("Handys", onBack, tv) {
        if (!st.configured) { Text("Noch nicht eingerichtet: Einstellungen → Home Assistant", fontSize = 13.sp, color = Hz.muted); return@Page }
        st.error?.let { Text(it, fontSize = 12.sp, color = Hz.warnText, modifier = Modifier.padding(bottom = 6.dp)) }
        if (st.updatedAt == 0L) { if (st.error == null) Text("Lade …", fontSize = 13.sp, color = Hz.muted); return@Page }
        val list = st.shown
        if (list.isEmpty()) { Text("Kein Handy mit der Home-Assistant-App gefunden.", fontSize = 13.sp, color = Hz.muted); return@Page }
        LazyVerticalGrid(
            GridCells.Fixed(if (tv) 3 else 1),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            itemsIndexed(list, key = { _, p -> p.id }) { i, p ->
                Focusable({}, if (i == 0) Modifier.focusRequester(first) else Modifier, shape = RoundedCornerShape(14.dp), focusScale = 1.02f) {
                    PhoneCard(p)
                }
            }
        }
        Text("Daten: Home-Assistant-App auf den Handys, alle 30 Sekunden abgefragt, solange diese Seite offen ist.", fontSize = 10.sp, color = Hz.faint)
    }
    LaunchedEffect(st.updatedAt > 0) { runCatching { first.requestFocus() } }
}

@Composable
private fun PhoneCard(p: HomeAssistant.Phone) {
    val low = p.battery != null && !p.charging && p.battery <= Settings.haBatteryAt
    val color = when { p.charging -> Hz.ok; low -> Hz.warn; else -> Hz.accent }
    Column(
        Modifier.fillMaxWidth().background(Hz.glass, RoundedCornerShape(14.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(p.name, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Ring((p.battery ?: 0).toDouble(), color, p.battery?.let { "$it %" } ?: "–", size = 64.dp, stroke = 6.dp, labelSize = 14)
            Spacer(Modifier.width(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(when (p.batteryState) {
                    "charging" -> "lädt"; "full" -> "voll, am Ladegerät"; "not_charging" -> "am Ladegerät, lädt nicht"; "discharging" -> "Akku"; else -> p.batteryState ?: "–"
                }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (low) Hz.warnText else Hz.text)
                Text(if (p.wifi != null) "Zuhause · WLAN ${p.wifi}" else "nicht im WLAN", fontSize = 12.sp, color = if (p.wifi != null) Hz.okText else Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.fillMaxWidth().background(Color(0x0FFFFFFF), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text("Wecker", fontSize = 12.sp, color = Hz.muted, modifier = Modifier.weight(1f))
            Text(p.nextAlarm?.let { whenText(it) } ?: "keiner", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
        }
        Text("gemeldet ${agoText(p.updated)}", fontSize = 10.5.sp, color = Hz.faint)
    }
}
