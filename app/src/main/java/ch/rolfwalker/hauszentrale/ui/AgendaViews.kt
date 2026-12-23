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
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.aspectRatio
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
    val look = e?.let { Agenda.look(it) }
    val version by ch.rolfwalker.hauszentrale.net.Logos.version.collectAsStateWithLifecycle()
    val arts by ch.rolfwalker.hauszentrale.home.ShiftArt.arts.collectAsStateWithLifecycle()
    val pic = remember(e?.image, e?.code, e?.title, version, arts) {
        if (e == null || Agenda.hasOwnSymbol(e.title)) null
        else if (e.cal == Agenda.SK) e.image?.let { ch.rolfwalker.hauszentrale.net.Logos.get(it, 176) } ?: ch.rolfwalker.hauszentrale.home.ShiftArt.image(ch.rolfwalker.hauszentrale.home.ShiftArt.find(e.code, e.title))  // the server's picture first
        else ch.rolfwalker.hauszentrale.home.ShiftArt.image(ch.rolfwalker.hauszentrale.home.ShiftArt.find(e.code, e.title)) ?: e.image?.let { ch.rolfwalker.hauszentrale.net.Logos.get(it) }
    }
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
        ShiftBadge(e, if (Agenda.hasPicture(e)) (if (big) 34.dp else 26.dp) else if (big) 26.dp else 20.dp)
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
                // whole weeks, Monday to Sunday, from this week up to the last shift (2 to 6 weeks)
                val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
                val last = st.shifts.maxOfOrNull { it.start.toLocalDate() }
                val weeks = if (last != null) (java.time.temporal.ChronoUnit.DAYS.between(monday, last) / 7 + 1).coerceIn(2L, 6L) else 2L
                (0L until weeks).forEach { w ->
                    val mo = monday.plusWeeks(w)
                    val su = mo.plusDays(6)
                    val kw = mo.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR)
                    val inWeek = (0L..6L).mapNotNull { Agenda.shiftsOn(mo.plusDays(it), st).firstOrNull() }
                    val hours = inWeek.filter { !it.allDay }.sumOf { java.time.Duration.between(it.start, it.end).toMinutes() } / 60.0
                    header("KW $kw · ${mo.format(DateTimeFormatter.ofPattern("dd.MM."))} – ${su.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}" +
                        (if (w == 0L) " · " + Agenda.shiftName().substringBefore(" [").trim() else "") + (if (hours > 0) " · ${Math.round(hours)} h" else ""))
                    wide("w$w") { ShiftWeek(st, mo, today, tv) }
                }
            }
            if (ch.rolfwalker.hauszentrale.data.Settings.calShow.isNotEmpty()) {
                val list = Agenda.upcoming(21, st)
                header("Termine (3 Wochen)")
                if (list.isEmpty()) wide("none") { Text("Keine Termine.", fontSize = 11.sp, color = Hz.muted) }
                list.forEach { e ->
                    item(key = "e" + e.cal + e.start + e.title) {
                        // all the same height: two lines for the title, one each for place and calendar (empty when missing)
                        Tile(tv, accent = e.color?.let { Color(it) }, minHeight = if (tv) 122.dp else 116.dp) {
                            Text(dayLabel(e.start.toLocalDate().let { if (it.isBefore(today)) today else it }, today) + " · " + Agenda.timeText(e), fontSize = 11.sp, color = Hz.muted, maxLines = 1)
                            Text(e.title, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                            TileLine(e.location ?: " ")
                            TileLine(st.calendars.firstOrNull { it.href == e.cal }?.name ?: " ", Hz.faint)
                        }
                    }
                }
            }
            if (st.updatedAt > 0) wide("at") { Text("Stand ${Fmt.ago(st.updatedAt)}, wird alle 30 Minuten gelesen.", fontSize = 10.sp, color = Hz.faint) }
        }
    }
}

/** Month overview of the shift plan: one cell per day with picture or code, dots for appointments. */
@Composable
fun ShiftMonth(st: Agenda.State, tv: Boolean) {
    val today = LocalDate.now()
    var month by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(today.withDayOfMonth(1).toEpochDay()) }
    val first = LocalDate.ofEpochDay(month)
    val start = first.minusDays((first.dayOfWeek.value - 1).toLong())
    val weeks = ((first.lengthOfMonth() + first.dayOfWeek.value - 1) + 6) / 7
    val cellH = if (tv) 64.dp else 58.dp
    val names = listOf("Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember")
    Column(Modifier.fillMaxWidth().background(Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(names[first.monthValue - 1] + " " + first.year, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Hz.text, modifier = Modifier.weight(1f))
            MonthButton("‹ Vormonat") { month = first.minusMonths(1).toEpochDay() }
            Spacer(Modifier.width(8.dp))
            if (first != today.withDayOfMonth(1)) { MonthButton("Heute") { month = today.withDayOfMonth(1).toEpochDay() }; Spacer(Modifier.width(8.dp)) }
            MonthButton("Nächster ›") { month = first.plusMonths(1).toEpochDay() }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So").forEach { Text(it, fontSize = 10.5.sp, color = Hz.muted, modifier = Modifier.weight(1f).padding(start = 4.dp)) }
        }
        (0 until weeks).forEach { w ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (0 until 7).forEach { c ->
                    val d = start.plusDays((w * 7 + c).toLong())
                    val inMonth = d.month == first.month
                    val e = Agenda.shiftsOn(d, st).firstOrNull()
                    val appts = st.appointments.filter { it.covers(d) }
                    val isToday = d == today
                    Box(
                        Modifier.weight(1f).height(cellH)
                            .background(if (isToday) Hz.accent.copy(alpha = 0.16f) else if (inMonth) Color(0x0DFFFFFF) else Color.Transparent, RoundedCornerShape(8.dp))
                            .border(1.dp, if (isToday) Hz.accent else if (inMonth) Color(0x14FFFFFF) else Color.Transparent, RoundedCornerShape(8.dp))
                            .padding(4.dp),
                    ) {
                        if (inMonth) {
                            Text(d.dayOfMonth.toString(), fontSize = 10.5.sp, fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                                color = if (isToday) Hz.text else if (d.dayOfWeek.value >= 6) Hz.muted else Hz.text, modifier = Modifier.align(Alignment.TopStart))
                            if (e != null) {
                                Box(Modifier.align(Alignment.Center).padding(top = 6.dp)) { ShiftBadge(e, cellH - 22.dp) }
                                Text(e.code?.takeIf { Agenda.hasPicture(e) } ?: "", fontSize = 9.sp, color = Hz.muted, maxLines = 1,
                                    modifier = Modifier.align(Alignment.BottomEnd))
                            }
                            if (appts.isNotEmpty()) Row(Modifier.align(Alignment.TopEnd).padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                appts.take(3).forEach { a -> Box(Modifier.size(6.dp).background(a.color?.let { Color(it) } ?: Hz.blue, RoundedCornerShape(50))) }
                            }
                        }
                    }
                }
            }
        }
        val inMonth = st.shifts.filter { it.start.toLocalDate().month == first.month && it.start.year == first.year }
        val counts = inMonth.groupBy { it.code ?: it.title }.map { (k, l) -> "$k ${l.size}×" }
        val hours = inMonth.filter { !it.allDay }.sumOf { java.time.Duration.between(it.start, it.end).toMinutes() } / 60.0
        Text(if (inMonth.isEmpty()) "Für diesen Monat sind keine Schichten geladen." else
            "${inMonth.size} Schichten" + (if (hours > 0) " · ${Math.round(hours).toString()} h (ohne Pausen-Abzug)" else "") + " · " + counts.joinToString(", "),
            fontSize = 10.5.sp, color = Hz.muted)
    }
}

@Composable
private fun MonthButton(label: String, onClick: () -> Unit) {
    Focusable(onClick, Modifier) { f ->
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = if (f) Color.Black else Hz.text,
            modifier = Modifier.background(if (f) Hz.accent else Color(0x1AFFFFFF), RoundedCornerShape(50)).padding(horizontal = 11.dp, vertical = 5.dp))
    }
}

/** One week of the shift plan, Monday to Sunday, with large pictures. */
@Composable
private fun ShiftWeek(st: Agenda.State, monday: LocalDate, today: LocalDate, tv: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (tv) 10.dp else 6.dp)) {
        (0L..6L).forEach { i ->
            val d = monday.plusDays(i)
            val s = Agenda.shiftsOn(d, st)
            val e = s.firstOrNull()
            val isToday = d == today
            val past = d.isBefore(today)
            val shape = RoundedCornerShape(12.dp)
            val cell: @Composable (Boolean) -> Unit = { f ->
                Column(
                    Modifier.fillMaxWidth()
                        .background(if (f) Color(0xE62C3542) else if (isToday) Hz.accent.copy(alpha = 0.10f) else Hz.glass, shape)
                        .border(1.dp, if (isToday) Hz.accent.copy(alpha = 0.45f) else Hz.glassBorder, shape)
                        .padding(if (tv) 8.dp else 4.dp)
                        .then(if (past) Modifier.alpha(0.45f) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(WD[d.dayOfWeek.value - 1] + " " + d.format(DateTimeFormatter.ofPattern("dd.MM.")), fontSize = if (tv) 12.sp else 10.sp,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal, color = if (isToday) Hz.text else Hz.muted, maxLines = 1)
                    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                        if (e != null) ShiftBadge(e, if (Agenda.hasPicture(e)) maxWidth else maxWidth * 0.6f)
                        else Text("–", fontSize = 18.sp, color = Hz.faint)
                    }
                    Text(e?.title ?: "frei", fontSize = if (tv) 13.sp else 10.5.sp, fontWeight = FontWeight.SemiBold, color = if (e != null) Hz.text else Hz.faint,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (e == null) " " else if (e.allDay) "ganzer Tag" else Agenda.timeText(e) + if (s.size > 1) " +${s.size - 1}" else "",
                        fontSize = if (tv) 11.sp else 9.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // on the TV every day takes the focus, so the remote can scroll through the weeks
            if (tv) Focusable({}, Modifier.weight(1f), shape = shape, focusScale = 1.04f) { cell(it) }
            else Box(Modifier.weight(1f)) { cell(false) }
        }
    }
}
