package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Pickup
import ch.rolfwalker.hauszentrale.home.Waste
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val dayNames = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")

fun wasteDay(d: LocalDate): String = when (d) {
    LocalDate.now() -> "Heute"
    LocalDate.now().plusDays(1) -> "Morgen"
    else -> dayNames[d.dayOfWeek.value - 1] + " " + d.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
}

/** The next collection today or tomorrow, for the header; null when there is none. */
fun wasteSoon(list: List<Pickup>): Pickup? = list.firstOrNull { it.date == LocalDate.now() || it.date == LocalDate.now().plusDays(1) }

@Composable
fun WastePill(p: Pickup) {
    Row(
        Modifier.background(Color(0x1F78C86E), RoundedCornerShape(50)).border(1.dp, Color(0x6678C86E), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        p.kinds.take(3).forEach { Spacer(Modifier.width(2.dp)); androidx.compose.foundation.layout.Box(Modifier.size(8.dp).background(Color(it.color), CircleShape)) }
        Spacer(Modifier.width(6.dp))
        Text("${wasteDay(p.date)} ${p.kinds.joinToString(", ") { it.name }}", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text, maxLines = 1)
    }
}

/** Next collections, as a dialog (OK or Back closes it). */
@Composable
fun WasteDialog(onDismiss: () -> Unit) {
    val list = remember { Waste.upcoming(12) }
    val fr = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(380.dp).background(Color(0xF2161B23), RoundedCornerShape(16.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Text("Abfuhr ${Settings.wasteAreaName}", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Hz.text)
            if (list.isEmpty()) Text("Noch keine Daten vom Sammelkalender.", fontSize = 12.sp, color = Hz.muted)
            list.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(wasteDay(p.date), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.width(130.dp))
                    p.kinds.forEach { k ->
                        androidx.compose.foundation.layout.Box(Modifier.size(9.dp).background(Color(k.color), CircleShape))
                        Spacer(Modifier.width(5.dp))
                        Text(k.name, fontSize = 13.sp, color = Hz.text)
                        Spacer(Modifier.width(12.dp))
                    }
                }
            }
            Text("Quelle: ZAKU Sammelkalender", fontSize = 10.sp, color = Hz.faint)
            ActionButton("Schliessen", onDismiss, Modifier.focusRequester(fr), primary = true)
        }
    }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
}
