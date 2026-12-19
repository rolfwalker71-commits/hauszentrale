package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.home.Agenda
import ch.rolfwalker.hauszentrale.home.CalEvent
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val WD = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")

/** "Heute", "Morgen", "Sa 26.12." */
fun dayLabel(d: LocalDate, today: LocalDate = LocalDate.now()) = when (d) {
    today -> "Heute"; today.plusDays(1) -> "Morgen"
    else -> WD[d.dayOfWeek.value - 1] + " " + d.format(DateTimeFormatter.ofPattern("dd.MM."))
}

/** The symbol of a shift on its coloured square. */
@Composable
fun ShiftBadge(e: CalEvent?, size: Dp = 26.dp) {
    val look = e?.let { Agenda.look(it.title, it.color) }
    val version by ch.rolfwalker.hauszentrale.net.Logos.version.collectAsStateWithLifecycle()
    val pic = remember(e?.image, version) { e?.image?.takeIf { !Agenda.hasOwnSymbol(e.title) }?.let { ch.rolfwalker.hauszentrale.net.Logos.get(it) } }
    if (pic != null) {
        androidx.compose.foundation.Image(pic, e?.title, Modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(Color(0xFFF3EEE8)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        return
    }
    Box(
        Modifier.size(size).background(look?.let { Color(it.color) } ?: Color(0x14FFFFFF), RoundedCornerShape(size * 0.28f))
            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(size * 0.28f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(look?.symbol ?: "–", fontSize = (size.value * if ((look?.symbol?.length ?: 1) > 2 || look?.symbol?.firstOrNull()?.isLetter() == true) 0.42f else 0.55f).sp,
            fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
    }
}

/** One day of the shift plan: label, symbol, shift name and time. */
@Composable
private fun ShiftLine(d: LocalDate, st: Agenda.State, today: LocalDate, big: Boolean = false) {
    val s = Agenda.shiftsOn(d, st)
    val e = s.firstOrNull()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(dayLabel(d, today), fontSize = if (big) 12.sp else 10.5.sp, fontWeight = if (d == today) FontWeight.Bold else FontWeight.Normal,
            color = if (d == today) Hz.text else Hz.muted, modifier = Modifier.width(if (big) 74.dp else 56.dp), maxLines = 1)
        ShiftBadge(e, if (e?.image != null) (if (big) 34.dp else 26.dp) else if (big) 26.dp else 20.dp)
        Spacer(Modifier.width(7.dp))
        Text(
            if (e == null) "frei / nichts eingetragen" else e.title + (if (s.size > 1) " +${s.size - 1}" else ""),
            fontSize = if (big) 13.sp else 11.sp, fontWeight = if (e != null) FontWeight.SemiBold else FontWeight.Normal,
            color = if (e != null) Hz.text else Hz.faint, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (e != null && !e.allDay) Text(Agenda.timeText(e), fontSize = if (big) 11.sp else 9.5.sp, color = Hz.muted, maxLines = 1)
    }
}

/** TV start page: the shift plan of the next days. */
@Composable
fun TvShiftCard(st: Agenda.State, focused: Boolean, modifier: Modifier) {
    val today = LocalDate.now()
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.CalendarMonth, Agenda.shiftName())
        when {
            st.updatedAt == 0L && st.error == null -> Text("Wird geladen …", fontSize = 11.sp, color = Hz.muted)
            st.updatedAt == 0L -> Text(st.error ?: "", fontSize = 11.sp, color = Hz.warnText, maxLines = 2)
            else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { (0L until 3L).forEach { ShiftLine(today.plusDays(it), st, today) } }
        }
    }
}

/** Phone start page: shifts and the next appointments. */
@Composable
fun AgendaCard(st: Agenda.State, focused: Boolean, modifier: Modifier) {
    val today = LocalDate.now()
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.CalendarMonth, if (Agenda.hasShifts()) "Kalender · " + Agenda.shiftName() else "Kalender")
        if (st.updatedAt == 0L) { Text(st.error ?: "Wird geladen …", fontSize = 11.sp, color = if (st.error != null) Hz.warnText else Hz.muted); return@GlassCard }
        if (Agenda.hasShifts()) (0L until 3L).forEach { ShiftLine(today.plusDays(it), st, today) }
        val next = Agenda.upcoming(7, st).take(3)
        if (next.isNotEmpty()) Column(Modifier.padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) { next.forEach { EventLine(it, today) } }
        else if (Settings_calShowAny()) Text("Keine Termine in den nächsten 7 Tagen", fontSize = 11.sp, color = Hz.muted)
    }
}

private fun Settings_calShowAny() = ch.rolfwalker.hauszentrale.data.Settings.calShow.isNotEmpty()

@Composable
private fun EventLine(e: CalEvent, today: LocalDate) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(e.color?.let { Color(it) } ?: Hz.blue, RoundedCornerShape(50)))
        Spacer(Modifier.width(7.dp))
        Text(dayLabel(e.start.toLocalDate().let { if (it.isBefore(today)) today else it }, today) + (if (e.allDay) "" else " " + e.start.format(DateTimeFormatter.ofPattern("HH:mm"))),
            fontSize = 11.sp, color = Hz.muted, modifier = Modifier.width(96.dp), maxLines = 1)
        Text(e.title, fontSize = 12.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Detail page: shift plan for two weeks and the appointments. */
@Composable
fun AgendaScreen(tv: Boolean, onBack: () -> Unit) {
    val st by Agenda.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Agenda.refresh(ctx) }
    val today = LocalDate.now()
    Page("Kalender", onBack, tv) {
        if (!Agenda.configured()) { Text("Noch kein Kalender gewählt: Einstellungen → Kalender.", color = Hz.muted, fontSize = 13.sp); return@Page }
        TileGrid(tv) {
            st.error?.let { err -> wide("err") { Text(err, fontSize = 11.sp, color = Hz.warnText) } }
            if (Agenda.hasShifts()) {
                header("Schichtplan " + Agenda.shiftName())
                (0L until 14L).forEach { i ->
                    val d = today.plusDays(i)
                    item(key = "s$i") {
                        val s = Agenda.shiftsOn(d, st)
                        val e = s.firstOrNull()
                        Tile(tv, accent = if (i == 0L) Hz.accent else null, minHeight = 70.dp) {
                            Text(dayLabel(d, today), fontSize = 11.sp, fontWeight = if (i == 0L) FontWeight.Bold else FontWeight.Normal, color = if (i == 0L) Hz.text else Hz.muted)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ShiftBadge(e, if (e?.image != null) 56.dp else 30.dp); Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(e?.title ?: "nichts eingetragen", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (e != null) Hz.text else Hz.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (e != null) TileLine(Agenda.timeText(e) + if (s.size > 1) " · +${s.size - 1}" else "")
                                }
                            }
                        }
                    }
                }
            }
            if (ch.rolfwalker.hauszentrale.data.Settings.calShow.isNotEmpty()) {
                val list = Agenda.upcoming(21, st)
                header("Termine (3 Wochen)")
                if (list.isEmpty()) wide("none") { Text("Keine Termine.", fontSize = 11.sp, color = Hz.muted) }
                list.forEach { e ->
                    item(key = "e" + e.cal + e.start + e.title) {
                        Tile(tv, accent = e.color?.let { Color(it) }, minHeight = 70.dp) {
                            Text(dayLabel(e.start.toLocalDate().let { if (it.isBefore(today)) today else it }, today) + " · " + Agenda.timeText(e), fontSize = 11.sp, color = Hz.muted, maxLines = 1)
                            Text(e.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            e.location?.let { TileLine(it) }
                            TileLine(st.calendars.firstOrNull { it.href == e.cal }?.name ?: "", Hz.faint)
                        }
                    }
                }
            }
            if (st.updatedAt > 0) wide("at") { Text("Stand ${Fmt.ago(st.updatedAt)}, wird alle 30 Minuten gelesen.", fontSize = 10.sp, color = Hz.faint) }
        }
    }
}
