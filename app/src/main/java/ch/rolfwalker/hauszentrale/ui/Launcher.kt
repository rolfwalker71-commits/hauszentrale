package ch.rolfwalker.hauszentrale.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import ch.rolfwalker.hauszentrale.apps.AppRepo
import ch.rolfwalker.hauszentrale.apps.TvApp
import ch.rolfwalker.hauszentrale.home.House
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz

/** The TV home screen (960 × 540 dp on the Strong box). */
@Composable
fun Launcher(house: House, apps: List<TvApp>, favorites: List<TvApp>, nav: (Screen) -> Unit) {
    val ctx = LocalContext.current
    var selectedPkg by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = favorites.firstOrNull { it.packageName == selectedPkg } ?: favorites.firstOrNull()
    val bdays by ch.rolfwalker.hauszentrale.home.Birthdays.state.collectAsStateWithLifecycle()
    val agenda by ch.rolfwalker.hauszentrale.home.Agenda.state.collectAsStateWithLifecycle()
    val glow by animateColorAsState(selected?.let { Color(it.color) } ?: Hz.blue, tween(900), label = "glow")
    var menuFor by remember { mutableStateOf<TvApp?>(null) }
    val firstTile = remember { FocusRequester() }
    LaunchedEffect(favorites.isNotEmpty()) { if (favorites.isNotEmpty()) runCatching { firstTile.requestFocus() } }

    val landscape = ch.rolfwalker.hauszentrale.data.Settings.landscape
    val flights by ch.rolfwalker.hauszentrale.home.Flights.state.collectAsStateWithLifecycle()
    val travel by ch.rolfwalker.hauszentrale.home.Travel.state.collectAsStateWithLifecycle()
    Box(
        Modifier.fillMaxSize().background(Hz.ground).drawBehind {
            val w = size.width; val h = size.height
            if (landscape) return@drawBehind
            drawRect(Brush.radialGradient(listOf(glow.copy(alpha = 0.55f), glow.copy(alpha = 0.18f), Color.Transparent), Offset(w * 0.16f, h * 0.02f), w * 0.5f))
            drawRect(Brush.radialGradient(listOf(Hz.deepBlue.copy(alpha = 0.5f), Color.Transparent), Offset(w * 0.92f, h * 0.45f), w * 0.4f))
            drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.45f to Hz.ground.copy(alpha = 0.25f), 0.8f to Hz.ground.copy(alpha = 0.9f), 1f to Hz.ground))
        },
    ) {
        if (landscape) {
            LandscapeBackground(house.weather)
            Box(Modifier.fillMaxSize().drawBehind {
                drawRect(Brush.radialGradient(listOf(glow.copy(alpha = 0.30f), Color.Transparent), Offset(size.width * 0.16f, size.height * 0.02f), size.width * 0.4f))
            })
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 20.dp)) {
            // header
            Row(Modifier.height(32.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Home, null, tint = Hz.text.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text("Hauszentrale", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text.copy(alpha = 0.85f))
                Spacer(Modifier.weight(1f))
                val pickups by ch.rolfwalker.hauszentrale.home.Waste.state.collectAsStateWithLifecycle()
                var wasteOpen by remember { mutableStateOf(false) }
                wasteSoon(pickups)?.let { p ->
                    Focusable({ wasteOpen = true }, shape = RoundedCornerShape(50), focusScale = 1.06f) { WastePill(p) }
                    Spacer(Modifier.width(10.dp))
                }
                if (wasteOpen) WasteDialog { wasteOpen = false }
                if (travel.activeWarnings.isNotEmpty()) {
                    Focusable({ nav(Screen.Weather) }, shape = RoundedCornerShape(50), focusScale = 1.06f) { WarnPill(travel) }
                    Spacer(Modifier.width(10.dp))
                }
                if (flights.configured) {
                    Focusable({ nav(Screen.Flights) }, shape = RoundedCornerShape(50), focusScale = 1.06f) { FlightPill(flights) }
                    Spacer(Modifier.width(10.dp))
                }
                val n = house.alerts.size
                val anyConfigured = house.proxmox.configured || house.synology.configured || house.network.configured || house.robot.configured
                if (anyConfigured) Focusable({ nav(Screen.Alerts) }, shape = RoundedCornerShape(50), focusScale = 1.06f) {
                    Pill(if (n == 0) "Alles in Ordnung" else if (n == 1) "1 Warnung" else "$n Warnungen", n > 0)
                }
                Spacer(Modifier.width(10.dp))
                Focusable({ nav(Screen.Settings) }, shape = CircleShape, focusScale = 1.1f) { f ->
                    Icon(Icons.Outlined.Settings, "Einstellungen", tint = Hz.text, modifier = Modifier.background(if (f) Color(0x40FFFFFF) else Color(0x14FFFFFF), CircleShape).padding(6.dp).size(16.dp))
                }
            }

            // hero: selected app, clock, weather
            Box(Modifier.padding(top = 4.dp).height(200.dp).fillMaxWidth()) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("AUSGEWÄHLT", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp, color = Hz.text.copy(alpha = 0.65f))
                    Text(
                        selected?.label ?: "Hauszentrale", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 54.sp, lineHeight = 54.sp,
                        letterSpacing = (-1.5).sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        selected?.let { a -> Fmt.ago(a.lastUsed)?.let { "Zuletzt geöffnet $it" } ?: "Bereit" } ?: "Apps werden geladen …",
                        fontSize = 14.sp, color = Hz.text.copy(alpha = 0.78f),
                    )
                    if (selected != null) Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.padding(top = 4.dp)) {
                        ActionButton("Öffnen", { AppRepo.launch(ctx, selected) }, primary = true, icon = Icons.Filled.PlayArrow)
                        ActionButton("App-Info", { AppRepo.openInfo(ctx, selected.packageName) })
                    }
                }
                Spacer(Modifier.weight(1f))
                Focusable({ nav(Screen.Weather) }, Modifier.width(250.dp), focusScale = 1.03f) { WeatherCard(house.weather, Modifier.fillMaxWidth(), compact = true) }
            }
            // the clock in the middle of the screen
            Box(Modifier.align(Alignment.Center)) {
                if (ch.rolfwalker.hauszentrale.data.Settings.flipClock) FlipClock(100.dp) else AnalogClock(160.dp)
            }
            // birthdays right under the clock (just to read; the full list is on the phone and in the settings)
            if (bdays.configured) ClockBirthdays(bdays, Modifier.align(Alignment.BottomCenter))
            }

            // favourite apps
            Row(Modifier.padding(top = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                favorites.take(6).forEachIndexed { i, app ->
                    AppTile(
                        app, Modifier.weight(1f).then(if (i == 0) Modifier.focusRequester(firstTile) else Modifier),
                        onFocus = { selectedPkg = app.packageName },
                        onClick = { AppRepo.launch(ctx, app) },
                        onLongClick = { menuFor = app },
                    )
                }
                repeat((6 - favorites.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
                Focusable({ nav(Screen.AllApps) }, Modifier.weight(1f).aspectRatio(16 / 9f), shape = RoundedCornerShape(10.dp), focusScale = 1.1f) { f ->
                    Column(
                        Modifier.fillMaxSize().background(if (f) Hz.accent.copy(alpha = 0.35f) else Color(0x0FFFFFFF)).border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(10.dp)),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Outlined.Apps, null, tint = Hz.text.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
                        Text("Alle Apps", fontSize = 11.sp, color = Hz.text.copy(alpha = 0.8f))
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            // house
            Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
                Text("Dein Zuhause", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.weight(1f))
                Text("aktualisiert ${Fmt.time(house.updatedAt)}", fontSize = 9.sp, color = Hz.text.copy(alpha = 0.55f))
            }
            // Unterwegs, Hockey and Einkauf first; the Homelab cards follow and are reached by scrolling right
            val hockey by ch.rolfwalker.hauszentrale.home.Hockey.state.collectAsStateWithLifecycle()
            val shop by ch.rolfwalker.hauszentrale.home.Poschte.state.collectAsStateWithLifecycle()
            val lights by ch.rolfwalker.hauszentrale.home.Lamps.state.collectAsStateWithLifecycle()
            val showTravel = ch.rolfwalker.hauszentrale.data.Settings.travelStations.isNotEmpty() || travel.trafficConfigured
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().height(150.dp)) {
                // room around the cards inside the scroll area, so zoom and focus ring of the outer cards are not clipped
                val edge = 9.dp
                val cardW = (maxWidth - edge * 2 - 14.dp * 3) / 4
                Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    val m = Modifier.width(cardW).fillMaxHeight()
                    if (lights.configured) Focusable({ nav(Screen.Lights) }, m) { f -> LightCard(lights, f, Modifier.fillMaxSize()) }
                    if (showTravel) Focusable({ nav(Screen.Travel) }, m) { f -> TvTravelCard(travel, f, Modifier.fillMaxSize()) }
                    if (hockey.configured) Focusable({ nav(Screen.Hockey) }, m) { f -> TvHockeyCard(hockey, f, Modifier.fillMaxSize()) }
                    if (shop.configured) Focusable({ nav(Screen.Shopping) }, m) { f -> TvShoppingCard(shop, f, Modifier.fillMaxSize()) }
                    Focusable({ nav(if (house.robot.configured) Screen.Robot else Screen.Settings) }, m) { f ->
                        RobotCard(house, f, Modifier.fillMaxSize())
                    }
                    Focusable({ nav(if (house.network.configured) Screen.Network else Screen.Settings) }, m) { f ->
                        NetworkCard(house, f, Modifier.fillMaxSize())
                    }
                    Focusable({ nav(if (house.proxmox.configured) Screen.Proxmox else Screen.Settings) }, m) { f ->
                        ProxmoxCard(house, f, Modifier.fillMaxSize())
                    }
                    Focusable({ nav(if (house.synology.configured) Screen.Synology else Screen.Settings) }, m) { f ->
                        SynologyCard(house, f, Modifier.fillMaxSize())
                    }
                    if (agenda.configured && ch.rolfwalker.hauszentrale.home.Agenda.hasShifts()) Focusable({ nav(Screen.Agenda) }, m) { f -> TvShiftCard(agenda, f, Modifier.fillMaxSize()) }
                }
            }
        }
    }

    menuFor?.let { app -> AppMenu(app, isFavorite = true, onDismiss = { menuFor = null }) }
}

@Composable
fun AppTile(app: TvApp, modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit, onLongClick: () -> Unit, showLabel: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    Box(modifier) {
        Focusable(
            onClick, Modifier.fillMaxWidth().aspectRatio(16 / 9f)
                .shadow(if (focused) 18.dp else 0.dp, RoundedCornerShape(10.dp), clip = false, ambientColor = Color(app.color), spotColor = Color(app.color)),
            shape = RoundedCornerShape(10.dp), focusScale = 1.12f, onLongClick = onLongClick,
            onFocus = { focused = it; if (it) onFocus() },
        ) { f ->
            Image(app.banner, app.label, Modifier.fillMaxSize().alpha(if (f) 1f else 0.85f), contentScale = ContentScale.Crop)
        }
        if (showLabel && focused) Text(
            app.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).offset(y = 30.dp),
        )
    }
}

/** OK held on an app: sort, favourite, hide, info. */
@Composable
fun AppMenu(app: TvApp, isFavorite: Boolean, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(300.dp).background(Color(0xF2161B23), RoundedCornerShape(16.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(app.banner, null, Modifier.width(64.dp).aspectRatio(16 / 9f).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
                Spacer(Modifier.width(10.dp))
                Text(app.label, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Hz.text, maxLines = 2)
            }
            val fav = app.packageName in ch.rolfwalker.hauszentrale.data.Settings.favorites
            val items = buildList {
                if (fav && isFavorite) {
                    add("Nach links schieben" to { AppRepo.move(app.packageName, -1) })
                    add("Nach rechts schieben" to { AppRepo.move(app.packageName, 1) })
                }
                add((if (fav) "Aus Favoriten entfernen" else "Zu Favoriten hinzufügen") to { AppRepo.toggleFavorite(app.packageName); onDismiss() })
                if (!fav) add((if (app.packageName in ch.rolfwalker.hauszentrale.data.Settings.hiddenApps) "Wieder anzeigen" else "Ausblenden") to { AppRepo.toggleHidden(app.packageName); onDismiss() })
                add("App-Info" to { AppRepo.openInfo(ctx, app.packageName); onDismiss() })
                add("Schliessen" to onDismiss)
            }
            items.forEachIndexed { i, (label, action) ->
                Focusable(action, Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier), shape = RoundedCornerShape(10.dp), focusScale = 1.02f) { f ->
                    Text(label, fontSize = 13.sp, color = Hz.text, modifier = Modifier.fillMaxWidth().background(if (f) Hz.accent.copy(alpha = 0.35f) else Color(0x0FFFFFFF)).padding(horizontal = 14.dp, vertical = 10.dp))
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}
