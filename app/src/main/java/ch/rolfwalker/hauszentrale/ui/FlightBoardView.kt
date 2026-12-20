package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FlightLand
import androidx.compose.material.icons.outlined.FlightTakeoff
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.home.AirportBoard
import ch.rolfwalker.hauszentrale.home.BoardRow
import ch.rolfwalker.hauszentrale.home.Flights
import ch.rolfwalker.hauszentrale.home.Plane
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.delay

/** Amber of the old split-flap boards. */
private val Amber = Color(0xFFFFC233)

/**
 * Arrivals and departures around an airport, live from the Überflug server: what it sees in the air and on the ground
 * nearby, not a timetable. Refreshed every 30 s while shown; a row opens the follow view.
 */
@Composable
fun FlightBoard(icao: String, tv: Boolean, onPick: (BoardRow) -> Unit, modifier: Modifier = Modifier) {
    var board by remember(icao) { mutableStateOf<AirportBoard?>(null) }
    var error by remember(icao) { mutableStateOf<String?>(null) }
    LaunchedEffect(icao) {
        while (true) {
            runCatching { Flights.board(icao) }.onSuccess { board = it; error = null }.onFailure { error = it.message ?: "Fehler" }
            delay(30_000)
        }
    }
    val b = board
    Column(modifier) {
        when {
            b == null && error != null -> Text(error ?: "", fontSize = 13.sp, color = Hz.warnText)
            b == null -> Text("Tafel wird geladen …", fontSize = 13.sp, color = Hz.muted)
            else -> {
                val cols: @Composable (Modifier, Modifier) -> Unit = { a, d ->
                    BoardColumn("Ankünfte", Icons.Outlined.FlightLand, b.arrivals, arrival = true, tv, onPick, a)
                    BoardColumn("Abflüge", Icons.Outlined.FlightTakeoff, b.departures, arrival = false, tv, onPick, d)
                }
                if (tv) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    cols(Modifier.weight(1f).fillMaxHeight(), Modifier.weight(1f).fillMaxHeight())
                } else Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    cols(Modifier.weight(1f).fillMaxWidth(), Modifier.weight(1f).fillMaxWidth())
                }
                Spacer(Modifier.padding(top = 6.dp))
                Text(
                    "${b.name} (${b.icao}) · live aus dem Luftraum um den Flughafen, kein Flugplan" +
                        (b.at?.let { " · Stand ${Fmt.clock(it)}" } ?: "") + (if (error != null) " · $error" else "") +
                        " · orange Zeiten: Schätzung von Flightradar24",
                    fontSize = 11.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun BoardColumn(title: String, icon: ImageVector, rows: List<BoardRow>, arrival: Boolean, tv: Boolean, onPick: (BoardRow) -> Unit, modifier: Modifier) {
    Column(modifier.background(Color(0xFF0E1218), RoundedCornerShape(14.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(14.dp)).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)) {
            Icon(icon, null, tint = Amber, modifier = Modifier.padding(end = 8.dp))
            Text(title.uppercase(), fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Amber, letterSpacing = 2.sp)
            Spacer(Modifier.weight(1f))
            Text("Zeit   Flug   ${if (arrival) "von" else "nach"}", fontSize = 11.sp, color = Hz.faint)
        }
        if (rows.isEmpty()) Text(if (arrival) "Gerade keine Ankünfte im Anflug" else "Gerade keine Abflüge", fontSize = 13.sp, color = Hz.muted, modifier = Modifier.padding(6.dp))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(rows, key = { it.hex + it.status }) { r ->
                Focusable({ onPick(r) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), focusScale = 1.01f) { f ->
                    BoardLine(r, arrival, f, tv)
                }
            }
        }
    }
}

/** Status in words, as on a real board. */
private fun statusText(r: BoardRow, arrival: Boolean): Pair<String, Color> = when (r.status) {
    "landing" -> (r.minutes?.takeIf { it >= 1 }?.let { "Landet in $it Min" } ?: "Landet jetzt") to Amber
    "approach" -> (r.minutes?.let { "Anflug · $it Min" } ?: "Im Anflug") to Hz.text
    "landed" -> "Gelandet" to Hz.teal
    "taxi" -> (if (arrival) "Rollt zum Gate" else "Rollt zum Start") to Hz.muted
    "departed" -> "Gestartet" to Hz.teal
    else -> r.status to Hz.muted
}

@Composable
private fun BoardLine(r: BoardRow, arrival: Boolean, focused: Boolean, tv: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(if (focused) Color(0xFF26303C) else Color(0xFF161C24), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // the time in a dark "flap" cell
        Box(Modifier.background(Color(0xFF05070A), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 3.dp)) {
            Text(r.time?.let { Fmt.clock(it) } ?: "--:--", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = if (tv) 19.sp else 17.sp, color = if (r.fr24) Hz.accent else Amber)
        }
        Spacer(Modifier.width(10.dp))
        AirlineBadge(badgePlane(r), 28.dp)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.width(if (tv) 96.dp else 84.dp)) {
            Text(r.flight, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Hz.text, maxLines = 1)
            Text(listOfNotNull(r.airline, r.type).joinToString(" · "), fontSize = 10.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.weight(1f)) {
            Text(r.place ?: r.placeCode ?: "unbekannt", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            r.placeCode?.takeIf { r.place != null }?.let { Text(it, fontSize = 10.sp, color = Hz.muted) }
        }
        val (text, color) = statusText(r, arrival)
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
    }
}

/** Only for the logo badge: the row knows no position. */
private fun badgePlane(r: BoardRow) = Plane(
    hex = r.hex, callsign = r.callsign, flight = r.flight, reg = null, type = r.type, typeName = null, lat = 0.0, lon = 0.0, altM = null,
    onGround = false, speedKmh = null, track = null, vrateMs = null, squawk = null, category = null, military = false, emergency = null,
    distKm = 0.0, bearing = 0.0, airline = r.airline, airlineIcao = r.airlineIcao, airlineColor = r.airlineColor, airlineLogo = r.airlineLogo,
    from = null, to = null, fromName = null, toName = null,
)
