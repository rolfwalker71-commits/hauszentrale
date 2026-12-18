package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SportsHockey
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.home.HGame
import ch.rolfwalker.hauszentrale.home.HTeam
import ch.rolfwalker.hauszentrale.home.Hockey
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayName = DateTimeFormatter.ofPattern("EE", Locale.GERMAN)
private val dayDate = DateTimeFormatter.ofPattern("dd.MM.yyyy")

/** "heute", "morgen" or "Sa 20.12.2026". */
internal fun hockeyDay(date: String, short: Boolean = false): String {
    val d = runCatching { LocalDate.parse(date) }.getOrNull() ?: return date
    val today = LocalDate.now()
    return when (d) {
        today -> "heute"
        today.plusDays(1) -> "morgen"
        today.minusDays(1) -> "gestern"
        else -> d.format(dayName).removeSuffix(".") + if (short) "" else " " + d.format(dayDate)
    }
}

/** Short line for the header pill and the screensaver: "HCAP – EVZ 2:1 · 2. Drittel" or "heute 19:45 gegen EVZ". */
internal fun hockeyLine(st: Hockey.State): String? {
    val g = st.game ?: return null
    val opp = st.opponent?.abbr ?: "?"
    val vs = if (g.isHome) "gegen $opp" else "in $opp"
    return when {
        g.live -> "${g.home.team.abbr} ${g.score ?: "0:0"} ${g.away.team.abbr}" + (g.periodShort?.let { " · $it Drittel" } ?: "")
        g.finished -> "${g.home.team.abbr} ${g.score.orEmpty()} ${g.away.team.abbr}" + decision(g).let { if (it.isBlank()) "" else " $it" }
        else -> listOfNotNull(hockeyDay(g.date, short = true), g.time).joinToString(" ") + " $vs"
    }
}

private fun decision(g: HGame) = when (g.decision) { "overtime" -> "n.V."; "shootout" -> "n.P."; else -> "" }

@Composable
fun TeamLogo(team: HTeam?, size: Dp) {
    val version by ch.rolfwalker.hauszentrale.net.Logos.version.collectAsStateWithLifecycle()
    val logo = remember(team?.logo, version) { ch.rolfwalker.hauszentrale.net.Logos.get(team?.logo) }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (logo != null) Image(logo, team?.name, Modifier.fillMaxSize())
        else Box(Modifier.fillMaxSize().background(team?.color?.let { Color(it) } ?: Color(0x22FFFFFF), CircleShape), contentAlignment = Alignment.Center) {
            Text(team?.abbr.orEmpty(), fontSize = (size.value / 4).sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
        }
    }
}

@Composable
fun HockeyPill(st: Hockey.State) {
    val live = st.game?.live == true
    val c = if (live) Hz.accent else Color(0x30FFFFFF)
    Row(
        Modifier.background(if (live) Hz.accent.copy(alpha = 0.16f) else Color(0x14FFFFFF), RoundedCornerShape(50)).border(1.dp, c, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (live) { Dot(Hz.warn); Spacer(Modifier.width(6.dp)) }
        else { Icon(Icons.Outlined.SportsHockey, null, tint = Hz.blue, modifier = Modifier.size(13.dp)); Spacer(Modifier.width(6.dp)) }
        // only today's game is news on the start page; otherwise just the team
        val text = if (st.hot || st.game?.date == LocalDate.now().toString()) hockeyLine(st) else st.team?.abbr ?: "Hockey"
        Text(text ?: "Hockey", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text, maxLines = 1)
    }
}

@Composable
fun HockeyScreen(tv: Boolean, onBack: () -> Unit) {
    DisposableEffect(Unit) { Hockey.acquireView(); onDispose { Hockey.releaseView() } }
    val st by Hockey.state.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(onBack = onBack)
    val box = Modifier.background(Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(14.dp)
    Page(st.team?.name ?: "Hockey", onBack, tv) {
        if (!st.configured) { Text("Noch nicht eingerichtet: Einstellungen → Hockey.", fontSize = 13.sp, color = Hz.muted); return@Page }
        st.error?.let { Text(it, fontSize = 12.sp, color = Hz.warnText, modifier = Modifier.padding(bottom = 6.dp)) }
        if (st.updatedAt == 0L && st.error == null) { Text("Lade …", fontSize = 13.sp, color = Hz.muted); return@Page }
        val content: @Composable (Modifier) -> Unit = { m ->
            Column(m, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                GameCard(st, box)
                if (st.games.isNotEmpty()) Column(box, verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("NÄCHSTE SPIELE", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp, color = Hz.muted)
                    st.games.filter { it.status != "finished" }.take(5).forEach { r ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(hockeyDay(r.date), fontSize = 12.sp, color = Hz.text, modifier = Modifier.width(150.dp))
                            Text(r.time.orEmpty(), fontSize = 12.sp, color = Hz.muted, modifier = Modifier.width(46.dp))
                            TeamLogo(r.opp, 20.dp); Spacer(Modifier.width(8.dp))
                            Text((if (r.isHome) "gegen " else "in ") + r.opp.name, fontSize = 12.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (tv) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            content(Modifier.weight(1.35f).fillMaxHeight())
            Standings(st, box.then(Modifier.weight(1f)))
        } else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content(Modifier.fillMaxWidth())
            Standings(st, box.then(Modifier.fillMaxWidth()))
        }
    }
}

@Composable
private fun GameCard(st: Hockey.State, box: Modifier) {
    val g = st.game
    Column(box.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val label = when {
            g == null -> "KEIN SPIEL ANGESETZT"
            g.live -> if (g.status == "intermission") "PAUSE" else "LIVE"
            g.finished -> "SCHLUSS" + decision(g).let { if (it.isBlank()) "" else " $it" }
            else -> (hockeyDay(g.date) + (g.time?.let { ", $it" } ?: "")).uppercase()
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (g?.live == true) { Dot(Hz.warn, 8.dp); Spacer(Modifier.width(7.dp)) }
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, color = if (g?.live == true) Hz.warnText else Hz.muted)
            Spacer(Modifier.weight(1f))
            g?.arena?.let { Text(it, fontSize = 10.sp, color = Hz.faint, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (g == null) return@Column
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Side(g.home.team, Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(170.dp)) {
                Text(g.score ?: (g.time ?: "–"), fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 48.sp, color = Hz.text, maxLines = 1)
                val sub = when {
                    g.live -> listOfNotNull(g.period, g.clock).joinToString(" · ")
                    g.finished -> g.periods.joinToString("  ") { "${it.first}:${it.second}" }
                    else -> if (g.isHome) "Heimspiel" else "Auswärts"
                }
                Text(sub, fontSize = 12.sp, color = Hz.muted, maxLines = 1)
                g.powerplay?.let { Text(it, fontSize = 11.sp, color = Hz.accent, maxLines = 1) }
            }
            Side(g.away.team, Modifier.weight(1f))
        }
        g.lastEvent?.takeIf { g.live || g.finished }?.let { e ->
            val what = when (e.type) { "goal" -> "Tor"; "penalty" -> "Strafe"; "period_end" -> "Drittelsende"; else -> "Penalty" }
            Text(
                listOfNotNull(what + (e.team?.let { " $it" } ?: ""), e.player, e.score, listOfNotNull(e.period, e.time).joinToString(" ").takeIf { it.isNotBlank() }).joinToString(" · "),
                fontSize = 12.sp, color = Hz.text.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (st.form.isNotEmpty() || st.rank != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            st.rank?.let { Text("Rang $it" + (st.points?.let { p -> " · $p Punkte" } ?: "") + (st.gamesPlayed?.let { n -> " aus $n Spielen" } ?: ""), fontSize = 11.sp, color = Hz.muted) }
            Spacer(Modifier.width(6.dp))
            st.form.takeLast(5).forEach { r ->
                val win = r.startsWith("W")
                Text(r, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.Black, modifier = Modifier.background(if (win) Hz.ok else Color(0xFFB0B8C4), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
            }
        }
    }
}

@Composable
private fun Side(t: HTeam, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TeamLogo(t, 64.dp)
        Text(t.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
private fun Standings(st: Hockey.State, modifier: Modifier) {
    if (st.standings.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row {
            Text("TABELLE", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp, color = Hz.muted, modifier = Modifier.weight(1f))
            Text("Sp", fontSize = 10.sp, color = Hz.faint, modifier = Modifier.width(30.dp), textAlign = TextAlign.End)
            Text("TD", fontSize = 10.sp, color = Hz.faint, modifier = Modifier.width(38.dp), textAlign = TextAlign.End)
            Text("Pkt", fontSize = 10.sp, color = Hz.faint, modifier = Modifier.width(38.dp), textAlign = TextAlign.End)
        }
        st.standings.forEach { s ->
            Row(
                Modifier.fillMaxWidth().background(if (s.fav) Hz.accent.copy(alpha = 0.18f) else Color.Transparent, RoundedCornerShape(5.dp)).padding(horizontal = 4.dp).height(22.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${s.rank}", fontSize = 11.sp, color = Hz.muted, modifier = Modifier.width(22.dp))
                TeamLogo(HTeam(s.id, s.abbr, s.abbr, s.logo, null), 16.dp); Spacer(Modifier.width(7.dp))
                Text(s.abbr, fontSize = 12.sp, fontWeight = if (s.fav) FontWeight.Bold else FontWeight.Normal, color = Hz.text, modifier = Modifier.weight(1f))
                Text("${s.gp}", fontSize = 11.sp, color = Hz.muted, modifier = Modifier.width(30.dp), textAlign = TextAlign.End)
                Text((if (s.gd > 0) "+" else "") + s.gd, fontSize = 11.sp, color = Hz.muted, modifier = Modifier.width(38.dp), textAlign = TextAlign.End)
                Text("${s.pts}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.width(38.dp), textAlign = TextAlign.End)
            }
            if (s.breakAfter) Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).height(1.dp).background(Color(0x40FFFFFF)))
        }
    }
}

/** Phone and tablet: the game of the day or the next one. */
@Composable
fun HockeyCard(st: Hockey.State, focused: Boolean, modifier: Modifier = Modifier) {
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.SportsHockey, st.team?.name ?: "Hockey", tag = st.rank?.let { "Rang $it" })
        Row(verticalAlignment = Alignment.CenterVertically) {
            TeamLogo(st.game?.home?.team, 34.dp)
            Text(hockeyLine(st) ?: st.error ?: "Kein Spiel angesetzt", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 2,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
            TeamLogo(st.game?.away?.team, 34.dp)
        }
    }
}
