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
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.Bedtime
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
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
                house.weather?.rainSoon()?.let { (min, snow) ->
                    Focusable({ nav(Screen.Weather) }, shape = RoundedCornerShape(50), focusScale = 1.06f) { RainPill(min, snow) }
                    Spacer(Modifier.width(10.dp))
                }
                // a lot of new snow coming in the mountains (24 h)
                house.weather?.snow?.comingTop?.takeIf { it.next24 >= 10 }?.let { s ->
                    Focusable({ nav(Screen.Weather) }, shape = RoundedCornerShape(50), focusScale = 1.06f) { SnowPill(Math.round(s.next24).toInt(), s.name) }
                    Spacer(Modifier.width(10.dp))
                }
                // moon: phase, lit share and the next full/new moon (was in the band over apps before)
                val moonMinute = remember { mutableStateOf(System.currentTimeMillis() / 600_000) }
                LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000); moonMinute.value = System.currentTimeMillis() / 600_000 } }
                remember(moonMinute.value) { ch.rolfwalker.hauszentrale.system.StatusOverlay.moonLine() }?.let { (m, line) ->
                    Focusable({ nav(Screen.Weather) }, shape = RoundedCornerShape(50), focusScale = 1.06f) { MoonLinePill(m.illum, m.waxing, line) }
                    Spacer(Modifier.width(10.dp))
                }
                if (travel.civil.any { !it.allClear }) {
                    Focusable({ nav(Screen.Travel) }, shape = RoundedCornerShape(50), focusScale = 1.06f) { CivilPill(travel) }
                    Spacer(Modifier.width(10.dp))
                }
                // weather warnings: in the left column between weather and shift (SidebarWarning)
                val lamps by ch.rolfwalker.hauszentrale.home.Lamps.state.collectAsStateWithLifecycle()
                if (lamps.configured) {
                    Focusable({ nav(Screen.Lights) }, shape = RoundedCornerShape(50), focusScale = 1.06f) { LightPill(lamps) }
                    Spacer(Modifier.width(10.dp))
                }
                if (flights.configured) {
                    Focusable({ nav(Screen.Flights) }, shape = RoundedCornerShape(50), focusScale = 1.06f) { FlightPill(flights) }
                    Spacer(Modifier.width(10.dp))
                }
                val n = ch.rolfwalker.hauszentrale.home.HouseMonitor.shown(house.alerts).size
                val anyConfigured = house.servers.isNotEmpty() || house.synology.configured || house.network.configured || house.robot.configured
                if (anyConfigured && ch.rolfwalker.hauszentrale.data.Settings.alertChip) Focusable({ nav(Screen.Alerts) }, shape = RoundedCornerShape(50), focusScale = 1.06f) {
                    Pill(if (n == 0) "Alles in Ordnung" else if (n == 1) "1 Warnung" else "$n Warnungen", n > 0)
                }
                if (anyConfigured && ch.rolfwalker.hauszentrale.data.Settings.alertChip) Spacer(Modifier.width(10.dp))
                var nightOpen by remember { mutableStateOf(false) }
                if (goodNightTime(rememberMinute())) {
                    Focusable({ nightOpen = true }, shape = CircleShape, focusScale = 1.1f) { f ->
                        Icon(Icons.Outlined.Bedtime, "Gute Nacht", tint = Color(0xFFC9D3F5), modifier = Modifier.background(if (f) Color(0x40FFFFFF) else Color(0x14FFFFFF), CircleShape).padding(6.dp).size(16.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                }
                if (nightOpen) GoodNightDialog { nightOpen = false }
                Focusable({ nav(Screen.Settings) }, shape = CircleShape, focusScale = 1.1f) { f ->
                    Icon(Icons.Outlined.Settings, "Einstellungen", tint = Hz.text, modifier = Modifier.background(if (f) Color(0x40FFFFFF) else Color(0x14FFFFFF), CircleShape).padding(6.dp).size(16.dp))
                }
            }

            // body: sidebar with clock, date, weather and birthdays; on the right apps, content cards and the status line
            val hockey by ch.rolfwalker.hauszentrale.home.Hockey.state.collectAsStateWithLifecycle()
            val nhl by ch.rolfwalker.hauszentrale.home.Nhl.state.collectAsStateWithLifecycle()
            val shop by ch.rolfwalker.hauszentrale.home.Poschte.state.collectAsStateWithLifecycle()
            val showTravel = ch.rolfwalker.hauszentrale.data.Settings.travelStations.isNotEmpty() || travel.trafficConfigured
            val statusFirst = remember { FocusRequester() }
            val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
            // down where nothing lies straight below (empty grid cell, sidebar) goes to the status line
            Row(Modifier.padding(top = 10.dp).fillMaxWidth().weight(1f).onPreviewKeyEvent { e ->
                if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && e.key == androidx.compose.ui.input.key.Key.DirectionDown) {
                    if (!focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Down)) runCatching { statusFirst.requestFocus() }
                    true
                } else false
            }, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // sidebar
                Column(
                    Modifier.width(246.dp).fillMaxHeight().background(Color(0x8C121720), RoundedCornerShape(18.dp))
                        .border(1.dp, Hz.glassBorder, RoundedCornerShape(18.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // the weather card below already shows the date
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (ch.rolfwalker.hauszentrale.data.Settings.flipClock) FlipClock(96.dp) else AnalogClock(150.dp)
                    }
                    Focusable({ nav(Screen.Weather) }, Modifier.fillMaxWidth(), focusScale = 1.03f) { WeatherCard(house.weather, Modifier.fillMaxWidth(), compact = true) }
                    if (travel.relevantWarnings.isNotEmpty()) SidebarWarning(travel) { nav(Screen.Weather) }
                    if (agenda.configured && ch.rolfwalker.hauszentrale.home.Agenda.hasShifts()) SidebarShift(agenda) { nav(Screen.Agenda) }
                    if (bdays.configured) ClockBirthdays(bdays, Modifier.fillMaxWidth())
                    else if (agenda.configured) SidebarAppointments(agenda) { nav(Screen.Agenda) }
                }
                // right side
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    // favourite apps; room inside the scroll area, so zoom and focus ring are not clipped
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        val tileW = 80.dp
                        favorites.forEachIndexed { i, app ->
                            AppTile(
                                app, Modifier.width(tileW).then(if (i == 0) Modifier.focusRequester(firstTile) else Modifier),
                                onFocus = { selectedPkg = app.packageName },
                                onClick = { AppRepo.launch(ctx, app) },
                                onLongClick = { menuFor = app },
                            )
                        }
                        Focusable({ nav(Screen.AllApps) }, Modifier.width(tileW).aspectRatio(16 / 9f), shape = RoundedCornerShape(10.dp), focusScale = 1.1f) { f ->
                            Column(
                                Modifier.fillMaxSize().background(if (f) Hz.accent.copy(alpha = 0.35f) else Color(0x0FFFFFFF)).border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(10.dp)),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                            ) {
                                Icon(Icons.Outlined.Apps, null, tint = Hz.text.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
                                Text("Alle Apps", fontSize = 11.sp, color = Hz.text.copy(alpha = 0.8f))
                            }
                        }
                    }
                    // content cards, three per row
                    val pickupsNow by ch.rolfwalker.hauszentrale.home.Waste.state.collectAsStateWithLifecycle()
                    val minute = rememberMinute()
                    val cards = buildList<@Composable (Modifier) -> Unit> {
                        if (morningTime(minute)) add { m -> Focusable({ nav(if (agenda.configured) Screen.Agenda else Screen.Weather) }, m.height(136.dp)) { f -> TvMorningCard(house.weather, agenda, bdays, pickupsNow, travel, nhl, f, Modifier.fillMaxSize()) } }
                        if (showTravel) add { m -> Focusable({ nav(Screen.Travel) }, m.height(136.dp)) { f -> TvTravelCard(travel, f, Modifier.fillMaxSize()) } }
                        // Nashville above the Swiss team, a little lower
                        if (hockey.configured || nhl.configured) add { m ->
                            Column(m, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Bottom)) {
                                if (nhl.configured) Focusable({ nav(Screen.Nhl) }, Modifier.fillMaxWidth().height(106.dp)) { f -> TvNhlCard(nhl, f, Modifier.fillMaxSize()) }
                                if (hockey.configured) Focusable({ nav(Screen.Hockey) }, Modifier.fillMaxWidth().height(136.dp)) { f -> TvHockeyCard(hockey, f, Modifier.fillMaxSize()) }
                            }
                        }
                    }
                    // cards sit at the bottom, right above the status line
                    Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 9.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Bottom)) {
                        val cols = cards.size.coerceIn(1, 3)
                        cards.chunked(cols).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Bottom) {
                                row.forEach { it(Modifier.weight(1f)) }
                                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
            // status line: the technical parts, one focusable chip each (left/right, OK opens the page)
            HomeStatusBar(house, nav, Modifier.padding(top = 10.dp).fillMaxWidth(), statusFirst, shop = ch.rolfwalker.hauszentrale.home.Poschte.state.collectAsStateWithLifecycle().value)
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

/** One line at the bottom of the TV home: network, servers and robot as chips. Left/right moves, OK opens the page. */
@Composable
fun HomeStatusBar(house: House, nav: (Screen) -> Unit, modifier: Modifier = Modifier, first: FocusRequester? = null, shop: ch.rolfwalker.hauszentrale.home.Poschte.State? = null) {
    data class Chip(val label: String, val ok: Boolean?, val screen: Screen, val color: Color? = null)
    fun warns(s: ch.rolfwalker.hauszentrale.home.Source) = house.alerts.count { it.source == s }
    val haState = ch.rolfwalker.hauszentrale.home.HomeAssistant.state.collectAsStateWithLifecycle().value
    val spState = ch.rolfwalker.hauszentrale.home.Speakers.state.collectAsStateWithLifecycle().value
    val plState = ch.rolfwalker.hauszentrale.home.Paperless.state.collectAsStateWithLifecycle().value
    val chips = buildList {
        house.network.let { p ->
            val n = p.data
            add(when {
                !p.configured -> if (ch.rolfwalker.hauszentrale.home.Fritz.configured) Chip("Netzwerk: lädt …", null, Screen.Network) else Chip("Netzwerk: aus", null, Screen.Settings)
                n == null -> Chip("Netzwerk: ${p.error ?: "lädt …"}", if (p.error != null) false else null, Screen.Network)
                else -> Chip("Netzwerk · ${n.hosts.count { it.active }} Geräte", n.connected && p.error == null && warns(ch.rolfwalker.hauszentrale.home.Source.NETWORK) == 0, Screen.Network)
            })
        }
        house.pveTotal.let { x ->
            val bad = house.servers.firstOrNull { it.error != null && it.server.warnDown }
            val pbs = house.pbss.firstNotNullOfOrNull { it.pbs.data }?.fullest
            add(when {
                house.servers.isEmpty() -> if (ch.rolfwalker.hauszentrale.home.Servers.configured().isNotEmpty()) Chip("Proxmox: lädt …", null, Screen.Proxmox) else Chip("Proxmox: nicht eingerichtet", null, Screen.Settings)
                x == null && pbs != null && house.pves.isEmpty() -> Chip("Proxmox · Backup ${Fmt.pct(pbs.percent)}", bad == null && warns(ch.rolfwalker.hauszentrale.home.Source.PROXMOX) == 0, Screen.Proxmox)
                x == null -> Chip("Proxmox: ${bad?.error ?: "lädt …"}", if (bad != null) false else null, Screen.Proxmox)
                else -> Chip("Proxmox · ${x.runningCount}/${x.guests.size}", bad == null && warns(ch.rolfwalker.hauszentrale.home.Source.PROXMOX) == 0, Screen.Proxmox)
            })
        }
        house.synology.let { p ->
            val s = p.data
            add(when {
                !p.configured -> if (ch.rolfwalker.hauszentrale.data.Secrets.has(ch.rolfwalker.hauszentrale.data.Secrets.SYNOLOGY_PASSWORD)) Chip("Synology: lädt …", null, Screen.Synology) else Chip("Synology: nicht eingerichtet", null, Screen.Settings)
                s == null -> Chip("Synology: ${p.error ?: "lädt …"}", if (p.error != null) false else null, Screen.Synology)
                else -> Chip("Synology · " + (s.volumes.maxByOrNull { it.percent }?.let { Fmt.pct(it.percent) } ?: "ok"), p.error == null && warns(ch.rolfwalker.hauszentrale.home.Source.SYNOLOGY) == 0, Screen.Synology)
            })
        }
        house.robot.let { p ->
            val r = p.data
            add(when {
                !p.configured -> if (ch.rolfwalker.hauszentrale.home.Eufy.configured) Chip("Wischroboter: lädt …", null, Screen.Robot) else Chip("Wischroboter: nicht eingerichtet", null, Screen.Settings)
                r == null -> Chip("Wischroboter: ${p.error ?: "lädt …"}", if (p.error != null) false else null, Screen.Robot)
                else -> Chip(listOfNotNull(r.name, r.battery?.let { "$it %" }, r.state.label.takeIf { !it.contains("Station") }).joinToString(" · "), r.errors.isEmpty() && warns(ch.rolfwalker.hauszentrale.home.Source.ROBOT) == 0, Screen.Robot)
            })
        }
        // phones from Home Assistant: battery of each, orange when one runs low
        phonesChip(haState)?.let { (t, ok) -> add(Chip(t, ok, Screen.Phones)) }
        speakerChip(spState)?.let { (t, ok) -> add(Chip(t, ok, Screen.Speakers)) }
        paperlessChip(plState)?.let { (t, ok) -> add(Chip(t, ok, Screen.Paperless)) }
        // shopping list (Poschte): open items, orange when something is urgent
        if (shop != null && shop.configured) add(when {
            shop.error != null -> Chip("Einkauf: ${shop.error}", false, Screen.Shopping)
            shop.updatedAt == 0L -> Chip("Einkauf: lädt …", null, Screen.Shopping)
            shop.open == 0 -> Chip("Einkauf · erledigt", true, Screen.Shopping)
            else -> Chip("Einkauf · ${shop.open} offen" + if (shop.urgent > 0) ", ${shop.urgent} dringend" else "", shop.urgent == 0, Screen.Shopping)
        })
    }
    Row(
        modifier.background(Color(0xB3121720), RoundedCornerShape(50)).border(1.dp, Hz.glassBorder, RoundedCornerShape(50))
            .padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      // chips scroll sideways when they do not fit; room inside, so the focus ring stays visible
      Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        chips.forEachIndexed { i, c ->
            Focusable({ nav(c.screen) }, if (i == 0 && first != null) Modifier.focusRequester(first) else Modifier, shape = RoundedCornerShape(50), focusScale = 1.05f) { f ->
                Row(
                    Modifier.background(if (f) Hz.accent.copy(alpha = 0.35f) else Color.Transparent, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // an icon in the status colour instead of the name, so all chips fit without scrolling
                    val tint = c.color ?: when (c.ok) { true -> Hz.ok; false -> Hz.warn; null -> Hz.muted }
                    val (icon, name) = chipIcon(c.screen, c.label, house.robot.data?.name)
                    if (icon != null) {
                        Icon(icon, name, tint = tint, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    } else { Dot(tint, 7.dp); Spacer(Modifier.width(7.dp)) }
                    Text(if (icon != null) chipText(c.label, name) else c.label, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = if (c.ok == false) Hz.warnText else Hz.text, maxLines = 1, softWrap = false)
                }
            }
        }
      }
        Text(Fmt.time(house.updatedAt), fontSize = 9.5.sp, color = Hz.text.copy(alpha = 0.5f), maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 6.dp, end = 8.dp))
    }
}

/** Icon and the name it replaces for a bottom chip (also for «nicht eingerichtet» chips that lead to the settings). */
private fun chipIcon(screen: Screen, label: String, robot: String?): Pair<androidx.compose.ui.graphics.vector.ImageVector?, String> {
    val names = listOf(
        "Netzwerk" to Icons.Outlined.Router, "Proxmox" to Icons.Outlined.Dns, "Synology" to Icons.Outlined.Storage,
        "Wischroboter" to Icons.Outlined.CleaningServices, "Handys" to Icons.Outlined.Smartphone,
        "Lautsprecher" to Icons.Outlined.Speaker, "Paperless" to Icons.Outlined.Description, "Einkauf" to Icons.Outlined.ShoppingCart,
    )
    names.firstOrNull { label.startsWith(it.first) }?.let { return it.second to it.first }
    if (screen == Screen.Robot) return Icons.Outlined.CleaningServices to (robot?.takeIf { label.startsWith(it) } ?: "")
    return null to ""
}

/** The chip text without its name: "Netzwerk · 29 Geräte" → "29 Geräte", "Proxmox: lädt …" → "lädt …". */
private fun chipText(label: String, name: String) =
    label.removePrefix(name).trimStart(' ', '·', ':').trim().ifBlank { label }

/** Sidebar: a relevant MeteoSchweiz warning (level 3+, now or within 12 h); OK opens the weather page. */
@Composable
private fun SidebarWarning(st: ch.rolfwalker.hauszentrale.home.TravelState, onClick: () -> Unit) {
    val ws = st.relevantWarnings.sortedByDescending { it.level }
    val w = ws.firstOrNull() ?: return
    val c = warnColor(w.level)
    val now = System.currentTimeMillis()
    Focusable(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), focusScale = 1.03f) { f ->
        Row(
            Modifier.fillMaxWidth().background(if (f) Hz.accent.copy(alpha = 0.3f) else c.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                .border(1.dp, c.copy(alpha = 0.55f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Warning, null, tint = c, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${w.name} · Stufe ${w.level}" + if (ws.size > 1) " +${ws.size - 1}" else "", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    (if (w.from > now) "ab " + Fmt.dayClock(w.from) else "jetzt") + (w.to?.let { " bis " + Fmt.dayClock(it) } ?: "") + " · MeteoSchweiz",
                    fontSize = 10.5.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Sidebar: tomorrow's shift in one line; OK opens the shift plan. */
@Composable
private fun SidebarShift(st: ch.rolfwalker.hauszentrale.home.Agenda.State, onClick: () -> Unit) {
    val A = ch.rolfwalker.hauszentrale.home.Agenda
    val who = A.shiftName().substringBefore(" [").trim()
    val e = A.shiftsOn(java.time.LocalDate.now().plusDays(1), st).firstOrNull()
    Focusable(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), focusScale = 1.03f) { f ->
        val pic = A.hasPicture(e)
        Row(
            Modifier.fillMaxWidth().background(if (f) Hz.accent.copy(alpha = 0.3f) else Color(0x14FFFFFF), RoundedCornerShape(12.dp)).padding(horizontal = if (pic) 8.dp else 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
          // the shift picture on the left, when there is one
          if (pic) { ShiftBadge(e, 40.dp); Spacer(Modifier.width(10.dp)) }
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("$who morgen", fontSize = 10.5.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!pic) { Dot(e?.let { Color(A.look(it).color) } ?: Hz.muted, 9.dp); Spacer(Modifier.width(8.dp)) }
                Text(
                    when { st.updatedAt == 0L -> "lädt …"; e == null -> "frei"; else -> e.title },
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                // time in its own column on the right
                if (e != null && !e.allDay) Text(A.timeText(e), fontSize = 12.sp, color = Hz.muted, maxLines = 1, softWrap = false)
            }
          }
        }
    }
}

/** The next appointment of the chosen calendars, under the shift card: title on up to two lines. */
@Composable
private fun SidebarAppointments(st: ch.rolfwalker.hauszentrale.home.Agenda.State, onClick: () -> Unit) {
    val A = ch.rolfwalker.hauszentrale.home.Agenda
    val today = java.time.LocalDate.now()
    val e = remember(st, today) { A.upcoming(30, st).firstOrNull() } ?: return
    val d = e.start.toLocalDate().let { if (e.allDay && it.isBefore(today)) today else it }
    val day = when (d) {
        today -> "Heute"; today.plusDays(1) -> "Morgen"
        else -> d.format(java.time.format.DateTimeFormatter.ofPattern("EEEE, dd.MM.", java.util.Locale("de", "CH")))
    }
    val time = if (e.allDay) "" else " · " + e.start.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
    Focusable(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), focusScale = 1.03f) { f ->
        Column(
            Modifier.fillMaxWidth().background(if (f) Hz.accent.copy(alpha = 0.3f) else Color(0x14FFFFFF), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(e.color?.let { Color(it) } ?: Hz.blue, 8.dp)
                Spacer(Modifier.width(7.dp))
                Text(day + time, fontSize = 11.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(e.title, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
