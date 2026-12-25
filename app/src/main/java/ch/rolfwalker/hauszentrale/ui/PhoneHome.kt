package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.home.House
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz

/** Phone and tablet: the same house overview without the app row. */
@Composable
fun PhoneHome(house: House, nav: (Screen) -> Unit) {
    val landscape = ch.rolfwalker.hauszentrale.data.Settings.landscape
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    val flights by ch.rolfwalker.hauszentrale.home.Flights.state.collectAsStateWithLifecycle()
    val travel by ch.rolfwalker.hauszentrale.home.Travel.state.collectAsStateWithLifecycle()
    val nhl by ch.rolfwalker.hauszentrale.home.Nhl.state.collectAsStateWithLifecycle()
    val hockey by ch.rolfwalker.hauszentrale.home.Hockey.state.collectAsStateWithLifecycle()
    val shop by ch.rolfwalker.hauszentrale.home.Poschte.state.collectAsStateWithLifecycle()
    val lights by ch.rolfwalker.hauszentrale.home.Lamps.state.collectAsStateWithLifecycle()
    val bdays by ch.rolfwalker.hauszentrale.home.Birthdays.state.collectAsStateWithLifecycle()
    val speakers by ch.rolfwalker.hauszentrale.home.Speakers.state.collectAsStateWithLifecycle()
    if (landscape) LandscapeBackground(house.weather)
    BoxWithConstraints(
        Modifier.fillMaxSize().then(if (landscape) Modifier.background(Hz.ground.copy(alpha = 0.35f)) else Modifier.background(Hz.ground)).drawBehind {
            if (landscape) return@drawBehind
            drawRect(Brush.radialGradient(listOf(Hz.accent.copy(alpha = 0.28f), Color.Transparent), Offset(size.width * 0.1f, 0f), size.width * 0.9f))
            drawRect(Brush.radialGradient(listOf(Hz.deepBlue.copy(alpha = 0.45f), Color.Transparent), Offset(size.width, size.height * 0.5f), size.width * 0.8f))
        },
    ) {
        val wide = maxWidth > 700.dp
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Hauszentrale", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 24.sp, color = Hz.text, modifier = Modifier.weight(1f))
                Focusable({ nav(Screen.Settings) }, shape = CircleShape) {
                    Icon(Icons.Outlined.Settings, "Einstellungen", tint = Hz.text, modifier = Modifier.padding(10.dp).size(22.dp))
                }
            }
            val n = ch.rolfwalker.hauszentrale.home.HouseMonitor.shown(house.alerts).size
            if (ch.rolfwalker.hauszentrale.data.Settings.alertChip && (house.servers.isNotEmpty() || house.synology.configured || house.network.configured || house.robot.configured)) Focusable({ nav(Screen.Alerts) }, shape = RoundedCornerShape(50)) {
                Pill(if (n == 0) "Alles in Ordnung" else if (n == 1) "1 Warnung" else "$n Warnungen", n > 0)
            }
            val pickups by ch.rolfwalker.hauszentrale.home.Waste.state.collectAsStateWithLifecycle()
            val agenda by ch.rolfwalker.hauszentrale.home.Agenda.state.collectAsStateWithLifecycle()
            var wasteOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            ch.rolfwalker.hauszentrale.home.Waste.upcoming(1).firstOrNull()?.let { p -> Focusable({ wasteOpen = true }, shape = RoundedCornerShape(50)) { WastePill(p) } }
            if (wasteOpen) WasteDialog { wasteOpen = false }
            AnnounceCard(Modifier.fillMaxWidth())
            KitchenTimerCard(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (ch.rolfwalker.hauszentrale.data.Settings.flipClock) FlipClock(if (wide) 100.dp else 54.dp) else AnalogClock(if (wide) 200.dp else 130.dp)
                Focusable({ nav(Screen.Weather) }, Modifier.weight(1f)) { WeatherCard(house.weather, Modifier.fillMaxWidth()) }
            }
            val cards: List<@Composable (Modifier) -> Unit> = listOf<@Composable (Modifier) -> Unit>(
                { m -> Focusable({ nav(if (house.servers.isNotEmpty()) Screen.Proxmox else Screen.Settings) }, m) { f -> ProxmoxCard(house, f, Modifier.fillMaxWidth()) } },
                { m -> Focusable({ nav(if (house.synology.configured) Screen.Synology else Screen.Settings) }, m) { f -> SynologyCard(house, f, Modifier.fillMaxWidth()) } },
                { m -> Focusable({ nav(if (house.robot.configured) Screen.Robot else Screen.Settings) }, m) { f -> RobotCard(house, f, Modifier.fillMaxWidth()) } },
                { m -> Focusable({ nav(if (house.network.configured) Screen.Network else Screen.Settings) }, m) { f -> NetworkCard(house, f, Modifier.fillMaxWidth().height(150.dp)) } },
            ) + listOf<@Composable (Modifier) -> Unit>({ m -> Focusable({ nav(Screen.Travel) }, m) { f -> TravelCard(travel, f, Modifier.fillMaxWidth()) } }) + (if (flights.configured) listOf<@Composable (Modifier) -> Unit>({ m -> Focusable({ nav(Screen.Flights) }, m) { f -> FlightCard(flights, f, Modifier.fillMaxWidth()) } }) else emptyList<@Composable (Modifier) -> Unit>()) +
                (if (nhl.configured) listOf<@Composable (Modifier) -> Unit>({ m -> Focusable({ nav(Screen.Nhl) }, m) { f -> HockeyCard(nhl, f, Modifier.fillMaxWidth()) } }) else emptyList<@Composable (Modifier) -> Unit>()) +
                (if (hockey.configured) listOf<@Composable (Modifier) -> Unit>({ m -> Focusable({ nav(Screen.Hockey) }, m) { f -> HockeyCard(hockey, f, Modifier.fillMaxWidth()) } }) else emptyList<@Composable (Modifier) -> Unit>()) +
                (if (lights.configured) listOf<@Composable (Modifier) -> Unit>({ m -> Focusable({ nav(Screen.Lights) }, m) { f -> LightCard(lights, f, Modifier.fillMaxWidth()) } }) else emptyList<@Composable (Modifier) -> Unit>()) +
                (if (speakers.speakers.isNotEmpty()) listOf<@Composable (Modifier) -> Unit>({ m -> Focusable({ nav(Screen.Speakers) }, m) { f -> SpeakerCard(speakers, f, Modifier.fillMaxWidth()) } }) else emptyList<@Composable (Modifier) -> Unit>()) +
                (if (shop.configured) listOf<@Composable (Modifier) -> Unit>({ m -> Focusable({ nav(Screen.Shopping) }, m) { f -> ShoppingCard(shop, f, Modifier.fillMaxWidth()) } }) else emptyList<@Composable (Modifier) -> Unit>()) +
(if (agenda.configured) listOf<@Composable (Modifier) -> Unit>({ m -> Focusable({ nav(Screen.Agenda) }, m) { f -> AgendaCard(agenda, f, Modifier.fillMaxWidth()) } }) else emptyList<@Composable (Modifier) -> Unit>()) +
                (if (bdays.configured) listOf<@Composable (Modifier) -> Unit>({ m -> Focusable({ nav(Screen.Birthdays) }, m) { f -> BirthdayCard(bdays, f, Modifier.fillMaxWidth()) } }) else emptyList<@Composable (Modifier) -> Unit>())
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { cards.forEach { it(Modifier.weight(1f)) } }
            else cards.forEach { it(Modifier.fillMaxWidth()) }
            Text("aktualisiert ${Fmt.time(house.updatedAt)}", fontSize = 11.sp, color = Hz.faint)
            Spacer(Modifier.height(8.dp))
        }
    }
    }
}
