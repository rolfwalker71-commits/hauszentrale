package ch.rolfwalker.hauszentrale.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * All settings in one place, backed by SharedPreferences and mirrored as Compose state.
 * Secrets (token, password) live in [Secrets], never here.
 */
object Settings {
    private lateinit var p: SharedPreferences

    fun init(ctx: Context) {
        p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        proxmoxUrl = p.getString("proxmoxUrl", "https://192.168.5.101:8006")!!
        proxmoxTokenId = p.getString("proxmoxTokenId", "root@pam!hauszentrale")!!
        proxmoxFingerprint = p.getString("proxmoxFingerprint", null)
        proxmoxName = p.getString("proxmoxName", "")!!
        serversRaw = p.getString("servers", "")!!
        synologyUrl = p.getString("synologyUrl", "https://192.168.5.5:5501")!!
        synologyUser = p.getString("synologyUser", "hauszentrale")!!
        synologyFingerprint = p.getString("synologyFingerprint", null)
        weatherName = p.getString("weatherName", "Altdorf UR")!!
        fritzUrl = p.getString("fritzUrl", "http://192.168.5.1:49000")!!
        fritzUser = p.getString("fritzUser", "")!!
        netEnabled = p.getBoolean("netEnabled", true)
        eufyEmail = p.getString("eufyEmail", "")!!
        weatherLat = p.getFloat("weatherLat", 46.8805f).toDouble()
        weatherLon = p.getFloat("weatherLon", 8.6444f).toDouble()
        favorites = p.getString("favorites", "")!!.split(',').filter { it.isNotBlank() }
        hiddenApps = p.getStringSet("hiddenApps", emptySet())!!.toSet()
        sound = p.getBoolean("sound", true)
        vibration = p.getBoolean("vibration", true)
        overlay = p.getBoolean("overlay", true)
        notifications = p.getBoolean("notifications", true)
        storageWarnPercent = p.getInt("storageWarnPercent", 90)
        monitorInBackground = p.getBoolean("monitorInBackground", false)
        homeOverride = p.getBoolean("homeOverride", true)
        stationClock = p.getBoolean("stationClock", false)
        flipClock = p.getBoolean("flipClock", true)
        landscape = p.getBoolean("landscape", true)
        notifyShow = p.getBoolean("notifyShow", true)
        robotNotes = p.getBoolean("robotNotes", true)
        notifyHost = p.getString("notifyHost", "")!!
        notifyTvName = p.getString("notifyTvName", "")!!
        notifyDeviceId = p.getString("notifyDeviceId", "")!!
        notifyTvs = p.getString("notifyTvs", "")!!.split(',').filter { it.isNotBlank() }
        forwardEnabled = p.getBoolean("forwardEnabled", false)
        forwardPrivate = p.getBoolean("forwardPrivate", false)
        forwardApps = p.getStringSet("forwardApps", emptySet())!!.toSet()
        forwardCalls = p.getBoolean("forwardCalls", true)
        forwardBattery = p.getBoolean("forwardBattery", true)
        forwardBatteryAt = p.getInt("forwardBatteryAt", 15)
        forwardAlarm = p.getBoolean("forwardAlarm", true)
        notifyOff = p.getStringSet("notifyOff", emptySet())!!.toSet()
        callPause = p.getBoolean("callPause", true)
        statusFoehn = p.getBoolean("statusFoehn", true)
        statusSynology = p.getBoolean("statusSynology", false)
        alertChip = p.getBoolean("alertChip", false)
        haUrl = p.getString("haUrl", "")!!
        haPhones = p.getString("haPhones", "")!!.split(',').filter { it.isNotBlank() }
        haBatteryAt = p.getInt("haBatteryAt", 15)
        speakOn = p.getBoolean("speakOn", false)
        speakTo = p.getString("speakTo", "")!!.split(',').filter { it.isNotBlank() }
        speakVolume = p.getInt("speakVolume", 0)
        speakQuietFrom = p.getInt("speakQuietFrom", 21)
        speakQuietTo = p.getInt("speakQuietTo", 7)
        speakTimer = p.getBoolean("speakTimer", true)
        speakWarn = p.getBoolean("speakWarn", true)
        speakWaste = p.getBoolean("speakWaste", true)
        speakPhone = p.getBoolean("speakPhone", true)
        radioOwn = p.getString("radioOwn", "")!!
        haCommands = p.getBoolean("haCommands", false)
        hubPinned = p.getString("hubPinned", "")!!.split(',').filter { it.isNotBlank() }
        hubNightOff = p.getBoolean("hubNightOff", true)
        hubHockey = p.getBoolean("hubHockey", true)
        hubHockeyNight = p.getBoolean("hubHockeyNight", true)
        paperlessUrl = p.getString("paperlessUrl", "")!!
        cardBottom = p.getBoolean("cardBottom", true)
        flightServer = p.getString("flightServer", "")!!
        flightSpecial = p.getBoolean("flightSpecial", true)
        flightPhotos = p.getBoolean("flightPhotos", true)
        flightOverhead = p.getBoolean("flightOverhead", false)
        flightSky = p.getBoolean("flightSky", true)
        flightPrivate = p.getBoolean("flightPrivate", false)
        flightFavorites = p.getString("flightFavorites", "")!!.split(',').filter { it.isNotBlank() }
        expectedRunning = p.getStringSet("expectedRunning", emptySet())!!.toSet()
        travelStations = parseStations(p.getString("travelStations", "Altdorf UR")!!).let { if (it == listOf("Altdorf UR") && !p.getBoolean("stations3", false)) { val l = it + "Altdorf UR, hl. Kreuz/Spital"; p.edit().putString("travelStations", l.joinToString(";")).putBoolean("stations3", true).apply(); l } else it }
        travelMinutes = p.getInt("travelMinutes", 0)
        warnPlz = p.getString("warnPlz", "6460")!!
        warnOverlayLevel = p.getInt("warnOverlayLevel", 3)
        civilOn = p.getBoolean("civilOn", true)
        civilCantons = p.getString("civilCantons", "UR")!!
        civilChip = p.getBoolean("civilChip", true)
        skyAnim = p.getBoolean("skyAnim", true)
        civilCard = p.getBoolean("civilCard", true)
        trafficWatch = p.getString("trafficWatch", DEFAULT_TRAFFIC_WATCH)!!.split(',').map { it.trim() }.filter { it.isNotBlank() }
        gotthardAlertMin = p.getInt("gotthardAlertMin", 30)
        people = p.getString("people", "")!!.split(',').filter { it.isNotBlank() }
        presenceNotes = p.getBoolean("presenceNotes", true)
        lampAutoDid = p.getString("lampAutoDid", "")!!
        guestSsid = p.getString("guestSsid", "")!!
        wasteArea = p.getInt("wasteArea", 295)
        wasteAreaName = p.getString("wasteAreaName", "Altdorf")!!
        wasteNotes = p.getBoolean("wasteNotes", true)
        atcUrl = p.getString("atcUrl", "")!!
        atcAuto = p.getBoolean("atcAuto", true)
        hockeyUrl = p.getString("hockeyUrl", "https://hockeyapp.rolfwalker.ch")!!
        hockeyTeam = p.getString("hockeyTeam", "101152")!!
        shopList = p.getString("shopList", "")!!
        hockeyGoals = p.getBoolean("hockeyGoals", true)
        hockeyPenalties = p.getBoolean("hockeyPenalties", true)
        hockeyStatus = p.getBoolean("hockeyStatus", true)
        nhl = p.getBoolean("nhl", true)
        hubNhlNight = p.getBoolean("hubNhlNight", false)
        poschteUrl = p.getString("poschteUrl", "https://poschte.rolfwalker.ch")!!
        carddav1Url = p.getString("carddav1Url", "https://webmail.your-server.de/rpc/")!!
        carddav1User = p.getString("carddav1User", "")!!
        carddav2Url = p.getString("carddav2Url", "https://webmail.your-server.de/rpc/")!!
        carddav2User = p.getString("carddav2User", "")!!
        birthdayNotes = p.getBoolean("birthdayNotes", true)
        birthdayEve = p.getBoolean("birthdayEve", false)
        statusBar = p.getBoolean("statusBar", true)
        statusClock = p.getBoolean("statusClock", true)
        statusHockey = p.getBoolean("statusHockey", true)
        statusWarn = p.getBoolean("statusWarn", true)
        statusTimer = p.getBoolean("statusTimer", true)
        statusWaste = p.getBoolean("statusWaste", true)
        statusRain = p.getBoolean("statusRain", true)
        morningCard = p.getBoolean("morningCard", true)
        weekReport = p.getBoolean("weekReport", true)
        statusMoon = p.getBoolean("statusMoon", true)
        statusCorner = p.getInt("statusCorner", 1)
        statusDim = p.getInt("statusDim", 1)
        calUrl = p.getString("calUrl", "https://webmail.your-server.de/rpc/")!!
        calAccount = p.getInt("calAccount", 0)
        calShowRaw = p.getString("calShow", "")!!
        calShift = p.getString("calShift", "")!!
        calShiftName = p.getString("calShiftName", "")!!
        shiftSymbolsRaw = p.getString("shiftSymbols", "")!!
        calNotes = p.getBoolean("calNotes", true)
    }

    var proxmoxUrl by pref("proxmoxUrl", "")
    var proxmoxTokenId by pref("proxmoxTokenId", "")
    var proxmoxFingerprint by prefN("proxmoxFingerprint")
    /** Name of the first Proxmox, only needed with several servers. */
    var proxmoxName by pref("proxmoxName", "")
    /** Further Proxmox and Backup Servers as JSON, see `home/Servers.kt`; tokens are in [Secrets]. */
    var serversRaw by pref("servers", "")
    var synologyUrl by pref("synologyUrl", "")
    var synologyUser by pref("synologyUser", "")
    var synologyFingerprint by prefN("synologyFingerprint")
    var weatherName by pref("weatherName", "")
    var fritzUrl by pref("fritzUrl", "")
    var fritzUser by pref("fritzUser", "")
    var netEnabled by prefB("netEnabled", true)
    var eufyEmail by pref("eufyEmail", "")
    var weatherLat by prefD("weatherLat", 0.0)
    var weatherLon by prefD("weatherLon", 0.0)

    /** Package names of the favourite row, in order. Empty = not chosen yet (filled from usage or alphabetically). */
    var favorites by prefList("favorites")
    var hiddenApps by prefSet("hiddenApps")

    /** Global switches for sound and vibration (apply to the whole app). */
    var sound by prefB("sound", true)
    var vibration by prefB("vibration", true)
    var overlay by prefB("overlay", true)
    var notifications by prefB("notifications", true)
    var storageWarnPercent by prefI("storageWarnPercent", 90)
    var monitorInBackground by prefB("monitorInBackground", false)
    var homeOverride by prefB("homeOverride", true)
    /** Second hand sweeps in 58.5 s and waits at twelve, the minute hand jumps. */
    var stationClock by prefB("stationClock", false)
    /** Flip clock (split-flap) instead of the analogue one. */
    var flipClock by prefB("flipClock", true)
    /** Mountain landscape (horizon from Altdorf) as background, chosen by time of day and weather. */
    var landscape by prefB("landscape", true)
    /** TV: show notifications from paired phones. */
    var notifyShow by prefB("notifyShow", true)
    /** TV: show a card when the robot changes what it does (putzt, wäscht Mopp, …). */
    var robotNotes by prefB("robotNotes", true)
    /** Phone: address of the paired TV, its own id, forwarding switches and chosen apps. */
    var notifyHost by pref("notifyHost", "")
    var notifyTvName by pref("notifyTvName", "")
    var notifyDeviceId by pref("notifyDeviceId", "")
    /** Phone: paired TVs as "id|name|address" (id empty for TVs paired before v0.20.0). */
    var notifyTvs by prefList("notifyTvs")
    var forwardEnabled by prefB("forwardEnabled", false)
    var forwardPrivate by prefB("forwardPrivate", false)
    var forwardApps by prefSet("forwardApps")
    /** Phone: incoming calls (name of the caller), low battery below [forwardBatteryAt] %, next alarm. */
    var forwardCalls by prefB("forwardCalls", true)
    var forwardBattery by prefB("forwardBattery", true)
    var forwardBatteryAt by prefI("forwardBatteryAt", 15)
    var forwardAlarm by prefB("forwardAlarm", true)
    /** TV: what this box does not show, per phone, as "deviceId:kind" (kinds in sync/PhoneInfo). */
    var notifyOff by prefSet("notifyOff")
    /** TV: pause what plays while a paired phone rings. */
    var callPause by prefB("callPause", true)
    /** TV: föhn expected within 12 hours as a chip in the status bar. */
    var statusFoehn by prefB("statusFoehn", true)
    /** TV: Synology warnings count in the red dot of the status bar (off: only Proxmox, network, robot). */
    var statusSynology by prefB("statusSynology", false)
    /** Start page: the chip «Alles in Ordnung / n Warnungen» at the top. */
    var alertChip by prefB("alertChip", false)
    /** Home Assistant (phones from the companion app): address; the token is in [Secrets]. */
    var haUrl by pref("haUrl", "")
    /** Entity prefixes of the phones to show; empty: all. */
    var haPhones by prefList("haPhones")
    /** Low-battery warning below this percentage. */
    var haBatteryAt by prefI("haBatteryAt", 15)
    /** This device speaks announcements by itself (one box only, so nothing is said twice; not transferred). */
    var speakOn by prefB("speakOn", false)
    /** media_player entities for announcements; volume in percent (0: leave as it is); quiet hours (full hours). */
    var speakTo by prefList("speakTo")
    var speakVolume by prefI("speakVolume", 0)
    var speakQuietFrom by prefI("speakQuietFrom", 21)
    var speakQuietTo by prefI("speakQuietTo", 7)
    var speakTimer by prefB("speakTimer", true)
    var speakWarn by prefB("speakWarn", true)
    var speakWaste by prefB("speakWaste", true)
    var speakPhone by prefB("speakPhone", true)
    /** Own radio stations, "name|address" per line. */
    var radioOwn by pref("radioOwn", "")
    /** TV: take commands from Home Assistant (event «hauszentrale», e.g. started by voice). */
    var haCommands by prefB("haCommands", false)
    /** TV: Hubs that show the information page all the time (by this box only, so not transferred); not in the quiet hours. */
    var hubPinned by prefList("hubPinned")
    var hubNightOff by prefB("hubNightOff", true)
    /** A running game of the favourite team fills the whole page; to its end also in the quiet hours. */
    var hubHockey by prefB("hubHockey", true)
    var hubHockeyNight by prefB("hubHockeyNight", true)
    /** Paperless-ngx address; API token and code are in [Secrets]. */
    var paperlessUrl by pref("paperlessUrl", "")
    /** TV: cards over running apps at the bottom right (else top right). */
    var cardBottom by prefB("cardBottom", true)

    /** Überflug server (Docker) for the aircraft around the house; its access key is in [Secrets]. */
    var flightServer by pref("flightServer", "")
    /** Note over running apps for Rega, military, emergencies and rare types. */
    var flightSpecial by prefB("flightSpecial", true)
    /** Flight cards with a photo of the aircraft from planespotters.net. */
    var flightPhotos by prefB("flightPhotos", true)
    /** Note for every aircraft right over the house (closer than 2,5 km, lower than 6000 m). */
    var flightOverhead by prefB("flightOverhead", false)
    /** Aircraft drawn into the mountain landscape where they really are. */
    var flightSky by prefB("flightSky", true)
    /** Also private flights (no airline); off: only airlines, Rega, military and emergencies. */
    var flightPrivate by prefB("flightPrivate", false)
    /** ICAO callsigns (RGA8, SWR38): a note on the TV as soon as one is in the air, anywhere. */
    var flightFavorites by prefList("flightFavorites")
    /** Air traffic control radio in the flight view: stream address entered by the user (e.g. a LiveATC feed). */
    var atcUrl by pref("atcUrl", "")
    /** The radio starts by itself when the flight view opens. */
    var atcAuto by prefB("atcAuto", true)
    var hockeyUrl by pref("hockeyUrl", "https://hockeyapp.rolfwalker.ch")
    var hockeyTeam by pref("hockeyTeam", "101152")
    /** The Poschte list this device adds to, as chosen last. */
    var shopList by pref("shopList", "")
    var hockeyGoals by prefB("hockeyGoals", true)
    var hockeyPenalties by prefB("hockeyPenalties", true)
    var hockeyStatus by prefB("hockeyStatus", true)
    /** Nashville Predators and the NHL (per device); [hubNhlNight]: their games, mostly at night, also in the quiet hours of the Hub. */
    var nhl by prefB("nhl", true)
    var hubNhlNight by prefB("hubNhlNight", false)
    var poschteUrl by pref("poschteUrl", "https://poschte.rolfwalker.ch")
    /** CardDAV address books for birthdays (user name here, password in [Secrets]). */
    var carddav1Url by pref("carddav1Url", "https://webmail.your-server.de/rpc/")
    var carddav1User by pref("carddav1User", "")
    var carddav2Url by pref("carddav2Url", "https://webmail.your-server.de/rpc/")
    var carddav2User by pref("carddav2User", "")
    /** Card on the day of a birthday, and one the evening before. */
    var birthdayNotes by prefB("birthdayNotes", true)
    var birthdayEve by prefB("birthdayEve", false)
    /** TV: status bar over other apps (clock, live hockey, warning dot, kitchen timer); corner 0 = top right, 1 top left, 2 bottom right, 3 bottom left; dim 0 bright, 1 medium, 2 faint. */
    var statusBar by prefB("statusBar", true)
    var statusClock by prefB("statusClock", true)
    var statusHockey by prefB("statusHockey", true)
    var statusWarn by prefB("statusWarn", true)
    var statusTimer by prefB("statusTimer", true)
    /** Status bar: the collection of tomorrow, the evening before (18:00–23:00). */
    var statusWaste by prefB("statusWaste", true)
    /** Status bar: «Regen in 20 Min» when rain comes within the hour. */
    var statusRain by prefB("statusRain", true)
    /** TV start page: «Guten Morgen» card from 05:00 to 09:00 (weather, shift, appointments, collection, birthdays, next connection). */
    var morningCard by prefB("morningCard", true)
    /** Birthdays from the address books: read and shown only when switched on (off since 23.12.2026). */
    var birthdays by prefB("birthdays", false)
    /** Sunday evening: homelab week report as a card over the picture. */
    var weekReport by prefB("weekReport", true)
    /** Band of the status bar: moon phase, illumination and the next full/new moon or moonrise. */
    var statusMoon by prefB("statusMoon", true)
    var statusCorner by prefI("statusCorner", 1)
    var statusDim by prefI("statusDim", 1)
    /** Calendars (CalDAV) with the login of address book [calAccount]: shown calendars (hrefs, one per line), the shift plan calendar and its person, shift symbols ("title|symbol|AARRGGBB" per line). */
    var calUrl by pref("calUrl", "https://webmail.your-server.de/rpc/")
    var calAccount by prefI("calAccount", 0)
    var calShowRaw by pref("calShow", "")
    val calShow: List<String> get() = calShowRaw.lines().filter { it.isNotBlank() }
    var calShift by pref("calShift", "")
    var calShiftName by pref("calShiftName", "")
    var shiftSymbolsRaw by pref("shiftSymbols", "")
    val shiftSymbols: List<String> get() = shiftSymbolsRaw.lines().filter { it.isNotBlank() }
    var calNotes by prefB("calNotes", true)

    /** Public transport: stations for the departure boards (transport.opendata.ch names, e.g. «Altdorf UR»). */
    /** Stations are kept with ";" between them: names like "Altdorf UR, hl. Kreuz/Spital" contain commas. */
    var travelStations by Delegate<List<String>>(emptyList(), { p.edit().putString("travelStations", it.joinToString(";")).putBoolean("stations3", true).apply() })
    fun parseStations(v: String) = (if (';' in v) v.split(';') else if (v.contains(", ") && v.split(',').size == 2 && v.substringAfter(", ").firstOrNull()?.isLowerCase() == true) listOf(v) else v.split(',')).map { it.trim() }.filter { it.isNotBlank() }
    /** Minutes to walk to the station: departures sooner than that are greyed out. */
    var travelMinutes by prefI("travelMinutes", 0)
    /** MeteoSwiss warnings for this postcode (4 digits). */
    var warnPlz by pref("warnPlz", "6460")
    /** TV: warnings from this level on appear over running apps (2–5; 6 = never). */
    var warnOverlayLevel by prefI("warnOverlayLevel", 3)
    /** Alertswiss: on/off, cantons (abbreviations, comma separated; nationwide messages always), red chip over apps, card when new. */
    var civilOn by prefB("civilOn", true)
    var civilCantons by pref("civilCantons", "UR")
    var civilChip by prefB("civilChip", true)
    var skyAnim by prefB("skyAnim", true)
    var civilCard by prefB("civilCard", true)
    fun civilCantonSet() = civilCantons.split(',', ' ', ';').map { it.trim().uppercase() }.filter { it.length == 2 }.toSet()
    /** Traffic messages (opentransportdata.swiss) containing one of these words are shown; key in [Secrets]. */
    var trafficWatch by prefList("trafficWatch")
    /** TV: note when the delay at the Gotthard reaches this many minutes (0 = never). */
    var gotthardAlertMin by prefI("gotthardAlertMin", 30)

    /** Who is at home: devices of the Fritzbox list per person, as "Name|MAC". */
    var people by prefList("people")
    /** TV: note when someone comes home. */
    var presenceNotes by prefB("presenceNotes", true)
    /** TV box only, not transferred: this lamp switches on when the TV runs after sunset ("" = off). */
    var lampAutoDid by pref("lampAutoDid", "")
    /** Waste calendar (ZAKU Sammelkalender): collection area id (295 = Altdorf), 0 = off. */
    var wasteArea by prefI("wasteArea", 295)
    /** Guest WLAN name typed in by hand; empty = read it from the Fritzbox. Its password lives in Secrets.GUEST_WIFI. */
    var guestSsid by pref("guestSsid", "")
    var wasteAreaName by pref("wasteAreaName", "Altdorf")
    /** TV: note the evening before a collection. */
    var wasteNotes by prefB("wasteNotes", true)

    const val DEFAULT_TRAFFIC_WATCH = "Gotthard,Göschenen,Erstfeld,Amsteg,Wassen,Seelisberg,Flüelen,Altdorf,Klausen,Susten,Furka,Oberalp,Uri"

    /** Guests (`node/vmid`) seen running; a stopped one in this set raises a warning until acknowledged. */
    var expectedRunning by prefSet("expectedRunning")

    // --- tiny delegates: Compose state + immediate write ---
    private class Box<T>(var v: T)

    private fun pref(key: String, def: String) = Delegate(def, { p.edit().putString(key, it).apply() })
    private fun prefN(key: String) = Delegate<String?>(null, { p.edit().putString(key, it).apply() })
    private fun prefB(key: String, def: Boolean) = Delegate(def, { p.edit().putBoolean(key, it).apply() })
    private fun prefI(key: String, def: Int) = Delegate(def, { p.edit().putInt(key, it).apply() })
    private fun prefD(key: String, def: Double) = Delegate(def, { p.edit().putFloat(key, it.toFloat()).apply() })
    private fun prefList(key: String) = Delegate<List<String>>(emptyList(), { p.edit().putString(key, it.joinToString(",")).apply() })
    private fun prefSet(key: String) = Delegate<Set<String>>(emptySet(), { p.edit().putStringSet(key, it).apply() })

    class Delegate<T>(initial: T, private val write: (T) -> Unit) {
        private var state = mutableStateOf(initial)
        private var loaded = false
        operator fun getValue(thisRef: Any?, prop: kotlin.reflect.KProperty<*>): T = state.value
        operator fun setValue(thisRef: Any?, prop: kotlin.reflect.KProperty<*>, value: T) {
            val changed = state.value != value
            state.value = value
            // the first assignment in init() only loads; later ones persist
            if (loaded && changed) write(value)
            loaded = true
        }
    }
}
