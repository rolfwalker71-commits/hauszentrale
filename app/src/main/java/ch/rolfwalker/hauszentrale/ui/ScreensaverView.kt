package ch.rolfwalker.hauszentrale.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.SportsHockey
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Departure
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.home.RobotState
import ch.rolfwalker.hauszentrale.home.Travel
import ch.rolfwalker.hauszentrale.home.Waste
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.delay
import java.time.LocalDate

private val Amber = Color(0xFFF2A35C)
private val Yellow = Color(0xFFFFD75A)
private val Board = Color(0xE60D1016)

/** One card on the right: symbol, title, a big value and one line of plain text. */
private data class Note(val icon: ImageVector, val title: String, val value: String?, val text: String, val color: Color,
    val teams: Pair<ch.rolfwalker.hauszentrale.home.HTeam, ch.rolfwalker.hauszentrale.home.HTeam>? = null, val shift: ch.rolfwalker.hauszentrale.home.CalEvent? = null)

/**
 * Screensaver in railway-station style: the mountain landscape of the hour and weather, a flip clock, a departure
 * board with the next departures of all stations (times flip over like the clock) and, beside it, cards for the
 * Gotthard, weather warnings, waste collection, homelab warnings and the robot. Everything drifts a few dp every
 * two minutes so nothing burns into the screen.
 */
@Composable
fun ScreensaverContent() {
    val house by HouseMonitor.state.collectAsStateWithLifecycle()
    val travel by Travel.state.collectAsStateWithLifecycle()
    val pickups by Waste.state.collectAsStateWithLifecycle()
    val hockey by ch.rolfwalker.hauszentrale.home.Hockey.state.collectAsStateWithLifecycle()
    val nhl by ch.rolfwalker.hauszentrale.home.Nhl.state.collectAsStateWithLifecycle()
    val bdays by ch.rolfwalker.hauszentrale.home.Birthdays.state.collectAsStateWithLifecycle()
    val agenda by ch.rolfwalker.hauszentrale.home.Agenda.state.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(15_000); now = System.currentTimeMillis() } }
    val pos = ((now / 120_000) % 9).toInt()
    val dx by animateDpAsState((10 * ((pos % 3) - 1)).dp, tween(4000), label = "dx")
    val dy by animateDpAsState((6 * ((pos / 3) - 1)).dp, tween(4000), label = "dy")
    val shadow = TextStyle(shadow = Shadow(Color(0xAA000000), blurRadius = 18f))

    val reach = now + Settings.travelMinutes * 60_000L
    val deps = travel.boards.flatMap { b -> b.departures.map { it to b.station } }
        .filter { (d, _) -> d.real >= reach - 60_000 }.sortedBy { it.first.real }.take(5)

    val notes = buildList {
        // a game of the team today, or running: first, it is what people want to know tonight.
        // Nashville keeps a result only for the morning after, also of a game that began before midnight
        listOf(hockey to "Hockey", nhl to "NHL").forEach { (st, name) -> st.game?.takeIf { st.hot || it.date == java.time.LocalDate.now().toString() || (st === nhl && it.finished) }?.let { g ->
            add(Note(
                Icons.Outlined.SportsHockey,
                if (g.live) "$name live" else if (g.finished) name else "$name " + hockeyDay(g.date),
                if (g.live || g.finished) "${g.home.team.abbr} ${g.score ?: "0:0"} ${g.away.team.abbr}" else g.time,
                if (g.live) listOfNotNull(g.period, g.clock).joinToString(" · ").ifBlank { "läuft" }
                else if (g.finished) st.note ?: g.periods.joinToString("  ") { "${it.first}:${it.second}" }.ifBlank { "Schlussresultat" }
                else (if (g.isHome) "gegen " + g.away.team.name else "in " + g.home.team.name),
                if (g.live) Hz.accent else Hz.blue,
                teams = g.home.team to g.away.team,
            ))
        } }
        if (travel.trafficConfigured && travel.trafficAt > 0) {
            val g = travel.gotthard
            add(
                if (g == null) Note(Icons.Outlined.DirectionsCar, "Gotthard", "frei", "Kein Stau vor dem Tunnel", Hz.okText)
                else Note(
                    Icons.Outlined.DirectionsCar, "Gotthard",
                    g.delayMin?.let { "+" + Fmt.minutes(it) } ?: g.jamKm?.let { Fmt.km(it).substringBefore(" (") + " Stau" } ?: "Behinderung",
                    listOfNotNull(g.jamKm?.takeIf { g.delayMin != null }?.let { Fmt.km(it).substringBefore(" (") + " Stau" }, g.road).joinToString(" · ").ifBlank { "vor dem Strassentunnel" },
                    if ((g.delayMin ?: 0) >= 30) Hz.warn else Amber,
                ),
            )
        }
        travel.relevantWarnings.sortedByDescending { it.level }.let { ws ->
            ws.firstOrNull()?.let { w ->
                add(Note(Icons.Outlined.Warning, "${w.name} Stufe ${w.level}", null,
                    (w.to?.let { "bis " + Fmt.dayClock(it) } ?: "MeteoSchweiz") + ws.drop(1).joinToString("") { " · dazu ${it.name} ${it.level}" }, warnColor(w.level)))
            }
        }
        // birthdays: today (or tomorrow from 18:00) high up in pink; otherwise the next ones of the coming week further down
        val bToday = java.time.LocalDate.now()
        val bSoon = bdays.list.sortedBy { it.daysUntil(bToday) }.filter { it.daysUntil(bToday) <= 7 }
        run {
            val evening = java.time.LocalTime.now().hour >= 18
            val hot = bSoon.filter { it.daysUntil(bToday) == 0 || (evening && it.daysUntil(bToday) == 1) }
            hot.firstOrNull()?.let { b ->
                val same = hot.filter { it.daysUntil(bToday) == b.daysUntil(bToday) }
                add(Note(Icons.Outlined.Cake, if (b.daysUntil(bToday) == 0) "Geburtstag heute" else "Geburtstag morgen", null,
                    same.joinToString(", ") { ch.rolfwalker.hauszentrale.home.Birthdays.line(it, bToday) }, Pink))
            }
        }
        if (Settings.calNotes && agenda.configured) {
            val td = java.time.LocalDate.now(); val late = java.time.LocalTime.now().hour >= 18
            val day = if (late) td.plusDays(1) else td
            if (ch.rolfwalker.hauszentrale.home.Agenda.hasShifts()) ch.rolfwalker.hauszentrale.home.Agenda.shiftsOn(day, agenda).firstOrNull()?.let { e ->
                val look = ch.rolfwalker.hauszentrale.home.Agenda.look(e)
                add(Note(Icons.Outlined.CalendarMonth, ch.rolfwalker.hauszentrale.home.Agenda.shiftName() + if (late) " morgen" else " heute", if (ch.rolfwalker.hauszentrale.home.Agenda.hasPicture(e)) null else look.symbol,
                    e.title + if (e.allDay) "" else " · " + ch.rolfwalker.hauszentrale.home.Agenda.timeText(e), Color(look.color), shift = e.takeIf { ch.rolfwalker.hauszentrale.home.Agenda.hasPicture(it) }))
            }
            val evs = ch.rolfwalker.hauszentrale.home.Agenda.upcoming(1, agenda).filter { it.covers(day) }
            if (evs.isNotEmpty()) add(Note(Icons.Outlined.Event, if (late) "Termine morgen" else "Termine heute", null,
                evs.take(2).joinToString(", ") { (if (it.allDay) "" else it.start.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")) + " ") + it.title } + if (evs.size > 2) " +${evs.size - 2}" else "",
                Color(0xFF8CB4FF)))
        }
        wasteSoon(pickups)?.let { p -> add(Note(Icons.Outlined.DeleteOutline, "Abfuhr " + wasteDay(p.date).lowercase(), null, p.kinds.joinToString(", ") { it.name }, Color(0xFF78C86E))) }
        // the coming week, when nothing is due today (or tomorrow evening)
        if (none { it.icon == Icons.Outlined.Cake }) bSoon.filter { it.daysUntil(bToday) > 0 }.takeIf { it.isNotEmpty() }?.let { l ->
            add(Note(Icons.Outlined.Cake, "Geburtstage", null,
                l.take(2).joinToString(", ") { it.name + " " + birthdayWhen(it, bToday) } + if (l.size > 2) " +${l.size - 2}" else "", Color(0xFFFAB9D2)))
        }
        val shownAlerts = ch.rolfwalker.hauszentrale.home.HouseMonitor.shown(house.alerts)
        shownAlerts.firstOrNull()?.let { a ->
            add(Note(Icons.Outlined.Dns, if (shownAlerts.size == 1) "1 Hauswarnung" else "${shownAlerts.size} Hauswarnungen", null, a.title, Hz.warn))
        }
        house.robot.data?.let { r ->
            if (r.state !in setOf(RobotState.CHARGING, RobotState.DOCKED, RobotState.STANDBY, RobotState.SLEEP, RobotState.UNKNOWN))
                add(Note(Icons.Outlined.CleaningServices, r.name, null, r.state.label, if (r.state == RobotState.FAULT) Hz.warn else Hz.blue))
        }
    }.take(4)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        LandscapeBackground(house.weather)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x33000000), 0.4f to Color.Transparent, 1f to Color(0xC0000000))))
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = 34.dp).offset(dx, dy),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (Settings.flipClock) FlipClock(112.dp) else AnalogClock(190.dp)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Fmt.date(LocalDate.now()), fontFamily = Grotesk, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, color = Hz.text, style = shadow)
                house.weather?.let { w -> Text("  ·  ${Fmt.deg(w.temp)} ${w.text}", fontSize = 18.sp, color = Hz.text.copy(alpha = 0.8f), style = shadow) }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 40.dp, vertical = 30.dp).offset(dx, dy),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom,
        ) {
            if (deps.isNotEmpty()) DepartureBoard(deps, now, Modifier.weight(1.55f))
            else Spacer(Modifier.weight(1.55f))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) { notes.forEach { NoteCard(it) } }
        }
    }
}

@Composable
private fun DepartureBoard(deps: List<Pair<Departure, String>>, now: Long, modifier: Modifier) {
    val head = TextStyle(fontSize = 10.sp, color = Color(0xFF7F8A9C), letterSpacing = 0.6.sp)
    Column(modifier.background(Board, RoundedCornerShape(12.dp)).border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(Modifier.padding(bottom = 5.dp)) {
            Text("LINIE", style = head, modifier = Modifier.width(66.dp))
            Text("ZEIT", style = head, modifier = Modifier.width(80.dp))
            Text("NACH", style = head, modifier = Modifier.weight(1f))
            Text("GL.", style = head, modifier = Modifier.width(36.dp))
            Text("IN", style = head, modifier = Modifier.width(46.dp), textAlign = TextAlign.End)
        }
        deps.forEach { (d, station) ->
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF1D222B)))
            Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(66.dp)) {
                    Text(d.line.removePrefix("Bus "), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1,
                        modifier = Modifier.background(lineColor(d).copy(alpha = 0.9f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                }
                Box(Modifier.width(80.dp)) { FlipText(Fmt.clock(d.at)) }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(d.to, fontSize = 15.sp, color = if (d.cancelled) Hz.muted else Color(0xFFE8ECF2), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                            textDecoration = if (d.cancelled) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
                        if (d.delayMin > 0) Text("  +${d.delayMin}'", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Amber)
                    }
                    if (Settings.travelStations.size > 1) Text("ab " + station.substringAfter(", "), fontSize = 10.sp, color = Color(0xFF7F8A9C), maxLines = 1)
                }
                Text(d.platform.orEmpty(), fontSize = 13.sp, color = Color(0xFF8E98AA), modifier = Modifier.width(36.dp))
                Text(
                    if (d.cancelled) "fällt aus" else countdown(d, now).removePrefix("in "), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    color = if (d.cancelled) Hz.warn else Color(0xFF5FD39A), modifier = Modifier.width(46.dp), textAlign = TextAlign.End, maxLines = 1,
                )
            }
        }
    }
}

/** A time on a dark plate in yellow; when it changes, the new one flips in from above like a split-flap display. */
@Composable
private fun FlipText(text: String) {
    AnimatedContent(text, transitionSpec = { slideInVertically(tween(450)) { -it } togetherWith slideOutVertically(tween(450)) { it } }, label = "flip") { t ->
        Box(Modifier.clip(RoundedCornerShape(4.dp)).background(Color(0xFF1C222C)).padding(horizontal = 5.dp, vertical = 1.dp)) {
            Text(t, fontSize = 15.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = Yellow)
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) { Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF0B0E13))) }
        }
    }
}

@Composable
private fun NoteCard(n: Note) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xC70E121A), RoundedCornerShape(12.dp)).border(1.dp, n.color.copy(alpha = 0.55f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (n.teams != null) Row(verticalAlignment = Alignment.CenterVertically) {
            TeamLogo(n.teams.first, 36.dp); Spacer(Modifier.width(4.dp)); TeamLogo(n.teams.second, 36.dp)
        } else if (n.shift != null) ShiftBadge(n.shift, 44.dp)
        else Box(Modifier.size(34.dp).background(n.color.copy(alpha = 0.16f), RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
            Icon(n.icon, null, tint = n.color, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(n.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (n.value == null) n.color else Hz.text, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                n.value?.let { Text("  $it", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = n.color, maxLines = 1) }
            }
            Text(n.text, fontSize = 12.sp, color = Color(0xFFC9D0DB), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
