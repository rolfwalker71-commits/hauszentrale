package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import ch.rolfwalker.hauszentrale.home.Agenda
import ch.rolfwalker.hauszentrale.home.Birthdays
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.home.Lamps
import ch.rolfwalker.hauszentrale.home.Waste
import ch.rolfwalker.hauszentrale.system.HomeButtonService
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.launch
import java.time.LocalDate

/** The «Gute Nacht» button is offered in the evening and at night. */
fun goodNightTime(nowMs: Long): Boolean {
    val h = java.time.Instant.ofEpochMilli(nowMs).atZone(java.time.ZoneId.systemDefault()).hour
    return h >= 20 || h < 3
}

/** What tomorrow brings, as short lines (weather, shift, first appointments, collection, birthdays). */
fun tomorrowLines(): List<String> {
    val tomorrow = LocalDate.now().plusDays(if (java.time.LocalTime.now().hour < 3) 0 else 1)
    val out = mutableListOf<String>()
    HouseMonitor.state.value.weather?.days?.firstOrNull { it.date == tomorrow }?.let { d ->
        out += "Wetter: ${d.text.ifBlank { "–" }}, ${Math.round(d.min)}° bis ${Math.round(d.max)}°" + (d.rainChance?.takeIf { it >= 30 }?.let { ", Regen $it %" } ?: "")
    }
    val ag = Agenda.state.value
    Agenda.shiftsOn(tomorrow, ag).firstOrNull()?.let { out += "Schicht: ${it.title}" }
    Agenda.upcoming(2, ag).filter { it.start.toLocalDate() == tomorrow }.take(3).forEach { out += (if (it.allDay) "" else Fmt.time(it.start) + " ") + it.title }
    Waste.state.value.firstOrNull { it.date == tomorrow }?.let { p -> out += "Abfuhr: " + p.kinds.joinToString(", ") { it.name } }
    ch.rolfwalker.hauszentrale.sync.PhoneInfo.nextAlarms().forEach { a ->
        val t = java.time.Instant.ofEpochMilli(a.ms).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
        out += "Wecker: ${Fmt.time(t)}" + (if (t.toLocalDate() != tomorrow && t.toLocalDate() != LocalDate.now()) " (${Fmt.dayShort(t.toLocalDate())})" else "") + " · ${a.name}"
    }
    Birthdays.state.value.list.filter { it.daysUntil(tomorrow) == 0 }.forEach { out += "Geburtstag: " + Birthdays.line(it, tomorrow) }
    return out
}

/** Evening dialog: a look at tomorrow, then all lamps off and the box to sleep (or only the lamps). */
@Composable
fun GoodNightDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var busy by remember { mutableStateOf<String?>(null) }
    val lines = remember { tomorrowLines() }
    val lamps = Lamps.state.value.configured
    fun go(sleep: Boolean) = scope.launch {
        if (lamps) { busy = "Licht wird ausgeschaltet …"; Lamps.all(false)?.let { busy = it; kotlinx.coroutines.delay(2500) } }
        if (sleep) {
            if (!HomeButtonService.sleep()) { busy = "Standby geht nur mit eingeschalteter Home-Taste-Funktion (Einstellungen → Startbildschirm)"; return@launch }
        }
        onDismiss()
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(380.dp).background(Color(0xF2161B23), RoundedCornerShape(16.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp)).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Gute Nacht", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Hz.text)
            Text("Morgen", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted)
            if (lines.isEmpty()) Text("Nichts Besonderes.", fontSize = 13.sp, color = Hz.text)
            lines.forEach { Text(it, fontSize = 13.sp, color = Hz.text, maxLines = 2) }
            busy?.let { Text(it, fontSize = 12.sp, color = Hz.warnText) }
            // room around the buttons, so their focus ring is not clipped
            Row(Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(if (lamps) "Licht aus und Standby" else "Standby", { go(true) }, Modifier.focusRequester(first), primary = true)
                if (lamps) ActionButton("Nur Licht aus", { go(false) })
                ActionButton("Abbrechen", onDismiss)
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}
