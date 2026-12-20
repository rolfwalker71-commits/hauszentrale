package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.SportsHockey
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Hockey
import ch.rolfwalker.hauszentrale.home.Poschte
import ch.rolfwalker.hauszentrale.home.TravelState
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import java.time.LocalDate

/** Card frame of the TV start page row (same look as the house cards, a little tighter). */
@Composable
private fun TvCard(focused: Boolean, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.background(if (focused) Color(0xE62C3542) else Hz.glass, RoundedCornerShape(14.dp))
            .border(1.dp, Hz.glassBorder, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        content = content,
    )
}

/** Next departures (what can still be reached on foot) and the Gotthard. */
@Composable
fun TvTravelCard(st: TravelState, focused: Boolean, modifier: Modifier) {
    val now = rememberMinute()
    TvCard(focused, modifier) {
        CardHeader(Icons.Outlined.Train, "Unterwegs (+30' ab jetzt)")
        // start page: only departures at least 30 minutes from now (the full board shows the rest)
        val reach = now + maxOf(Settings.travelMinutes, 30) * 60_000L
        val deps = st.boards.flatMap { it.departures }.filter { !it.cancelled && it.real >= reach }.sortedBy { it.real }.take(3)
        if (deps.isEmpty()) Text(if (st.boardsAt == 0L) "Wird geladen …" else "Keine Abfahrten ab 30 Min", fontSize = 11.sp, color = Hz.muted)
        deps.forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.line, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Clip,
                    modifier = Modifier.width(44.dp).background(lineColor(d).copy(alpha = 0.85f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
                Spacer(Modifier.width(6.dp))
                Text(d.to, fontSize = 11.5.sp, color = Hz.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (d.delayMin > 0) Text("+${d.delayMin} ", fontSize = 10.5.sp, color = Hz.warn)
                Text(countdown(d, now), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Hz.okText)
            }
        }
        if (st.trafficConfigured && st.trafficAt > 0) {
            val g = st.gotthard
            Text(
                "Gotthard: " + when { g == null -> "kein Stau"; g.delayMin != null -> "+" + Fmt.minutes(g.delayMin); g.jamKm != null -> Fmt.km(g.jamKm).substringBefore(" (") + " Stau"; else -> "Behinderung" },
                fontSize = 10.5.sp, color = if (g == null) Hz.muted else Hz.accent, maxLines = 1,
            )
        }
    }
}

/** The team's game of the day, live score or the next game, with both logos. */
@Composable
fun TvHockeyCard(st: Hockey.State, focused: Boolean, modifier: Modifier) {
    TvCard(focused, modifier) {
        val g = st.game
        CardHeader(Icons.Outlined.SportsHockey, st.team?.abbr?.let { "Hockey · $it" } ?: "Hockey", tag = st.rank?.let { "Rang $it" })
        if (g == null) { Text(st.error ?: if (st.updatedAt == 0L) "Wird geladen …" else "Kein Spiel angesetzt", fontSize = 11.sp, color = if (st.error != null) Hz.warnText else Hz.muted, maxLines = 2); return@TvCard }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TeamLogo(g.home.team, 62.dp)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (g.live || g.finished) g.score ?: "0:0" else g.time ?: "–",
                    fontFamily = Grotesk, fontWeight = FontWeight.ExtraBold, fontSize = 32.sp, color = if (g.live) Hz.accent else Hz.text, maxLines = 1,
                )
            }
            TeamLogo(g.away.team, 62.dp)
        }
        val line = when {
            g.live -> listOfNotNull(if (g.status == "intermission") "Pause" else "Live", g.period, g.clock).joinToString(" · ")
            g.finished -> "Schluss" + when (g.decision) { "overtime" -> " n.V."; "shootout" -> " n.P."; else -> "" } + " · " + hockeyDay(g.date)
            else -> hockeyDay(g.date) + " · " + (if (g.isHome) "gegen " + g.away.team.abbr else "in " + g.home.team.abbr)
        }
        Text(line, fontSize = 11.sp, color = if (g.live) Hz.warnText else if (g.date == LocalDate.now().toString()) Hz.text else Hz.muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

/** How much is on the shopping list, with the first articles. */
@Composable
fun TvShoppingCard(st: Poschte.State, focused: Boolean, modifier: Modifier) {
    TvCard(focused, modifier) {
        CardHeader(Icons.Outlined.ShoppingCart, "Einkauf", warnings = 0)
        when {
            st.error != null -> Text(st.error, fontSize = 11.sp, color = Hz.warnText, maxLines = 2)
            st.updatedAt == 0L -> Text("Wird geladen …", fontSize = 11.sp, color = Hz.muted)
            st.open == 0 -> Text("Alles eingekauft", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.okText)
            else -> {
                Row(verticalAlignment = Alignment.Bottom) {
                    BigNumber("${st.open}", size = 24)
                    Text(" offen" + if (st.urgent > 0) " · ${st.urgent} dringend" else "", fontSize = 11.sp, color = if (st.urgent > 0) Hz.warnText else Hz.muted, modifier = Modifier.padding(bottom = 3.dp))
                }
                Text(st.lists.flatMap { it.items }.take(8).joinToString(", ") { it.name }, fontSize = 11.sp, color = Hz.text.copy(alpha = 0.8f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
