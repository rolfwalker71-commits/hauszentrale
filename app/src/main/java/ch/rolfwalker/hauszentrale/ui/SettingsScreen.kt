package ch.rolfwalker.hauszentrale.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import ch.rolfwalker.hauszentrale.BuildConfig
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.home.Eufy
import ch.rolfwalker.hauszentrale.home.Fritz
import ch.rolfwalker.hauszentrale.home.Place
import ch.rolfwalker.hauszentrale.home.Pbs
import ch.rolfwalker.hauszentrale.home.Pve
import ch.rolfwalker.hauszentrale.home.Server
import ch.rolfwalker.hauszentrale.home.Servers
import ch.rolfwalker.hauszentrale.home.Synology
import ch.rolfwalker.hauszentrale.home.WeatherApi
import ch.rolfwalker.hauszentrale.net.PinningTrust
import ch.rolfwalker.hauszentrale.system.Device
import ch.rolfwalker.hauszentrale.system.HomeButtonService
import ch.rolfwalker.hauszentrale.system.MonitorService
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import ch.rolfwalker.hauszentrale.update.UpdateSection
import kotlinx.coroutines.launch

/** The areas of the settings: an overview with one tile each, a tile opens its own short page. */
private enum class Sec(val title: String, val tvOnly: Boolean = false, val phoneOnly: Boolean = false) {
    Transfer("Übertragen"), Warn("Warnungen und Ton"), Notify("Handy-Mitteilungen"),
    Proxmox("Proxmox und PBS"), Synology("Synology"), Fritz("Fritzbox und Netzwerk"), Guest("Gäste-WLAN"), Eufy("Wischroboter"), Lights("Licht"), HomeAssistant("Home Assistant"), Speakers("Lautsprecher und Durchsagen"), Paperless("Paperless"),
    Weather("Wetter"), Travel("Unterwegs"), Civil("Alertswiss"), Flights("Flüge"),
    Hockey("Hockey"), Shopping("Einkaufsliste"), Birthdays("Geburtstage"), Agenda("Kalender und Schichten"), Waste("Abfuhr"),
    Look("Anzeige und Uhr"), StatusBar("Statusleiste", tvOnly = true), Saver("Bildschirmschoner", tvOnly = true), Update("Update und Info"),
}

/** One line under the tile title: what is set up. */
private fun secStatus(s: Sec): String? = when (s) {
    Sec.Proxmox -> Servers.configured().size.let { if (it == 0) "nicht eingerichtet" else if (it == 1) "eingerichtet" else "$it Server eingerichtet" }
    Sec.Synology -> if (Secrets.has(Secrets.SYNOLOGY_PASSWORD)) "eingerichtet" else "nicht eingerichtet"
    Sec.Fritz -> if (Settings.fritzUrl.isNotBlank() && Secrets.has(Secrets.FRITZ_PASSWORD)) "eingerichtet" else "nicht eingerichtet"
    Sec.Guest -> Settings.guestSsid.ifBlank { "von der Fritzbox" }
    Sec.Eufy -> if (Settings.eufyEmail.isNotBlank() && Secrets.has(Secrets.EUFY_PASSWORD)) "eingerichtet" else "nicht eingerichtet"
    Sec.HomeAssistant -> if (ch.rolfwalker.hauszentrale.home.HomeAssistant.configured()) "eingerichtet" else "nicht eingerichtet"
    Sec.Speakers -> if (!ch.rolfwalker.hauszentrale.home.HomeAssistant.configured()) "braucht Home Assistant" else if (Settings.speakOn) "Durchsagen ein" else "Durchsagen aus"
    Sec.Paperless -> if (ch.rolfwalker.hauszentrale.home.Paperless.configured()) "eingerichtet" + (if (ch.rolfwalker.hauszentrale.home.Paperless.hasCode()) " · Code gesetzt" else " · ohne Code") else "nicht eingerichtet"
    Sec.Lights -> ch.rolfwalker.hauszentrale.home.Lamps.state.value.lamps.size.let { if (it == 0) "keine Lampe" else if (it == 1) "1 Lampe" else "$it Lampen" }
    Sec.Travel -> Settings.travelStations.size.let { "$it Haltestelle" + (if (it == 1) "" else "n") } + if (Secrets.has(Secrets.TRAFFIC_TOKEN)) " · Verkehr" else ""
    Sec.Civil -> if (Settings.civilOn) "ein · " + Settings.civilCantonSet().sorted().joinToString(", ") else "aus"
    Sec.Flights -> if (Settings.flightServer.isNotBlank()) "eingerichtet" else "nicht eingerichtet"
    Sec.Waste -> if (Settings.wasteArea > 0) Settings.wasteAreaName else "aus"
    Sec.Warn -> "Speicher ab ${Settings.storageWarnPercent} %"
    else -> null
}

@Composable
fun SettingsScreen(tv: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var transfer by remember { mutableStateOf<Boolean?>(null) }
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var last by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    when (transfer) {
        true -> { ReceiveScreen(tv) { transfer = null }; return }
        false -> { SendScreen(tv) { transfer = null }; return }
        null -> {}
    }
    val sec = open?.let { runCatching { Sec.valueOf(it) }.getOrNull() }
    if (sec == null) {
        Page("Einstellungen", onBack, tv) { SettingsOverview(tv, last) { last = it.name; open = it.name } }
        return
    }
    androidx.activity.compose.BackHandler { open = null }
    Page("Einstellungen · " + sec.title, { open = null }, tv) {
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        // TV: up and down go through the page in order. The arrow search by position skipped the narrow buttons
        // under a field (Speichern, Anmelden, Hinzufügen) and jumped to the next wide row instead.
        val linear = if (tv) Modifier.onPreviewKeyEvent { e ->
            if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                androidx.compose.ui.input.key.Key.DirectionDown -> focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Next)
                androidx.compose.ui.input.key.Key.DirectionUp -> focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Previous)
                else -> false
            }
        } else Modifier
        // first element focused when the page opens
        LaunchedEffect(sec) { if (tv) { kotlinx.coroutines.delay(150); runCatching { focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Next) } } }
        Column(linear.verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (sec) {
                Sec.Transfer -> {
    Group("Zugangsdaten übertragen") {
                Text(if (tv) "Am Handy eintippen statt mit der Fernbedienung: Die Verbindungen vom Handy oder von einer eingerichteten Box übernehmen, verschlüsselt im WLAN, mit Prüfcode. «An andere Box senden» gibt alles an weitere Boxen weiter, auch Anzeige, Einblendungen, Lieblings-Apps und gekoppelte Handys." else "Die hier eingetragenen Verbindungen verschlüsselt an die Hauszentrale auf dem Fernseher senden.", fontSize = 10.5.sp, color = Hz.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (tv) { ActionButton("Übernehmen", { transfer = true }, primary = true); ActionButton("An andere Box senden", { transfer = false }) }
                    else { ActionButton("An Fernseher senden", { transfer = false }, primary = true); ActionButton("Empfangen", { transfer = true }) }
                }
            }
                }
                Sec.Warn -> {
    Group("Warnungen") {
                var chip by remember { mutableStateOf(Settings.alertChip) }
                Toggle("Chip «Warnungen» oben", "Auf der Startseite «Alles in Ordnung» bzw. «2 Warnungen»; die Liste bleibt über die Kacheln erreichbar", chip) { chip = it; Settings.alertChip = it }
                if (tv) Toggle("Einblendung über laufenden Apps", "Karte unten oder oben rechts, verschwindet nach einigen Sekunden (Zurück schliesst sie sofort)", Settings.overlay) { Settings.overlay = it }
                if (tv && Settings.overlay) {
                    var bottom by remember { mutableStateOf(Settings.cardBottom) }
                    Toggle("Karten unten rechts", if (bottom) "Benachrichtigungen und Meldungen erscheinen unten rechts" else "aus: oben rechts", bottom) { bottom = it; Settings.cardBottom = it }
                }
                if (tv) Toggle("Wischroboter-Status einblenden", "Wenn er etwas Neues tut: putzt, wäscht Mopp, fährt zur Station, lädt …", Settings.robotNotes) { Settings.robotNotes = it }
                if (tv) Toggle("Heimkommen melden", "Wenn eine Person aus «Wer ist daheim» (Seite Netzwerk) heimkommt", Settings.presenceNotes) { Settings.presenceNotes = it }
                if (tv) Toggle("Wochenbericht Homelab", "Sonntags zwischen 18:00 und 21:30 einmal: Backups, Speicher der Woche, Temperaturen, Warnungen", Settings.weekReport) { Settings.weekReport = it }
                if (tv && Settings.weekReport) ActionButton("Wochenbericht jetzt zeigen", { ch.rolfwalker.hauszentrale.home.WeekReport.show(ctx, HouseMonitor.state.value) })
                if (tv) {
                    var testInfo by remember { mutableStateOf(false) }
                    ActionButton("Test-Einblendung in 10 Sekunden", { ch.rolfwalker.hauszentrale.system.WarningOverlay.test(ctx, 10_000); testInfo = true })
                    if (testInfo) Text("Jetzt mit der Home-Taste zu einem Film oder einer App wechseln: Die Karte erscheint oben rechts.", fontSize = 10.5.sp, color = Hz.muted)
                }
                else Toggle("Mitteilungen", null, Settings.notifications) { Settings.notifications = it }
                Toggle("Ton", "Gilt für die ganze App, auch für Durchsagen", Settings.sound) { Settings.sound = it }
                Toggle("Automatische Durchsagen", "Dieses Gerät spricht über die Lautsprecher; Näheres unter «Lautsprecher und Durchsagen»", Settings.speakOn) { Settings.speakOn = it }
                if (!tv) Toggle("Vibration", "Gilt für die ganze App", Settings.vibration) { Settings.vibration = it }
                Text("Speicher-Warnung ab", fontSize = 12.sp, color = Hz.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(80, 85, 90, 95).forEach { v ->
                        ActionButton("$v %", { Settings.storageWarnPercent = v; HouseMonitor.refreshNow() }, primary = Settings.storageWarnPercent == v)
                    }
                }
                if (!tv) {
                    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
                    Toggle("Im Hintergrund überwachen", "Meldet Warnungen auch, wenn die App geschlossen ist", Settings.monitorInBackground) {
                        Settings.monitorInBackground = it
                        if (it) {
                            if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS)
                            MonitorService.start(ctx)
                        } else MonitorService.stop(ctx)
                    }
                }
            }
                }
                Sec.Notify -> if (tv) NotifyTvSettings() else NotifyPhoneSettings()
                Sec.Proxmox -> ProxmoxSettings()
                Sec.Synology -> SynologySettings()
                Sec.Fritz -> FritzSettings()
                Sec.Guest -> {
    Group("Gäste-WLAN (QR-Code)") {
                var gs by remember { mutableStateOf(Settings.guestSsid) }
                var gp by remember { mutableStateOf("") }
                var show by remember { mutableStateOf(false) }
                var saved by remember { mutableStateOf<String?>(null) }
                Text("Gäste scannen den Code mit der Handykamera und sind im WLAN. Leer lassen: Name und Passwort kommen von der Fritzbox (braucht den Fritzbox-Benutzer).", fontSize = 12.sp, color = Hz.muted)
                Field("Name des Gäste-WLANs", gs, { gs = it }, placeholder = "leer = von der Fritzbox")
                Field("Passwort", gp, { gp = it }, secret = true, placeholder = if (Secrets.has(Secrets.GUEST_WIFI)) "gespeichert (leer lassen = behalten)" else "leer = offenes Netz oder Fritzbox")
                saved?.let { Text(it, fontSize = 11.sp, color = Hz.okText) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Speichern", {
                        Settings.guestSsid = gs.trim()
                        if (gp.isNotBlank()) { Secrets.set(Secrets.GUEST_WIFI, gp); gp = "" }
                        if (gs.isBlank()) Secrets.set(Secrets.GUEST_WIFI, "")
                        saved = "Gespeichert"
                    }, primary = true)
                    ActionButton("QR-Code zeigen", { show = true })
                }
                if (show) GuestWifiDialog { show = false }
            }
                }
                Sec.Eufy -> EufySettings()
                Sec.Lights -> LampSettings()
                Sec.HomeAssistant -> HomeAssistantSettings()
                Sec.Speakers -> SpeakerSettings(tv)
                Sec.Paperless -> PaperlessSettings()
                Sec.Weather -> WeatherSettings()
                Sec.Travel -> TravelSettings(tv)
                Sec.Civil -> CivilSettings(tv)
                Sec.Flights -> FlightSettings(tv)
                Sec.Hockey -> HockeySettings(tv)
                Sec.Shopping -> PoschteSettings()
                Sec.Birthdays -> BirthdaySettings(tv)
                Sec.Agenda -> AgendaSettings(tv)
                Sec.Waste -> {
    Group("Abfuhr (ZAKU Sammelkalender)") {
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                var areas by remember { mutableStateOf<List<ch.rolfwalker.hauszentrale.home.Waste.Area>?>(null) }
                var place by remember { mutableStateOf<String?>(null) }
                var err by remember { mutableStateOf<String?>(null) }
                var label by remember { mutableStateOf(if (Settings.wasteArea > 0) Settings.wasteAreaName else "ausgeschaltet") }
                Text("Abfuhrtage für ganz Uri (ohne Seelisberg). Oben erscheint am Vortag und am Tag selbst, was abgeholt wird; ein Druck darauf zeigt die nächsten Termine.", fontSize = 12.sp, color = Hz.muted)
                Text("Sammelgebiet: $label", fontSize = 13.sp, color = Hz.text)
                err?.let { Text(it, fontSize = 11.sp, color = Hz.warnText) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Sammelgebiet wählen", { scope.launch { runCatching { ch.rolfwalker.hauszentrale.home.Waste.areas() }.onSuccess { areas = it; err = null }.onFailure { err = "Sammelkalender nicht erreichbar" } } })
                    if (Settings.wasteArea > 0) ActionButton("Ausschalten", { Settings.wasteArea = 0; label = "ausgeschaltet"; ch.rolfwalker.hauszentrale.home.Waste.reload() })
                }
                if (tv) Toggle("Am Vorabend melden", "18:00 bis 22:30 eine Einblendung, wenn morgen Papier, Karton, Grüngut, Metall oder Christbäume abgeholt werden (Kehricht nicht)", Settings.wasteNotes) { Settings.wasteNotes = it }
                areas?.let { all ->
                    val places = all.map { it.place }.distinct()
                    if (place == null) Choice("Gemeinde", places + "Abbrechen", onPick = { i -> if (i < places.size) place = places[i] else areas = null }, onDismiss = { areas = null })
                    else {
                        val list = all.filter { it.place == place }
                        if (list.size == 1) { val a = list[0]; Settings.wasteArea = a.id; Settings.wasteAreaName = if (a.name == a.place) a.place else "${a.place}, ${a.name}"; label = Settings.wasteAreaName; ch.rolfwalker.hauszentrale.home.Waste.reload(); ch.rolfwalker.hauszentrale.home.HouseMonitor.refreshNow(weatherToo = true); areas = null; place = null }
                        else Choice("Sammelgebiet in $place", list.map { it.name } + "Abbrechen", onPick = { i ->
                            if (i < list.size) { val a = list[i]; Settings.wasteArea = a.id; Settings.wasteAreaName = if (a.name == a.place) a.place else "${a.place}, ${a.name}"; label = Settings.wasteAreaName; ch.rolfwalker.hauszentrale.home.Waste.reload(); ch.rolfwalker.hauszentrale.home.HouseMonitor.refreshNow(weatherToo = true) }
                            areas = null; place = null
                        }, onDismiss = { areas = null; place = null })
                    }
                }
            }
                }
                Sec.Look -> {
    Group("Hintergrund") {
                Toggle("Berglandschaft", "Echter Horizont von Altdorf mit dem Bristen; Stimmung nach Tageszeit, Wetter und Föhn", Settings.landscape) { Settings.landscape = it }
                if (Settings.landscape) Toggle("Wetter im Bild", "Schnee, Regen, Wolken, Nebel und Föhnwolken bewegen sich nach dem aktuellen Wetter über die Landschaft", Settings.skyAnim) { Settings.skyAnim = it }
                Toggle("Morgenkarte", "Von 05:00 bis 09:00 eine Karte «Guten Morgen» auf der Startseite: Wetter, Schicht, Termine, Abfuhr, Geburtstage, nächste Verbindung", Settings.morningCard) { Settings.morningCard = it }
            }
        
            Group("Uhr") {
                Toggle("Klappzahlen-Uhr", "Digitale Uhr mit Fallblatt-Karten statt der Zeigeruhr (braucht am wenigsten Leistung)", Settings.flipClock) { Settings.flipClock = it }
                if (!Settings.flipClock) Toggle("Bahnhofsuhr-Gang", "Sekundenzeiger dreht in 58,5 Sekunden, wartet oben und der Minutenzeiger springt", Settings.stationClock) { Settings.stationClock = it }
            }
                    if (tv) LauncherSettings()
                }
                Sec.StatusBar -> StatusBarSettings()
                Sec.Saver -> {
    if (tv) Group("Bildschirmschoner") {
                val active = remember { runCatching { AndroidSettings.Secure.getString(ctx.contentResolver, "screensaver_components").orEmpty() }.getOrDefault("").contains(ctx.packageName) }
                Text(
                    if (active) "Die Hauszentrale ist als Bildschirmschoner eingerichtet: Berglandschaft mit grosser Uhr, unten wechseln Abfahrten, Warnungen und Roboter."
                    else "Berglandschaft mit grosser Uhr, unten wechseln Abfahrten, Warnungen und Roboter. Noch nicht eingerichtet: Google TV bietet dafür keine Auswahl, er wird einmalig per ADB gesetzt (settings put secure screensaver_components ch.rolfwalker.hauszentrale/.system.Screensaver).",
                    fontSize = 12.sp, color = Hz.muted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Vorschau", { ctx.startActivity(Intent(ctx, ch.rolfwalker.hauszentrale.system.ScreensaverPreview::class.java)) }, primary = true)
                    val canPick = remember { ctx.packageManager.resolveActivity(Intent(AndroidSettings.ACTION_DREAM_SETTINGS), 0) != null }
                    if (!active && canPick) ActionButton("Einstellungen der Box", {
                        runCatching { ctx.startActivity(Intent(AndroidSettings.ACTION_DREAM_SETTINGS)) }.onFailure { runCatching { ctx.startActivity(Intent(AndroidSettings.ACTION_SETTINGS)) } }
                    })
                }
            }
                }
                Sec.Update -> {
                    UpdateSection(alwaysShow = true)
                    Text("Hauszentrale ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · Wetter: Open-Meteo", fontSize = 10.sp, color = Hz.faint)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Tiles, four in a row, grouped as on the old long page; the last opened one gets the focus back. */
@Composable
private fun SettingsOverview(tv: Boolean, last: String?, onOpen: (Sec) -> Unit) {
    val list = Sec.entries.filter { !(it.tvOnly && !tv) && !(it.phoneOnly && tv) }
    val cols = if (tv) 4 else 2
    val reqs = remember(list.size) { List(list.size) { androidx.compose.ui.focus.FocusRequester() } }
    LaunchedEffect(Unit) {
        if (tv) { kotlinx.coroutines.delay(150); runCatching { reqs[list.indexOfFirst { it.name == last }.coerceAtLeast(0)].requestFocus() } }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        list.chunked(cols).forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEachIndexed { c, s ->
                    val i = r * cols + c
                    Focusable({ onOpen(s) }, Modifier.weight(1f).height(74.dp).focusRequester(reqs[i]), shape = RoundedCornerShape(14.dp), focusScale = 1.04f) { f ->
                        Column(
                            Modifier.fillMaxSize().background(if (f) Hz.accent.copy(alpha = 0.22f) else Hz.glass, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(s.title, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Hz.text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            secStatus(s)?.let { Text(it, fontSize = 11.sp, color = if (it.startsWith("nicht") || it == "aus") Hz.muted else Hz.okText, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                        }
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Text("Hauszentrale ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", fontSize = 10.sp, color = Hz.faint)
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Hz.glass, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Text(title, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Hz.text)
        content()
    }
}

@Composable
private fun Toggle(title: String, sub: String?, value: Boolean, onChange: (Boolean) -> Unit) {
    Focusable({ onChange(!value) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), focusScale = 1.01f) { f ->
        Row(Modifier.fillMaxWidth().background(if (f) Hz.accent.copy(alpha = 0.25f) else Color.Transparent).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, color = Hz.text)
                if (sub != null) Text(sub, fontSize = 10.5.sp, color = Hz.muted)
            }
            Switch(value, onCheckedChange = null)
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, secret: Boolean = false, placeholder: String? = null) =
    HzField(label, value, onChange, secret = secret, placeholder = placeholder)

/** Result of a connection test, including the certificate question. */
private sealed interface Test {
    data object Running : Test
    data class Ok(val text: String) : Test
    data class Fail(val text: String) : Test
    data class AskTrust(val fingerprint: String) : Test
}

@Composable
private fun TestResult(t: Test?, onTrust: (String) -> Unit) {
    when (t) {
        null -> {}
        Test.Running -> Text("Verbinde …", fontSize = 12.sp, color = Hz.muted)
        is Test.Ok -> Text(t.text, fontSize = 12.sp, color = Hz.okText)
        is Test.Fail -> Text(t.text, fontSize = 12.sp, color = Hz.warnText)
        is Test.AskTrust -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Der Server hat ein eigenes Zertifikat. Vertrauen?", fontSize = 12.sp, color = Hz.text)
            Text("SHA-256: " + t.fingerprint.take(47) + " …", fontSize = 10.sp, color = Hz.muted)
            ActionButton("Zertifikat vertrauen", { onTrust(t.fingerprint) }, primary = true)
        }
    }
}

@Composable
private fun ProxmoxSettings() {
    // a new server is only kept once «Speichern und testen» was pressed
    var drafts by remember { mutableStateOf<List<Server>>(emptyList()) }
    val extra = Servers.extra
    ServerSettings(Servers.main, onGone = {})
    (extra + drafts.filter { d -> extra.none { it.id == d.id } }).forEach { s ->
        androidx.compose.runtime.key(s.id) { ServerSettings(s, onGone = { drafts = drafts.filter { it.id != s.id } }) }
    }
    Group("Weiterer Server") {
        Text("Alle Server stehen auf der Seite «Proxmox», oben zum Umschalten. Knoten im selben Cluster sind mit dem ersten Server schon dabei. «Übertragen» gibt alle Server samt Token an andere Geräte weiter.", fontSize = 10.5.sp, color = Hz.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val n = extra + drafts
            ActionButton("Proxmox", { drafts = drafts + Server(Servers.newId(), Server.PVE, "Proxmox ${n.count { !it.isPbs } + 2}", "", "root@pam!hauszentrale") })
            ActionButton("Backup Server", { drafts = drafts + Server(Servers.newId(), Server.PBS, n.count { it.isPbs }.let { if (it == 0) "Backup Server" else "Backup Server ${it + 1}" }, "", "root@pam!hauszentrale") })
        }
    }
}

/** Fields of one Proxmox or Backup Server; the first Proxmox keeps its own settings, the others are in the list. */
@Composable
private fun ServerSettings(start: Server, onGone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(if (start.isMain) Settings.proxmoxName else start.name) }
    var url by remember { mutableStateOf(start.url) }
    var tokenId by remember { mutableStateOf(start.tokenId) }
    var secret by remember { mutableStateOf("") }
    var warn by remember { mutableStateOf(start.warnDown) }
    var test by remember { mutableStateOf<Test?>(null) }
    var ask by remember { mutableStateOf(false) }

    fun current() = if (start.isMain) Servers.main else Servers.extra.firstOrNull { it.id == start.id }
    fun store(fingerprint: String?) {
        if (start.isMain) {
            Settings.proxmoxName = name.trim(); Settings.proxmoxUrl = url; Settings.proxmoxTokenId = tokenId.trim(); Settings.proxmoxFingerprint = fingerprint
        } else Servers.save(start.copy(name = name.trim().ifBlank { start.name }, url = url, tokenId = tokenId.trim(), fingerprint = fingerprint, warnDown = warn))
    }
    fun run() = scope.launch {
        val s = current() ?: return@launch
        if (!s.configured) { test = Test.Fail(if (s.url.isBlank()) "Adresse fehlt" else if (!s.tokenId.contains('!')) "Token-ID braucht die Form benutzer@realm!name" else "Token-Secret fehlt"); return@launch }
        test = Test.Running
        val probe = Servers.probe(s)
        val fp = probe.fingerprint
        if (probe.error != null && fp == null) { test = Test.Fail("Nicht erreichbar: ${probe.error}"); return@launch }
        if (fp != null && s.fingerprint?.let { PinningTrust.normalize(it) } != PinningTrust.normalize(fp)) { test = Test.AskTrust(fp); return@launch }
        test = runCatching {
            if (s.isPbs) Pbs(s).status().let { "Verbunden · Version ${it.version ?: "?"} · ${it.stores.size} Datenspeicher" + if (it.stores.isEmpty()) "\nDem Token die Rolle «Audit» auf dem Pfad «/» geben." else "" }
            else Pve(s).status().let { "Verbunden · ${it.nodes.size} Knoten · ${it.guests.size} VMs und Container" }
        }.fold({ Test.Ok(it) }, { Test.Fail(it.message ?: "Fehler") })
        HouseMonitor.refreshNow()
    }

    Group(if (start.isPbs) "Backup Server" + (if (start.name.startsWith("Backup Server")) start.name.removePrefix("Backup Server") else " · ${start.name}") else if (start.isMain) "Proxmox" else if (start.name.startsWith("Proxmox")) start.name else "Proxmox · ${start.name}") {
        Field("Name", name, { name = it }, placeholder = if (start.isMain) "Proxmox" else null)
        Field("Adresse", url, { url = it }, placeholder = if (start.isPbs) "z. B. 192.168.5.102 (Port 8007)" else "z. B. 192.168.5.102 (Port 8006)")
        Field("Token-ID", tokenId, { tokenId = it }, placeholder = "root@pam!hauszentrale")
        Field("Token-Secret", secret, { secret = it }, secret = true, placeholder = if (Secrets.has(start.secretId)) "gespeichert (leer lassen = behalten)" else null)
        if (start.isPbs) Text("Token im Backup Server: Konfiguration → Zugriffskontrolle → API-Token. Danach unter Berechtigungen dem Token auf dem Pfad «/» die Rolle «Audit» geben; mehr braucht es nicht, die App liest nur.", fontSize = 10.5.sp, color = Hz.muted)
        if (!start.isMain) Toggle("Warnen, wenn nicht erreichbar", "Ausschalten, wenn der Server nur zeitweise läuft", warn) { warn = it; current()?.let { s -> Servers.save(s.copy(warnDown = it)) } }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton("Speichern und testen", {
                url = Servers.normalizeUrl(url, start.kind)
                if (secret.isNotBlank()) { Secrets.set(start.secretId, secret.trim()); secret = "" }
                store(current()?.fingerprint)
                run()
            }, primary = true)
            if (!start.isMain) ActionButton("Entfernen", { ask = true })
        }
        TestResult(test) { fp -> store(fp); run() }
    }
    if (ask) Choice("${name.ifBlank { start.name }} entfernen?", listOf("Entfernen", "Abbrechen"), onPick = { i ->
        ask = false
        if (i == 0) { Servers.remove(start.id); onGone(); HouseMonitor.refreshNow() }
    }, onDismiss = { ask = false }, startOnSecond = true)
}

@Composable
private fun SynologySettings() {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(Settings.synologyUrl) }
    var user by remember { mutableStateOf(Settings.synologyUser) }
    var pw by remember { mutableStateOf("") }
    var test by remember { mutableStateOf<Test?>(null) }

    fun run() = scope.launch {
        test = Test.Running
        val probe = Synology.probe()
        val fp = probe.fingerprint
        if (probe.error != null && fp == null) { test = Test.Fail("Nicht erreichbar: ${probe.error}"); return@launch }
        if (fp != null && Settings.synologyFingerprint?.let { PinningTrust.normalize(it) } != PinningTrust.normalize(fp)) {
            test = Test.AskTrust(fp); return@launch
        }
        Synology.logout()
        test = runCatching { Synology.status() }.fold(
            { s -> Test.Ok("Verbunden · ${listOfNotNull(s.model, s.dsm).joinToString(" · ")}" + if (s.missing.isNotEmpty()) "\nNicht lesbar: ${s.missing.joinToString(", ")}" else "") },
            { Test.Fail(it.message ?: "Fehler") },
        )
        HouseMonitor.refreshNow()
    }

    Group("Synology") {
        Field("Adresse", url, { url = it })
        Field("Benutzer", user, { user = it })
        Field("Passwort", pw, { pw = it }, secret = true, placeholder = if (Secrets.has(Secrets.SYNOLOGY_PASSWORD)) "gespeichert (leer lassen = behalten)" else null)
        Text("Speicher und Disks sieht DSM nur mit Administratorrechten. Zwei-Faktor-Anmeldung für diesen Benutzer ausschalten.", fontSize = 10.5.sp, color = Hz.muted)
        ActionButton("Speichern und testen", {
            Settings.synologyUrl = url.trim(); Settings.synologyUser = user.trim()
            if (pw.isNotBlank()) { Secrets.set(Secrets.SYNOLOGY_PASSWORD, pw); pw = "" }
            run()
        }, primary = true)
        TestResult(test) { fp -> Settings.synologyFingerprint = fp; run() }
    }
}

@Composable
private fun TravelSettings(tv: Boolean) {
    val scope = rememberCoroutineScope()
    var st1 by remember { mutableStateOf(Settings.travelStations.getOrNull(0).orEmpty()) }
    var st2 by remember { mutableStateOf(Settings.travelStations.getOrNull(1).orEmpty()) }
    var st3 by remember { mutableStateOf(Settings.travelStations.getOrNull(2).orEmpty()) }
    var walk by remember { mutableStateOf(Settings.travelMinutes.takeIf { it > 0 }?.toString().orEmpty()) }
    var plz by remember { mutableStateOf(Settings.warnPlz) }
    var watch by remember { mutableStateOf(Settings.trafficWatch.ifEmpty { Settings.DEFAULT_TRAFFIC_WATCH.split(',') }.joinToString(", ")) }
    var key by remember { mutableStateOf("") }
    var test by remember { mutableStateOf<Test?>(null) }
    var level by remember { mutableStateOf(Settings.warnOverlayLevel) }
    var gotthard by remember { mutableStateOf(Settings.gotthardAlertMin) }

    Group("Unterwegs (ÖV, Gotthard, Warnungen)") {
        Text("Abfahrten, Verkehr am Gotthard und auf den Pässen, Unwetterwarnungen von MeteoSchweiz.", fontSize = 10.5.sp, color = Hz.muted)
        Field("Haltestelle 1", st1, { st1 = it }, placeholder = "Altdorf UR")
        Field("Haltestelle 2", st2, { st2 = it }, placeholder = "Altdorf UR, hl. Kreuz/Spital")
        Field("Haltestelle 3", st3, { st3 = it }, placeholder = "leer lassen = keine")
        Field("Minuten zu Fuss bis zur Haltestelle", walk, { walk = it.filter { c -> c.isDigit() }.take(2) }, placeholder = "0")
        Field("Postleitzahl für Warnungen", plz, { plz = it.filter { c -> c.isDigit() }.take(4) }, placeholder = "6460")
        Text("Verkehrsmeldungen kommen vom Bundesamt für Strassen über opentransportdata.swiss. Dafür braucht es einen Gratis-Schlüssel: dort registrieren, im API-Manager ein Abo für «Verkehrsmeldungen» lösen und den Schlüssel hier eintragen.", fontSize = 10.5.sp, color = Hz.muted)
        Field("Schlüssel opentransportdata.swiss", key, { key = it }, secret = true, placeholder = if (Secrets.has(Secrets.TRAFFIC_TOKEN)) "gespeichert (leer lassen = behalten)" else null)
        Field("Meldungen mit diesen Wörtern", watch, { watch = it })
        ActionButton("Speichern und testen", {
            Settings.travelStations = listOf(st1, st2, st3).map { it.trim() }.filter { it.isNotBlank() }
            Settings.travelMinutes = walk.toIntOrNull() ?: 0
            if (plz.length == 4) Settings.warnPlz = plz
            Settings.trafficWatch = watch.split(',').map { it.trim() }.filter { it.isNotBlank() }
            if (key.isNotBlank()) { Secrets.set(Secrets.TRAFFIC_TOKEN, key.trim()); key = "" }
            ch.rolfwalker.hauszentrale.home.Travel.restart()
            scope.launch {
                test = Test.Running
                val travel = ch.rolfwalker.hauszentrale.home.Travel
                travel.refreshBoards(); travel.refreshWarnings()
                val st = travel.state.value
                val parts = buildList {
                    st.boards.forEach { b -> add(b.error?.let { "${b.station}: $it" } ?: "${b.station}: ${b.departures.size} Abfahrten") }
                    add(st.warningsError?.let { "Warnungen: $it" } ?: "Warnungen ${Settings.warnPlz}: ${st.warnings.count { it.level >= 2 }}")
                }
                val traffic = if (Secrets.has(Secrets.TRAFFIC_TOKEN)) runCatching { travel.testTraffic() }.getOrElse { "Verkehr: " + (it.message ?: "Fehler") } else "Verkehr: kein Schlüssel"
                if (Secrets.has(Secrets.TRAFFIC_TOKEN)) travel.refreshTraffic()
                val all = parts + traffic
                test = if (all.any { it.contains("antwortet") || it.contains("nicht angenommen") || it.contains("Fehler") }) Test.Fail(all.joinToString(" · ")) else Test.Ok(all.joinToString(" · "))
            }
        }, primary = true)
        TestResult(test) {}
        if (tv) {
            ActionButton("Wetterwarnung einblenden: " + if (level >= 6) "nie" else "ab Stufe $level", {
                level = if (level >= 6) 2 else level + 1; Settings.warnOverlayLevel = level
            })
            ActionButton("Gotthard-Stau einblenden: " + if (gotthard <= 0) "nie" else "ab ${gotthard} min", {
                gotthard = when (gotthard) { 0 -> 15; 15 -> 30; 30 -> 45; 45 -> 60; 60 -> 90; else -> 0 }; Settings.gotthardAlertMin = gotthard
            })
        }
    }
}

@Composable
private fun CivilSettings(tv: Boolean) {
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(Settings.civilOn) }
    var cantons by remember { mutableStateOf(Settings.civilCantons) }
    var chip by remember { mutableStateOf(Settings.civilChip) }
    var card by remember { mutableStateOf(Settings.civilCard) }
    var test by remember { mutableStateOf<Test?>(null) }

    Group("Alertswiss (Bevölkerungsschutz)") {
        Text("Meldungen von Bund und Kantonen über alert.swiss: Meldungen für die ganze Schweiz kommen immer, dazu die der gewählten Kantone.", fontSize = 10.5.sp, color = Hz.muted)
        Toggle("Alertswiss-Meldungen", "Kasten auf der Seite Unterwegs, Chip auf der Startseite", on) { on = it; Settings.civilOn = it; ch.rolfwalker.hauszentrale.home.Travel.restart(); scope.launch { ch.rolfwalker.hauszentrale.home.Travel.refreshCivil() } }
        Field("Kantone (Kürzel, mit Komma)", cantons, { cantons = it.uppercase().filter { c -> c.isLetter() || c == ',' || c == ' ' } }, placeholder = "UR")
        if (tv) {
            Toggle("Roter Chip über Apps", "Bleibt sichtbar, solange eine Meldung gilt, auch bei ausgeschalteter Statusleiste", chip) { chip = it; Settings.civilChip = it; ch.rolfwalker.hauszentrale.system.StatusOverlay.refresh() }
            Toggle("Neue Meldung als Karte einblenden", "Rote Karte für 20 Sekunden über dem laufenden Film", card) { card = it; Settings.civilCard = it }
        }
        ActionButton("Speichern und testen", {
            Settings.civilCantons = cantons.trim().ifBlank { "UR" }; cantons = Settings.civilCantons
            scope.launch {
                test = Test.Running
                val travel = ch.rolfwalker.hauszentrale.home.Travel
                travel.refreshCivil()
                val st = travel.state.value
                test = when {
                    !Settings.civilOn -> Test.Ok("Alertswiss ist ausgeschaltet")
                    st.civilError != null -> Test.Fail(st.civilError)
                    else -> Test.Ok("Verbunden · ${st.civil.size} Meldung" + (if (st.civil.size == 1) "" else "en") + " für " + Settings.civilCantonSet().sorted().joinToString(", ") + " und die ganze Schweiz")
                }
            }
        }, primary = true)
        TestResult(test) {}
    }
}

@Composable
private fun FlightSettings(tv: Boolean) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(Settings.flightServer) }
    var key by remember { mutableStateOf("") }
    var test by remember { mutableStateOf<Test?>(null) }

    Group("Flüge (Überflug-Server)") {
        Text("Flugzeuge rund ums Haus vom eigenen Überflug-Container. Adresse und Zugangsschlüssel wie in der Überflug-App.", fontSize = 10.5.sp, color = Hz.muted)
        Field("Adresse", url, { url = it }, placeholder = "https://ueberflug.example.ch")
        Field("Zugangsschlüssel", key, { key = it }, secret = true, placeholder = if (Secrets.has(Secrets.FLIGHT_TOKEN)) "gespeichert (leer lassen = behalten)" else null)
        ActionButton("Speichern und testen", {
            Settings.flightServer = ch.rolfwalker.hauszentrale.home.Flights.normalize(url); url = Settings.flightServer
            if (key.isNotBlank()) { Secrets.set(Secrets.FLIGHT_TOKEN, key.trim()); key = "" }
            ch.rolfwalker.hauszentrale.home.Flights.restart()
            scope.launch {
                test = Test.Running
                test = runCatching { ch.rolfwalker.hauszentrale.home.Flights.test() }.fold({ Test.Ok(it) }, { Test.Fail(it.message ?: "Fehler") })
            }
        }, primary = true)
        TestResult(test) {}
        Text("Favoriten", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.padding(top = 6.dp))
        Text("Rufzeichen wie RGA8 oder Flugnummern wie LX 38. Der TV meldet sich, sobald ein Favorit in der Luft ist, egal wo (Prüfung alle 2 Minuten). In der Flug-Ansicht: OK lange drücken setzt oder entfernt einen Favoriten.", fontSize = 10.5.sp, color = Hz.muted)
        var fav by remember { mutableStateOf("") }
        var favMsg by remember { mutableStateOf<Test?>(null) }
        Field("Rufzeichen oder Flugnummer", fav, { fav = it }, placeholder = "RGA8")
        ActionButton("Hinzufügen", {
            scope.launch {
                favMsg = Test.Running
                favMsg = runCatching { ch.rolfwalker.hauszentrale.home.Flights.addFavorite(fav) }.fold({ fav = ""; Test.Ok("$it hinzugefügt") }, { Test.Fail(it.message ?: "Fehler") })
            }
        })
        TestResult(favMsg) {}
        Settings.flightFavorites.forEach { cs ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("★ $cs", fontSize = 13.sp, color = Hz.text, modifier = Modifier.weight(1f))
                ActionButton("Entfernen", { ch.rolfwalker.hauszentrale.home.Flights.removeFavorite(cs) })
            }
        }
        Toggle("Privatflüge anzeigen", "Aus: nur Linienflüge, Rega, Militär und Notfälle", Settings.flightPrivate) { Settings.flightPrivate = it; ch.rolfwalker.hauszentrale.home.Flights.restart() }
        if (tv) {
            Toggle("Besondere Flüge einblenden", "Rega, Militär, Notfälle, Helikopter, Tiefflüge unter 1'500 m und seltene Typen wie A380 oder Antonov, über laufenden Apps", Settings.flightSpecial) { Settings.flightSpecial = it }
            Toggle("Foto des Flugzeugs", "In der Einblendung, von planespotters.net (dorthin geht nur die Kennung des Flugzeugs)", Settings.flightPhotos) { Settings.flightPhotos = it }
            Toggle("Jeden Überflug einblenden", "Flugzeuge näher als 2,5 km (1,6 mi) und tiefer als 6000 m (19’700 ft)", Settings.flightOverhead) { Settings.flightOverhead = it }
            Text("Die Einblendungen brauchen im Überflug-Server den Modus «laufend». Im Modus «bei Bedarf» holt er nur, solange eine Ansicht offen ist.", fontSize = 10.5.sp, color = Hz.muted)
        }
        Text("Flugfunk", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.padding(top = 6.dp))
        Text("Adresse eines Audio-Streams (MP3 oder Playlist .pls/.m3u), z. B. ein LiveATC-Feed für den privaten Gebrauch. Läuft nur in der Flug-Ansicht, «Funk aus» unterbricht ihn.", fontSize = 10.5.sp, color = Hz.muted)
        var atc by remember { mutableStateOf(Settings.atcUrl) }
        Field("Stream-Adresse", atc, { atc = it }, placeholder = "http://…")
        ActionButton("Speichern", { Settings.atcUrl = atc.trim(); atc = Settings.atcUrl })
        Toggle("Funk automatisch starten", "Beim Öffnen der Flug-Ansicht", Settings.atcAuto) { Settings.atcAuto = it }
    }
}

@Composable
private fun WeatherSettings() {
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    Group("Wetter") {
        Text("Ort: ${Settings.weatherName}", fontSize = 13.sp, color = Hz.text)
        Field("Anderer Ort", q, { q = it })
        ActionButton("Suchen", { scope.launch { results = runCatching { WeatherApi.search(q) }.getOrDefault(emptyList()) } })
        results.forEach { p ->
            ActionButton("${p.name} · ${p.detail}", {
                Settings.weatherName = p.name; Settings.weatherLat = p.lat; Settings.weatherLon = p.lon
                results = emptyList(); q = ""
                HouseMonitor.refreshNow(weatherToo = true)
            })
        }
    }
}

@Composable
private fun LauncherSettings() {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val home = remember(tick) { Device.homeServiceEnabled(ctx) }
    val overlay = remember(tick) { Device.canDrawOverlays(ctx) }
    val usage = remember(tick) { Device.hasUsageAccess(ctx) }
    fun open(action: String, pkg: Boolean = false) = runCatching {
        ctx.startActivity(Intent(action).apply { if (pkg) data = Uri.parse("package:${ctx.packageName}") }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    Group("Startbildschirm") {
        Toggle("Home-Taste öffnet die Hauszentrale", if (home) "Bedienungshilfe ist aktiv" else "Bedienungshilfe «Hauszentrale: Home-Taste» ist noch aus", Settings.homeOverride) { Settings.homeOverride = it }
        if (!home) ActionButton("Bedienungshilfen öffnen", { open(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS) })
        StatusLine(overlay, if (overlay) "Einblendung über anderen Apps erlaubt" else "Einblendung über anderen Apps noch nicht erlaubt")
        if (!overlay) ActionButton("Erlauben", { open(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg = true) })
        StatusLine(usage, if (usage) "Zuletzt benutzte Apps bekannt" else "Zuletzt benutzte Apps unbekannt (Favoriten alphabetisch)")
        ActionButton("Systemeinstellungen der Box", {
            runCatching { ctx.startActivity(Intent(AndroidSettings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }, primary = true)
        ActionButton("Google-TV-Startbildschirm öffnen", {
            HomeButtonService.googleOnPurpose = true
            runCatching {
                ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(HomeButtonService.GOOGLE_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { HomeButtonService.googleOnPurpose = false }
        })
        Spacer(Modifier.width(1.dp))
    }
}

@Composable
private fun FritzSettings() {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(Settings.fritzUrl) }
    var user by remember { mutableStateOf(Settings.fritzUser) }
    var pw by remember { mutableStateOf("") }
    var test by remember { mutableStateOf<Test?>(null) }

    Group("Fritzbox") {
        Toggle("Netzwerk anzeigen", "Externe IP, Durchsatz und Geräte, ohne Anmeldung", Settings.netEnabled) { Settings.netEnabled = it; HouseMonitor.refreshNetwork() }
        Field("Adresse", url, { url = it }, placeholder = "http://192.168.5.1:49000")
        Text("Nur für das Gäste-WLAN nötig: ein Fritzbox-Benutzer (System → FRITZ!Box-Benutzer) mit dem Recht «FRITZ!Box Einstellungen».", fontSize = 10.5.sp, color = Hz.muted)
        Field("Benutzer (freiwillig)", user, { user = it })
        Field("Passwort (freiwillig)", pw, { pw = it }, secret = true, placeholder = if (Secrets.has(Secrets.FRITZ_PASSWORD)) "gespeichert (leer lassen = behalten)" else null)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Speichern und testen", {
                Settings.fritzUrl = url.trim().trimEnd('/'); Settings.fritzUser = user.trim()
                if (pw.isNotBlank()) { Secrets.set(Secrets.FRITZ_PASSWORD, pw); pw = "" }
                scope.launch {
                    test = Test.Running
                    test = runCatching { Fritz.test() }.fold({ Test.Ok(it) }, { Test.Fail(it.message ?: "Fehler") })
                    HouseMonitor.refreshNetwork()
                }
            }, primary = true)
            if (Secrets.has(Secrets.FRITZ_PASSWORD)) ActionButton("Anmeldung löschen", { Secrets.set(Secrets.FRITZ_PASSWORD, ""); test = null; HouseMonitor.refreshNetwork() })
        }
        TestResult(test) {}
    }
}

@Composable
private fun EufySettings() {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf(Settings.eufyEmail) }
    var pw by remember { mutableStateOf("") }
    var test by remember { mutableStateOf<Test?>(null) }

    Group("Wischroboter (Eufy)") {
        Text("Anmeldung wie in der Eufy-App. Die Hauszentrale nutzt die inoffizielle Eufy-Cloud; das Passwort bleibt verschlüsselt auf diesem Gerät.", fontSize = 10.5.sp, color = Hz.muted)
        Field("E-Mail", email, { email = it })
        Field("Passwort", pw, { pw = it }, secret = true, placeholder = if (Secrets.has(Secrets.EUFY_PASSWORD)) "gespeichert (leer lassen = behalten)" else null)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Speichern und testen", {
                Settings.eufyEmail = email.trim()
                if (pw.isNotBlank()) { Secrets.set(Secrets.EUFY_PASSWORD, pw); pw = "" }
                scope.launch {
                    test = Test.Running
                    test = runCatching { Eufy.test() }.fold({ Test.Ok(it) }, { Test.Fail(it.message ?: "Fehler") })
                    HouseMonitor.refreshRobot()
                }
            }, primary = true)
            if (Secrets.has(Secrets.EUFY_PASSWORD)) ActionButton("Anmeldung löschen", { Secrets.set(Secrets.EUFY_PASSWORD, ""); Eufy.forget(); test = null; HouseMonitor.refreshRobot() })
        }
        TestResult(test) {}
    }
}

@Composable
private fun LampSettings() {
    val scope = rememberCoroutineScope()
    val st by ch.rolfwalker.hauszentrale.home.Lamps.state.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var test by remember { mutableStateOf<Test?>(null) }
    Group("Licht (Xiaomi / Yeelight)") {
        Text("Steuert Xiaomi-Lampen direkt im Heimnetz, ohne Cloud. Jede Lampe braucht ihr Geräte-Token (32 Zeichen). Du liest es einmal mit deinem Mi-Konto aus, z. B. mit dem «Xiaomi Cloud Tokens Extractor». Die Lampe sucht die Hauszentrale dann selbst im Netz. Das Token bleibt verschlüsselt auf diesem Gerät; es ändert sich nur, wenn die Lampe neu eingerichtet wird.", fontSize = 10.5.sp, color = Hz.muted)
        st.lamps.forEach { l ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(l.name, fontSize = 13.sp, color = Hz.text)
                    Text(listOf(l.model, if (l.reachable) "erreichbar" else l.error ?: "").filter { it.isNotBlank() }.joinToString(" · "), fontSize = 10.5.sp, color = Hz.muted)
                }
                ActionButton("Entfernen", { ch.rolfwalker.hauszentrale.home.Lamps.remove(l.did) })
            }
        }
        Field("Name", name, { name = it }, placeholder = "z. B. Nachttisch links")
        Field("Token", token, { token = it }, secret = true, placeholder = "32 Zeichen, 0–9 und a–f")
        ActionButton("Lampe suchen und hinzufügen", {
            val n = name; val t = token
            scope.launch {
                test = Test.Running
                test = runCatching { ch.rolfwalker.hauszentrale.home.Lamps.add(n, t) }.fold({ token = ""; name = ""; Test.Ok(it) }, { Test.Fail(it.message ?: "Fehler") })
            }
        }, primary = true)
        TestResult(test) {}
    }
    if (st.lamps.isNotEmpty() && ch.rolfwalker.hauszentrale.system.Device.isTv(LocalContext.current)) Group("Mit dem Fernseher einschalten") {
        Text("Läuft der Fernseher nach Sonnenuntergang, schaltet diese Box die gewählte Lampe einmal ein, egal was läuft. Schaltest du sie danach aus, bleibt sie aus, bis der Fernseher das nächste Mal eingeschaltet wird. Geht der Fernseher aus, geht auch die Lampe aus. Gilt nur für diese Box.", fontSize = 10.5.sp, color = Hz.muted)
        st.lamps.forEach { l ->
            Toggle(l.name, if (Settings.lampAutoDid == l.did) "schaltet mit dem Fernseher ein und aus" else null, Settings.lampAutoDid == l.did) { Settings.lampAutoDid = if (it) l.did else "" }
        }
    }
}

@Composable
private fun PaperlessSettings() {
    val scope = rememberCoroutineScope()
    val pl = ch.rolfwalker.hauszentrale.home.Paperless
    var url by remember { mutableStateOf(Settings.paperlessUrl) }
    var token by remember { mutableStateOf("") }
    var test by remember { mutableStateOf<Test?>(null) }
    var code by remember { mutableStateOf("") }
    var code2 by remember { mutableStateOf("") }
    var codeMsg by remember { mutableStateOf<Test?>(null) }
    var has by remember { mutableStateOf(pl.hasCode()) }
    Group("Paperless") {
        Text("Zahlen aus Paperless-ngx (Dokumente, Eingang, Neuzugänge) für alle; Titel, Vorschaubilder und Dokumente nur mit dem Code. Den API-Schlüssel findest du in Paperless unter Profil (oben rechts) → API-Token. Schlüssel und Code gehen mit «Übertragen» an die anderen Geräte.", fontSize = 10.5.sp, color = Hz.muted)
        Field("Adresse", url, { url = it }, placeholder = "https://paperless.example.ch")
        Field("API-Schlüssel", token, { token = it }, secret = true, placeholder = if (Secrets.has(Secrets.PAPERLESS_TOKEN)) "gespeichert (leer lassen = behalten)" else null)
        ActionButton("Speichern und testen", {
            Settings.paperlessUrl = url.trim()
            if (token.isNotBlank()) { Secrets.set(Secrets.PAPERLESS_TOKEN, token.trim()); token = "" }
            pl.restart()
            scope.launch {
                test = Test.Running
                test = runCatching { pl.test() }.fold({ Test.Ok(it) }, { Test.Fail(it.message ?: "Fehler") })
            }
        }, primary = true)
        TestResult(test) {}
        Text(if (has) "Code für Dokumente ändern" else "Code für Dokumente festlegen", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.padding(top = 6.dp))
        Text("4 bis 8 Ziffern. Nach 5 falschen Versuchen ist 5 Minuten gesperrt, nach 5 Minuten ohne Bedienung sperrt sich die Ansicht wieder.", fontSize = 10.5.sp, color = Hz.muted)
        Field("Neuer Code", code, { code = it.filter(Char::isDigit).take(8) }, secret = true)
        Field("Code wiederholen", code2, { code2 = it.filter(Char::isDigit).take(8) }, secret = true)
        ActionButton("Code speichern", {
            codeMsg = when {
                code.length < 4 -> Test.Fail("Mindestens 4 Ziffern")
                code != code2 -> Test.Fail("Die beiden Codes sind verschieden")
                else -> { pl.setCode(code); code = ""; code2 = ""; has = true; Test.Ok("Code gespeichert") }
            }
        })
        TestResult(codeMsg) {}
    }
}

@Composable
private fun HomeAssistantSettings() {
    val scope = rememberCoroutineScope()
    val ha = ch.rolfwalker.hauszentrale.home.HomeAssistant
    var url by remember { mutableStateOf(Settings.haUrl) }
    var token by remember { mutableStateOf("") }
    var test by remember { mutableStateOf<Test?>(null) }
    val st by ha.state.collectAsStateWithLifecycle()
    var chosen by remember { mutableStateOf(Settings.haPhones.toSet()) }
    var at by remember { mutableStateOf(Settings.haBatteryAt) }
    Group("Home Assistant") {
        Text("Handys aus der Home-Assistant-App: Akku, Laden, nächster Wecker und WLAN, jederzeit unter der Kachel «Handys». Das Token erstellst du in Home Assistant unter Profil → Sicherheit → Langlebige Zugriffstoken. Es wird verschlüsselt gespeichert und mit «Übertragen» an andere Boxen mitgegeben.", fontSize = 10.5.sp, color = Hz.muted)
        Field("Adresse", url, { url = it }, placeholder = "http://192.168.5.x:8123")
        Field("Zugriffstoken", token, { token = it }, secret = true, placeholder = if (Secrets.has(Secrets.HA_TOKEN)) "gespeichert (leer lassen = behalten)" else null)
        ActionButton("Speichern und testen", {
            Settings.haUrl = url.trim()
            if (token.isNotBlank()) { Secrets.set(Secrets.HA_TOKEN, token.trim()); token = "" }
            scope.launch {
                test = Test.Running
                test = runCatching { ha.test(Settings.haUrl, Secrets.get(Secrets.HA_TOKEN).orEmpty()) }.fold(
                    { list -> Test.Ok(if (list.isEmpty()) "Verbunden, aber kein Handy mit der Home-Assistant-App gefunden" else "Verbunden: " + list.joinToString(", ") { it.name }) },
                    { Test.Fail(it.message ?: "Fehler") },
                )
                ha.restart(); ha.refresh()
            }
        }, primary = true)
        TestResult(test) {}
        if (st.phones.isNotEmpty()) {
            Text("Angezeigte Handys", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.padding(top = 6.dp))
            Text("Keines gewählt heisst: alle. Gilt für diese Box.", fontSize = 10.5.sp, color = Hz.muted)
            st.phones.forEach { p ->
                Toggle(p.name, listOfNotNull(p.battery?.let { "Akku $it %" }, p.wifi?.let { "WLAN $it".trim() }).joinToString(" · ").ifBlank { null }, p.id in chosen) { on ->
                    chosen = if (on) chosen + p.id else chosen - p.id; Settings.haPhones = chosen.toList()
                    ch.rolfwalker.hauszentrale.system.StatusOverlay.refresh()
                }
            }
            Text("Akku-Warnung unter", fontSize = 13.sp, color = Hz.text, modifier = Modifier.padding(top = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 15, 20, 30).forEach { v -> ActionButton("$v %", { at = v; Settings.haBatteryAt = v; ch.rolfwalker.hauszentrale.system.StatusOverlay.refresh() }, primary = v == at) }
            }
        }
    }
}

@Composable
private fun SpeakerSettings(tv: Boolean) {
    val sp = ch.rolfwalker.hauszentrale.home.Speakers
    val scope = rememberCoroutineScope()
    val st by sp.state.collectAsStateWithLifecycle()
    var test by remember { mutableStateOf<Test?>(null) }
    LaunchedEffect(Unit) { sp.refresh() }
    if (!ch.rolfwalker.hauszentrale.home.HomeAssistant.configured()) { Group("Lautsprecher") { Text("Zuerst Home Assistant einrichten: Einstellungen → Home Assistant.", fontSize = 12.sp, color = Hz.muted) }; return }
    Group("Durchsagen") {
        Text("Die Lautsprecher sprechen über Home Assistant. Den Text wandelt dessen Sprachausgabe um; mit Google Translate geht er dafür an Google.", fontSize = 10.5.sp, color = Hz.muted)
        Toggle("Automatische Durchsagen von diesem Gerät", "Nur auf einer Box einschalten, sonst sprechen beide dasselbe", Settings.speakOn) { Settings.speakOn = it }
        Text("Lautsprecher", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
        st.error?.let { Text(it, fontSize = 11.sp, color = Hz.warnText) }
        st.speakers.forEach { s ->
            Toggle(s.name, listOfNotNull(s.model, if (s.tv) "Durchsage unterbricht das Programm" else null, if (!s.available) "nicht erreichbar" else null).joinToString(" · ").ifBlank { null }, s.id in Settings.speakTo) { on ->
                Settings.speakTo = if (on) Settings.speakTo + s.id else Settings.speakTo - s.id
            }
        }
        Text("Lautstärke der Durchsage", fontSize = 13.sp, color = Hz.text)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 20, 35, 50, 70).forEach { v -> ActionButton(if (v == 0) "wie eingestellt" else "$v %", { Settings.speakVolume = v }, primary = Settings.speakVolume == v) }
        }
        ActionButton("Testdurchsage", {
            scope.launch {
                test = Test.Running
                test = (sp.blocked(ch.rolfwalker.hauszentrale.home.Speakers.Kind.MANUAL) ?: sp.speak("Das ist eine Testdurchsage der Hauszentrale")).let { if (it == null) Test.Ok("An die Lautsprecher geschickt") else Test.Fail(it) }
            }
        }, primary = true)
        TestResult(test) {}
    }
    Group("Was angesagt wird") {
        Toggle("Küchentimer", "«Essen ist fertig», oder mit dem Namen des Timers", Settings.speakTimer) { Settings.speakTimer = it }
        Toggle("Unwetter und Alertswiss", "Neue Warnungen ab der Stufe unter «Unterwegs», Alertswiss für deine Kantone", Settings.speakWarn) { Settings.speakWarn = it }
        Toggle("Abfuhr am Vorabend", "Einmal zwischen 18:00 und 21:30, auch Kehricht", Settings.speakWaste) { Settings.speakWaste = it }
        Toggle("Durchsagen vom Handy", "Was du am Handy an die Fernseher schickst, wird auch gesprochen", Settings.speakPhone) { Settings.speakPhone = it }
        Text("Ruhezeit: keine automatischen Durchsagen", fontSize = 13.sp, color = Hz.text)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("ab", fontSize = 12.sp, color = Hz.muted)
            listOf(20, 21, 22, 23).forEach { h -> ActionButton("$h:00", { Settings.speakQuietFrom = h }, primary = Settings.speakQuietFrom == h) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("bis", fontSize = 12.sp, color = Hz.muted)
            listOf(6, 7, 8, 9).forEach { h -> ActionButton("0$h:00", { Settings.speakQuietTo = h }, primary = Settings.speakQuietTo == h) }
        }
    }
    if (tv) Group("Infos auf dem Hub") {
        Text("Wetter, Termine, Schichtplan und Abfuhr dauernd auf einem Hub. Sobald dort Musik oder eine Durchsage läuft, macht die Seite Platz und kommt danach von selbst zurück. Schaltest du sie am Hub aus, bleibt sie aus, bis du sie hier wieder einschaltest. Nur auf einer Box einschalten.", fontSize = 10.5.sp, color = Hz.muted)
        val ctx = LocalContext.current
        val hubs = st.speakers.filter { it.hub || it.id in Settings.hubPinned || (it.model == null && !it.tv) }
        if (hubs.isEmpty()) Text("Kein Hub mit Bildschirm gefunden", fontSize = 12.sp, color = Hz.muted)
        hubs.forEach { s -> Toggle(s.name, s.model, s.id in Settings.hubPinned) { on -> scope.launch { ch.rolfwalker.hauszentrale.home.HubScreen.pin(ctx, s.id, on) } } }
        Toggle("In der Ruhezeit aus", "Der Hub zeigt dann wieder Uhr oder Fotos (%02d:00 bis %02d:00, wie bei den Durchsagen)".format(Settings.speakQuietFrom, Settings.speakQuietTo), Settings.hubNightOff) { Settings.hubNightOff = it }
        if (ch.rolfwalker.hauszentrale.home.Hockey.configured() || Settings.nhl) {
            Toggle("Livespiel im Vollbild", "Läuft ein Spiel deiner Teams, zeigt der Hub Spielstand, Drittel und Tore, danach noch 15 Minuten das Schlussresultat", Settings.hubHockey) { Settings.hubHockey = it }
            if (Settings.hubHockey && Settings.hubNightOff) Toggle("Livespiel auch in der Ruhezeit", "Der Hub bleibt bis zum Spielende an und geht erst dann in die Ruhezeit", Settings.hubHockeyNight) { Settings.hubHockeyNight = it }
            if (Settings.nhl && Settings.hubHockey && Settings.hubNightOff) Toggle("Nashville auch in der Ruhezeit", "Die meisten Spiele beginnen zwischen Mitternacht und 04:00. Der Hub leuchtet dann in der Nacht", Settings.hubNhlNight) { Settings.hubNhlNight = it }
        }
    }
    Group("Eigene Radiosender") {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        Text("Die Sender von SRF und Radio Swiss sind schon dabei. Hier kommt die direkte Stream-Adresse (MP3 oder AAC) weiterer Sender hin.", fontSize = 10.5.sp, color = Hz.muted)
        sp.ownStations().forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.name, fontSize = 13.sp, color = Hz.text, modifier = Modifier.weight(1f))
                ActionButton("Entfernen", { Settings.radioOwn = sp.ownStations().filter { it != s }.joinToString("\n") { "${it.name}|${it.url}" } })
            }
        }
        Field("Name", name, { name = it.replace("|", "") })
        Field("Stream-Adresse", url, { url = it }, placeholder = "https://…")
        err?.let { Text(it, fontSize = 11.sp, color = Hz.warnText) }
        ActionButton("Hinzufügen", {
            if (name.isBlank() || !url.trim().startsWith("http")) err = "Name und eine Adresse mit http:// oder https:// angeben"
            else { Settings.radioOwn = (Settings.radioOwn.lines().filter { it.isNotBlank() } + "${name.trim()}|${url.trim()}").joinToString("\n"); name = ""; url = ""; err = null }
        })
    }
    if (tv) Group("Befehle aus Home Assistant") {
        val cmd = ch.rolfwalker.hauszentrale.home.HaCommands
        val status by cmd.status.collectAsStateWithLifecycle()
        Toggle("Befehle annehmen", "Skripte in Home Assistant dürfen auf dieser Box Apps öffnen, pausieren, Lampen schalten, einen Timer starten und Infos auf den Hub schicken. Mit Google Home verbunden geht das per Sprache.", Settings.haCommands) { Settings.haCommands = it; cmd.restart() }
        if (Settings.haCommands) Text("Status: $status · Diese Box heisst «${ch.rolfwalker.hauszentrale.system.Device.name()}»", fontSize = 11.sp, color = if (status == "bereit") Hz.okText else Hz.muted)
    }
}

@Composable
private fun NotifyTvSettings() {
    var devices by remember { mutableStateOf(ch.rolfwalker.hauszentrale.sync.Notify.devices()) }
    Group("Benachrichtigungen vom Handy") {
        Toggle("Anzeigen", "Mitteilungen gekoppelter Handys erscheinen oben rechts, auch über Filmen", Settings.notifyShow) { Settings.notifyShow = it }
        if (devices.isEmpty()) Text("Noch kein Handy gekoppelt. Auf dem Handy: Einstellungen → «An Fernseher senden», hier «Übernehmen». Danach auf dem Handy die Apps wählen.", fontSize = 10.5.sp, color = Hz.muted)
        var off by remember { mutableStateOf(Settings.notifyOff) }
        devices.forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.weight(1f))
                ActionButton("Entkoppeln", { ch.rolfwalker.hauszentrale.sync.Notify.unpair(d.id); devices = ch.rolfwalker.hauszentrale.sync.Notify.devices() })
            }
            ch.rolfwalker.hauszentrale.sync.PhoneInfo.KINDS.forEach { (kind, label) ->
                val key = "${d.id}:$kind"
                Toggle(label, "auf dieser Box von «${d.name}»", key !in off) { on ->
                    off = if (on) off - key else off + key; Settings.notifyOff = off
                    ch.rolfwalker.hauszentrale.system.StatusOverlay.refresh()
                }
            }
        }
        if (devices.isNotEmpty()) Toggle("Bei Anruf pausieren", "Läuft etwas, hält diese Box es an, sobald ein Handy klingelt", Settings.callPause) { Settings.callPause = it }
        if (devices.size > 1) Text("Jedes Handy erscheint mit seinem Namen unten auf der Meldung. Was ein Handy überhaupt schickt, stellst du auf dem Handy ein.", fontSize = 10.5.sp, color = Hz.muted)
        Text("Diese Box heisst «${ch.rolfwalker.hauszentrale.system.Device.name()}». Bei mehreren Boxen lohnt sich ein eigener Name (Google-TV-Einstellungen → System → Info → Gerätename), so siehst du auf dem Handy, welche Box gekoppelt ist.", fontSize = 10.5.sp, color = Hz.muted)
    }
}

@Composable
private fun NotifyPhoneSettings() {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(ch.rolfwalker.hauszentrale.system.NotificationForwarder.granted(ctx)) }
    LifecycleResumeEffect(Unit) { granted = ch.rolfwalker.hauszentrale.system.NotificationForwarder.granted(ctx); onPauseOrDispose {} }
    var pick by remember { mutableStateOf(false) }
    Group("Benachrichtigungen an Fernseher") {
        var tvs by remember { mutableStateOf(ch.rolfwalker.hauszentrale.sync.Notify.tvs()) }
        LifecycleResumeEffect(Unit) { tvs = ch.rolfwalker.hauszentrale.sync.Notify.tvs(); onPauseOrDispose {} }
        val paired = tvs.isNotEmpty()
        Text(
            if (paired) "Meldungen gehen an jeden gekoppelten Fernseher, nur im Heimnetz und verschlüsselt. Weitere Fernseher: dort «Empfangen» öffnen und hier «An Fernseher senden» mit «Benachrichtigungen koppeln»."
            else "Noch nicht gekoppelt: oben «An Fernseher senden» ausführen, das koppelt dieses Handy mit dem Fernseher. Für mehrere Fernseher mit jedem einzeln.",
            fontSize = 10.5.sp, color = Hz.muted,
        )
        tvs.forEach { tv ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tv.name, fontSize = 13.sp, color = Hz.text)
                    Text(tv.host, fontSize = 10.5.sp, color = Hz.muted)
                }
                ActionButton("Entfernen", { ch.rolfwalker.hauszentrale.sync.Notify.forgetTv(tv); tvs = ch.rolfwalker.hauszentrale.sync.Notify.tvs() })
            }
        }
        if (!granted) {
            Text("Dafür braucht die App den Zugriff auf Benachrichtigungen. Sie liest nur die Apps, die du unten wählst.", fontSize = 10.5.sp, color = Hz.muted)
            ActionButton("Zugriff erlauben", { runCatching { ctx.startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }, primary = true)
        }
        var calls by remember { mutableStateOf(Settings.forwardCalls) }
        var batt by remember { mutableStateOf(Settings.forwardBattery) }
        var battAt by remember { mutableStateOf(Settings.forwardBatteryAt) }
        var alarm by remember { mutableStateOf(Settings.forwardAlarm) }
        Text("Was dieses Handy schickt. Auf jeder Box lässt sich zusätzlich wählen, was sie von welchem Handy zeigt.", fontSize = 10.5.sp, color = Hz.muted)
        Toggle("Anrufe", "Name des Anrufers auf dem Fernseher, auch WhatsApp und andere Anruf-Apps", calls) { calls = it; Settings.forwardCalls = it }
        Toggle("Akku-Warnung", "Unter $battAt %, solange das Handy nicht lädt", batt) { batt = it; Settings.forwardBattery = it }
        if (batt) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(10, 15, 20, 30).forEach { v -> ActionButton("$v %", { battAt = v; Settings.forwardBatteryAt = v }, primary = v == battAt) }
        }
        Toggle("Wecker", "Der nächste Wecker erscheint auf der Box in «Gute Nacht»", alarm) { alarm = it; Settings.forwardAlarm = it }
        Toggle("Nachrichten", "Mitteilungen der gewählten Apps", Settings.forwardEnabled) { Settings.forwardEnabled = it }
        Toggle("Ohne Nachrichtentext", "Der Fernseher zeigt nur App und Absender, nicht den Inhalt", Settings.forwardPrivate) { Settings.forwardPrivate = it }
        val n = Settings.forwardApps.size
        ActionButton(if (pick) "Liste schliessen" else "Apps wählen ($n gewählt)", { pick = !pick })
        if (pick) {
            val apps = remember {
                val pm = ctx.packageManager
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                    .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                    .filter { it.first != ctx.packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
            }
            apps.forEach { (pkg, label) ->
                Toggle(label, null, pkg in Settings.forwardApps) { on -> Settings.forwardApps = if (on) Settings.forwardApps + pkg else Settings.forwardApps - pkg }
            }
        }
        if (paired) ActionButton("Testmeldung senden", { ch.rolfwalker.hauszentrale.sync.Notify.send(ctx, "Hauszentrale", "Testmeldung", "So erscheint eine Benachrichtigung vom Handy auf dem Fernseher.") })
    }
}

@Composable
private fun HockeySettings(tv: Boolean) {
    val scope = rememberCoroutineScope()
    val hockey = ch.rolfwalker.hauszentrale.home.Hockey
    var url by remember { mutableStateOf(Settings.hockeyUrl) }
    var name by remember { mutableStateOf("Hauszentrale " + ch.rolfwalker.hauszentrale.system.Device.name()) }
    var pin by remember { mutableStateOf("") }
    var test by remember { mutableStateOf<Test?>(null) }
    var loggedIn by remember { mutableStateOf(Secrets.has(Secrets.HOCKEY_DEVICE)) }
    var teams by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var teamName by remember { mutableStateOf<String?>(null) }
    val st by hockey.state.collectAsStateWithLifecycle()

    fun check() = scope.launch {
        test = Test.Running
        hockey.restart()
        val err = hockey.refresh()
        val now = hockey.state.value
        test = if (err != null) Test.Fail(err) else Test.Ok("Verbunden · ${now.team?.name ?: "Team"}" + (hockeyLine(now)?.let { " · $it" } ?: ""))
    }

    Group("NHL") {
        Toggle("Nashville Predators", "Karte auf der Startseite, Livestand, Resultat am Morgen, Tabelle und Statistik der ganzen NHL. Braucht keine Anmeldung", Settings.nhl) { Settings.nhl = it; ch.rolfwalker.hauszentrale.home.Nhl.restart() }
    }
    Group("Hockey") {
        if (!loggedIn) {
            Text("Spiele, Live-Stand, Tabelle und Tore deines Teams aus deiner Hockey-App. Anmelden wie in der App auf dem Handy: mit einem Namen für diese Box und dem PIN. Die Hauszentrale behält nur das Geräte-Cookie, nicht den PIN; in der Hockey-App erscheint die Box unter Mehr → Geräte und lässt sich dort abmelden.", fontSize = 10.5.sp, color = Hz.muted)
            Field("Adresse", url, { url = it })
            Field("Name dieses Geräts", name, { name = it })
            Field("PIN", pin, { pin = it }, secret = true)
            ActionButton("Anmelden", {
                scope.launch {
                    test = Test.Running
                    val err = hockey.login(url, name, pin)
                    pin = ""
                    if (err != null) test = Test.Fail(err) else { loggedIn = true; check() }
                }
            }, primary = true)
        } else {
            Text("Angemeldet bei ${Settings.hockeyUrl.removePrefix("https://")} · Team: ${teamName ?: st.team?.name ?: Settings.hockeyTeam}", fontSize = 12.sp, color = Hz.text)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("Team wählen", { scope.launch { runCatching { hockey.teams() }.onSuccess { teams = it }.onFailure { test = Test.Fail(it.message ?: "Fehler") } } }, primary = true)
                ActionButton("Testen", { check() })
                ActionButton("Abmelden", { hockey.logout(); loggedIn = false; test = Test.Ok("Abgemeldet. In der Hockey-App unter Mehr → Geräte kannst du die Box auch dort entfernen.") })
            }
        }
        TestResult(test) {}
        if (tv) {
            Toggle("Tore einblenden", "Karte oben rechts mit Logo, Torschütze und Assists, auch über laufenden Apps", Settings.hockeyGoals) { Settings.hockeyGoals = it }
            Toggle("Strafen einblenden", "Wer für wie lange auf die Strafbank muss", Settings.hockeyPenalties) { Settings.hockeyPenalties = it }
            Toggle("Spielbeginn, Pausen und Schluss", "Anpfiff, Resultat nach jedem Drittel, Sieg oder Niederlage", Settings.hockeyStatus) { Settings.hockeyStatus = it }
        }
        teams?.let { all ->
            Choice("Team", all.map { it.second } + "Abbrechen", onPick = { i ->
                if (i < all.size) { Settings.hockeyTeam = all[i].first; teamName = all[i].second; check() }
                teams = null
            }, onDismiss = { teams = null })
        }
    }
}

@Composable
private fun PoschteSettings() {
    val scope = rememberCoroutineScope()
    var invite by remember { mutableStateOf("") }
    var test by remember { mutableStateOf<Test?>(null) }
    val st by ch.rolfwalker.hauszentrale.home.Poschte.state.collectAsStateWithLifecycle()
    Group("Einkaufsliste (Poschte!)") {
        if (st.configured) {
            Text("Angemeldet bei ${Settings.poschteUrl.removePrefix("https://")}" + (st.me?.let { " als $it" } ?: "") + ". Artikel hinzufügen geht auch hier, abhaken nur in Poschte!", fontSize = 12.sp, color = Hz.text)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("Neu laden", { scope.launch { test = Test.Running; test = ch.rolfwalker.hauszentrale.home.Poschte.refresh()?.let { Test.Fail(it) } ?: Test.Ok("${ch.rolfwalker.hauszentrale.home.Poschte.state.value.open} Artikel offen") } })
                ActionButton("Abmelden", { ch.rolfwalker.hauszentrale.home.Poschte.disconnect(); test = Test.Ok("Abgemeldet. In Poschte! unter Einstellungen → Geräte kannst du die Box auch dort entfernen.") })
            }
        } else {
            Text("In Poschte! unter Einstellungen «Weiteres Gerät anmelden» wählen und den Link hier einfügen (am Handy einfügen und an den Fernseher senden geht am einfachsten). Die Box bekommt damit ein eigenes Gerät in deinem Konto, das du in Poschte! jederzeit wieder entfernen kannst.", fontSize = 10.5.sp, color = Hz.muted)
            Field("Einladungs-Link", invite, { invite = it }, placeholder = "https://poschte.rolfwalker.ch/join#…")
            ActionButton("Anmelden", {
                scope.launch {
                    test = Test.Running
                    val err = ch.rolfwalker.hauszentrale.home.Poschte.connect(invite, "Hauszentrale " + ch.rolfwalker.hauszentrale.system.Device.name())
                    test = if (err != null) Test.Fail(err) else Test.Ok("Angemeldet · ${ch.rolfwalker.hauszentrale.home.Poschte.state.value.open} Artikel offen")
                    if (err == null) invite = ""
                }
            }, primary = true)
        }
        TestResult(test) {}
    }
}

@Composable
private fun BirthdaySettings(tv: Boolean) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val B = ch.rolfwalker.hauszentrale.home.Birthdays
    Group("Geburtstage (Adressbuch, CardDAV)") {
        Text("Bis zu zwei Adressbücher, zum Beispiel Hetzner-Webmail (https://webmail.your-server.de/rpc/, Benutzer ist die Mailadresse). Die Box liest die Kontakte einmal am Tag und behält nur Name und Geburtstag. Die Anmeldung dient auch dem Kalender.", fontSize = 10.5.sp, color = Hz.muted)
        var bdOn by remember { mutableStateOf(Settings.birthdays) }
        Toggle("Geburtstage abgleichen und anzeigen", "Aus: keine Geburtstage auf Startseite, Bildschirmschoner und in Meldungen, das Adressbuch wird nicht gelesen", bdOn) {
            bdOn = it; Settings.birthdays = it
            if (it) { B.reload(); scope.launch { B.refresh(ctx) } } else B.off()
        }
        for (i in 0 until B.ACCOUNTS) {
            var url by remember { mutableStateOf(B.url(i)) }
            var user by remember { mutableStateOf(B.user(i)) }
            var pw by remember { mutableStateOf("") }
            var test by remember { mutableStateOf<Test?>(null) }
            Text("Adressbuch ${i + 1}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.padding(top = 6.dp))
            Field("Adresse", url, { url = it }, placeholder = "https://webmail.your-server.de/rpc/")
            Field("Benutzer", user, { user = it }, placeholder = "name@domain.ch")
            Field("Passwort", pw, { pw = it }, secret = true, placeholder = if (Secrets.has(B.secretId(i))) "gespeichert (leer lassen = behalten)" else null)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("Speichern und testen", {
                    scope.launch {
                        val u = url.trim().let { if (it.isNotBlank() && !it.startsWith("http")) "https://$it" else it }
                        url = u
                        val pass = pw.ifBlank { Secrets.get(B.secretId(i)) ?: "" }
                        if (!u.startsWith("https://") || user.isBlank() || pass.isBlank()) { test = Test.Fail("Adresse (https://), Benutzer und Passwort ausfüllen"); return@launch }
                        test = Test.Running
                        runCatching { B.test(u, user.trim(), pass) }.onSuccess { n ->
                            if (i == 0) { Settings.carddav1Url = u; Settings.carddav1User = user.trim() } else { Settings.carddav2Url = u; Settings.carddav2User = user.trim() }
                            if (pw.isNotBlank()) { Secrets.set(B.secretId(i), pw); pw = "" }
                            test = Test.Ok("Gespeichert · $n Kontakte mit Geburtstag")
                            B.refresh(ctx)
                        }.onFailure { test = Test.Fail(it.message ?: "Fehler") }
                    }
                }, primary = true)
                if (B.accountConfigured(i)) ActionButton("Entfernen", {
                    Secrets.set(B.secretId(i), "")
                    if (i == 0) Settings.carddav1User = "" else Settings.carddav2User = ""
                    user = ""; pw = ""
                    B.reset(ctx)
                    scope.launch { B.refresh(ctx) }
                    test = Test.Ok("Adressbuch ${i + 1} entfernt")
                })
            }
            TestResult(test) {}
        }
        val bst by B.state.collectAsStateWithLifecycle()
        if (bst.list.isNotEmpty()) {
            var showList by remember { mutableStateOf(false) }
            ActionButton(if (showList) "Liste ausblenden" else "Alle ${bst.list.size} Geburtstage zeigen", { showList = !showList })
            if (showList) {
                val today = java.time.LocalDate.now()
                B.upcoming(500, today).forEach { b ->
                    Text(
                        b.name + (b.turns(today)?.let { " · wird $it" } ?: "") + " · " + birthdayWhen(b, today) + (b.daysUntil(today).takeIf { it > 1 }?.let { " (in $it Tagen)" } ?: ""),
                        fontSize = 12.sp, color = if (b.daysUntil(today) == 0) Pink else Hz.text,
                    )
                }
            }
        }
        if (tv) {
            Toggle("Am Geburtstag einblenden", "Karte oben rechts zwischen 08:00 und 21:00, einmal am Tag", Settings.birthdayNotes) { Settings.birthdayNotes = it }
            Toggle("Am Vorabend erinnern", "18:00 bis 22:30, wer morgen Geburtstag hat", Settings.birthdayEve) { Settings.birthdayEve = it }
        }
    }
}

@Composable
private fun StatusBarSettings() {
    val corners = listOf("oben rechts", "oben links", "unten rechts", "unten links", "Band oben", "Band unten")
    val dims = listOf("hell", "mittel", "dezent")
    var pick by remember { mutableStateOf<Int?>(null) }
    fun upd() = ch.rolfwalker.hauszentrale.system.StatusOverlay.refresh()
    Group("Statusleiste über anderen Apps") {
        Text("Klein in einer Ecke, nur wenn eine andere App läuft (Zattoo, YouTube …), nicht auf der Startseite und im Bildschirmschoner. Ausser der Uhr erscheint alles nur, wenn es gerade zählt.", fontSize = 10.5.sp, color = Hz.muted)
        Toggle("Statusleiste anzeigen", null, Settings.statusBar) { Settings.statusBar = it; upd() }
        if (Settings.statusBar) {
            Toggle("Uhr", null, Settings.statusClock) { Settings.statusClock = it; upd() }
            Toggle("Hockey live", "Spielstand mit Logos, Drittel und Spielzeit, nur während des Spiels", Settings.statusHockey) { Settings.statusHockey = it; upd() }
            Toggle("Warnungspunkt", "Roter Punkt mit Anzahl, wenn Proxmox, Netz oder Roboter eine Warnung haben", Settings.statusWarn) { Settings.statusWarn = it; upd() }
            Toggle("Synology-Warnungen", "Zählen oben im Chip «Warnungen», im roten Punkt und als Karte mit; aus: nur in der Synology-Kachel und unter «Warnungen»", Settings.statusSynology) { Settings.statusSynology = it; upd() }
            Toggle("Küchentimer", "Läuft mit, wenn du am Handy einen Timer startest", Settings.statusTimer) { Settings.statusTimer = it; upd() }
            Toggle("Regen-Vorwarnung", "«Regen in 20 Min», wenn es trocken ist und in der nächsten Stunde Regen oder Schnee kommt", Settings.statusRain) { Settings.statusRain = it; upd() }
            Toggle("Föhn-Vorwarnung", "«Föhn ab 14:00 · Böen bis 75 km/h», wenn in den nächsten 12 Stunden Föhn erwartet wird", Settings.statusFoehn) { Settings.statusFoehn = it; upd() }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("Lage: " + corners[Settings.statusCorner.coerceIn(0, 5)], { pick = 0 })
                ActionButton("Helligkeit: " + dims[Settings.statusDim.coerceIn(0, 2)], { pick = 1 })
            }
        }
        when (pick) {
            0 -> Choice("Lage", corners, onPick = { Settings.statusCorner = it; pick = null; upd() }, onDismiss = { pick = null })
            1 -> Choice("Helligkeit", dims, onPick = { Settings.statusDim = it; pick = null; upd() }, onDismiss = { pick = null })
        }
    }
}

@Composable
private fun AgendaSettings(tv: Boolean) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val A = ch.rolfwalker.hauszentrale.home.Agenda
    val B = ch.rolfwalker.hauszentrale.home.Birthdays
    val st by A.state.collectAsStateWithLifecycle()
    var url by remember { mutableStateOf(Settings.calUrl) }
    var acc by remember { mutableStateOf(Settings.calAccount) }
    var show by remember { mutableStateOf(Settings.calShow.toSet()) }
    var shift by remember { mutableStateOf(Settings.calShift) }
    var shiftName by remember { mutableStateOf(Settings.calShiftName) }
    var test by remember { mutableStateOf<Test?>(null) }
    var pickSymbol by remember { mutableStateOf<String?>(null) }
    var pickColor by remember { mutableStateOf<String?>(null) }
    fun save() {
        Settings.calShowRaw = show.joinToString("\n"); Settings.calShift = shift; Settings.calShiftName = shiftName.trim()
        A.reload(); scope.launch { A.refresh(ctx) }
    }
    Group("Kalender (CalDAV)") {
        Text("Termine und ein Schichtplan aus dem Kalender, mit der Anmeldung eines Adressbuchs von «Geburtstage». Bei Hetzner-Webmail ist die Adresse dieselbe wie fürs Adressbuch.", fontSize = 10.5.sp, color = Hz.muted)
        Field("Adresse", url, { url = it }, placeholder = "https://webmail.your-server.de/rpc/")
        val ready = (0 until B.ACCOUNTS).filter { B.accountConfigured(it) }
        if (ready.isEmpty()) Text("Zuerst oben bei «Geburtstage» ein Adressbuch mit Benutzer und Passwort speichern.", fontSize = 11.sp, color = Hz.warnText)
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ready.forEach { i -> ActionButton((if (acc == i) "✓ " else "") + "Anmeldung " + B.user(i), { acc = i }) }
        }
        if (ready.isNotEmpty()) ActionButton("Kalender laden", {
            scope.launch {
                val u = url.trim().let { if (it.isNotBlank() && !it.startsWith("http")) "https://$it" else it }
                url = u
                val i = if (acc in ready) acc else ready.first()
                acc = i
                test = Test.Running
                runCatching { A.discover(ctx, u, B.user(i), ch.rolfwalker.hauszentrale.data.Secrets.get(B.secretId(i)) ?: "") }
                    .onSuccess { l -> Settings.calUrl = u; Settings.calAccount = i; test = Test.Ok("${l.size} Kalender gefunden. Unten wählen, welche angezeigt werden.") }
                    .onFailure { test = Test.Fail(it.message ?: "Fehler") }
            }
        }, primary = true)
        TestResult(test) {}
        st.calendars.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.size(10.dp).background(c.color?.let { Color(it) } ?: Hz.blue, RoundedCornerShape(50)))
                Spacer(Modifier.width(8.dp))
                Text(c.name, fontSize = 13.sp, color = Hz.text, modifier = Modifier.weight(1f), maxLines = 1)
                ActionButton(if (c.href in show) "✓ Termine" else "Termine", { show = if (c.href in show) show - c.href else show + c.href; if (c.href == shift) shift = ""; save() })
                Spacer(Modifier.width(8.dp))
                ActionButton(if (c.href == shift) "✓ Schichtplan" else "Schichtplan", {
                    if (c.href == shift) shift = "" else {
                        shift = c.href; show = show - c.href
                        if (shiftName.isBlank()) shiftName = c.name.replace(Regex("^(Arbeitsplan|Schichtplan|Dienstplan)\\s*", RegexOption.IGNORE_CASE), "").ifBlank { c.name }
                    }
                    save()
                })
            }
        }
        val arts by ch.rolfwalker.hauszentrale.home.ShiftArt.arts.collectAsStateWithLifecycle()
        var artMsg by remember { mutableStateOf<Test?>(null) }
        var skLinked by remember { mutableStateOf(ch.rolfwalker.hauszentrale.data.Secrets.has(ch.rolfwalker.hauszentrale.data.Secrets.SCHICHTKLAR)) }
        var skInput by remember { mutableStateOf("") }
        run {
            Text("Schichtplan aus Schichtklar", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.padding(top = 6.dp))
            Text(if (!skLinked) "Einmal einrichten: in Schichtklar unter Widgets «Skript kopieren» drücken und hier einfügen. Danach liest die Hauszentrale den Plan mit Bildern direkt vom Server (nur lesen). Solange dort keine Schichten stehen, gilt der Schichtplan-Kalender. Geht mit «Übertragen» an die Boxen."
                else "Verbunden. ${arts.size} Vorlagen, ${arts.count { it.file != null }} mit Bild" + (arts.takeIf { it.isNotEmpty() }?.let { ": " + it.joinToString(", ") { a -> a.code.ifBlank { a.name } } } ?: "") +
                    (ch.rolfwalker.hauszentrale.home.ShiftArt.syncedAt().takeIf { it > 0 }?.let { " · Stand ${Fmt.ago(it)}" } ?: ""),
                fontSize = 10.5.sp, color = Hz.muted)
            if (!skLinked) {
                Field("Skript oder Link aus Schichtklar", skInput, { skInput = it }, secret = true, placeholder = "Schichtklar → Widgets → Skript kopieren")
                ActionButton("Verbinden", {
                    val link = A.schichtklarLink(skInput)
                    if (link == null) artMsg = Test.Fail("Darin ist kein Schichtklar-Link zu finden.")
                    else scope.launch {
                        artMsg = Test.Running
                        artMsg = runCatching { ch.rolfwalker.hauszentrale.home.ShiftArt.sync(link) }.fold({ (n, p) ->
                            ch.rolfwalker.hauszentrale.data.Secrets.set(ch.rolfwalker.hauszentrale.data.Secrets.SCHICHTKLAR, link); skLinked = true; skInput = ""; save()
                            Test.Ok("$n Vorlagen geladen, $p mit Bild.")
                        }, { Test.Fail(it.message ?: "Fehler") })
                    }
                }, primary = true)
            } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("Jetzt neu laden", { scope.launch { artMsg = Test.Running; artMsg = runCatching { ch.rolfwalker.hauszentrale.home.ShiftArt.sync() }.fold({ (n, p) -> Test.Ok("$n Vorlagen, $p mit Bild.") }, { Test.Fail(it.message ?: "Fehler") }) } })
                ActionButton("Trennen", { ch.rolfwalker.hauszentrale.data.Secrets.set(ch.rolfwalker.hauszentrale.data.Secrets.SCHICHTKLAR, ""); ch.rolfwalker.hauszentrale.home.ShiftArt.clear(); skLinked = false; artMsg = null; save() })
            }
            TestResult(artMsg) {}
            Text(A.shiftSource(ctx, st), fontSize = 10.5.sp, color = if (st.fromServer) Hz.text else Hz.muted)
            // Own symbols win over the pictures: say so and offer to drop them.
            val own = Settings.shiftSymbols.map { it.substringBefore('|') }
            if (own.isNotEmpty() && st.fromServer) {
                Text("Eigene Symbole statt Bild: " + own.joinToString(", "), fontSize = 10.5.sp, color = Hz.warnText)
                ActionButton("Bilder statt eigener Symbole zeigen", { Settings.shiftSymbolsRaw = ""; A.reload(); scope.launch { A.refresh(ctx) } })
            }
        }
        if (shift.isNotBlank() || st.fromServer) {
            Field("Name beim Schichtplan", shiftName, { shiftName = it.take(30) }, placeholder = "Valentyna")
            ActionButton("Name speichern", { save() })
            val titles = st.shifts.map { it.title.trim() }.distinct().sorted()
            if (titles.isNotEmpty()) {
                Text("Symbole der Schichten", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.padding(top = 6.dp))
                Text("Vorgabe nach dem Namen (Früh 🌅, Spät 🌇, Nacht 🌙, Frei 🏠 …), hier pro Schicht änderbar.", fontSize = 10.5.sp, color = Hz.muted)
                titles.forEach { t ->
                    val e = st.shifts.first { it.title.trim() == t }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        ShiftBadge(e, 26.dp); Spacer(Modifier.width(9.dp))
                        Text(t, fontSize = 13.sp, color = Hz.text, modifier = Modifier.weight(1f), maxLines = 1)
                        ActionButton("Symbol", { pickSymbol = t }); Spacer(Modifier.width(8.dp)); ActionButton("Farbe", { pickColor = t })
                    }
                }
            }
        }
        if (tv) Toggle("Termine im Bildschirmschoner", "Termine von heute (und am Abend die von morgen)", Settings.calNotes) { Settings.calNotes = it }
        if (st.updatedAt > 0) Text("${st.events.size} Einträge geladen · Stand ${Fmt.ago(st.updatedAt)}" + (st.error?.let { " · $it" } ?: ""), fontSize = 10.5.sp, color = if (st.error != null) Hz.warnText else Hz.muted)
    }
    fun setLook(title: String, symbol: String?, color: Long?) {
        val cur = A.look(title)
        val rest = Settings.shiftSymbols.filterNot { it.substringBefore('|').equals(title, true) }
        val line = if (symbol == "auto") null else "$title|${symbol ?: cur.symbol}|${java.lang.Long.toHexString(color ?: cur.color).uppercase()}"
        Settings.shiftSymbolsRaw = (rest + listOfNotNull(line)).joinToString("\n")
        A.reload(); scope.launch { A.refresh(ctx) }
    }
    pickSymbol?.let { t -> Choice("Symbol für «$t»", A.SYMBOLS + "Automatisch", onPick = { i -> setLook(t, if (i < A.SYMBOLS.size) A.SYMBOLS[i] else "auto", null); pickSymbol = null }, onDismiss = { pickSymbol = null }) }
    pickColor?.let { t ->
        val names = listOf("Orange", "Violett", "Blau", "Grün", "Türkis", "Rot", "Gelb", "Hellblau", "Pink", "Grau")
        Choice("Farbe für «$t»", names, onPick = { i -> setLook(t, null, A.PALETTE[i]); pickColor = null }, onDismiss = { pickColor = null })
    }
}
