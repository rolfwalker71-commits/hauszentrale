package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Http
import ch.rolfwalker.hauszentrale.system.WarningOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/** One aircraft from the Überflug server, metric. */
data class Plane(
    val hex: String,
    val callsign: String?,
    val flight: String?,
    val reg: String?,
    val type: String?,
    val typeName: String?,
    val lat: Double,
    val lon: Double,
    val altM: Double?,
    val onGround: Boolean,
    val speedKmh: Double?,
    val track: Double?,
    val vrateMs: Double?,
    val squawk: String?,
    val category: String?,
    val military: Boolean,
    val emergency: String?,
    val distKm: Double,
    val bearing: Double,
    val airline: String?,
    val airlineIcao: String?,
    val airlineColor: Long?,
    val airlineLogo: String?,
    val from: String?,
    val to: String?,
    val fromName: String?,
    val toName: String?,
    val fromLat: Double? = null,
    val fromLon: Double? = null,
    val toLat: Double? = null,
    val toLon: Double? = null,
    /** The route the database gave ("SVQ → STN") when it cannot be this flight's; from and to are then empty. */
    val routeDoubt: String? = null,
) {
    /** How people say it: LX 1612, else the callsign or the registration. */
    val label: String get() = flight?.takeIf { it.isNotBlank() } ?: callsign?.takeIf { it.isNotBlank() } ?: reg ?: hex.uppercase()
    val route: String? get() = if (from != null || to != null) "${from ?: "?"} → ${to ?: "?"}" else null
    val rega: Boolean get() = airlineIcao == "RGA" || callsign?.startsWith("RGA") == true || callsign?.startsWith("SAZ") == true || callsign?.startsWith("REGA") == true
    val helicopter: Boolean get() = category == "A7"
    val alarm: Boolean get() = emergency != null || squawk == "7500" || squawk == "7600" || squawk == "7700"
    val rare: Boolean get() = type in RARE
    /** Under 1'500 m above sea level within 10 km (the valley floor is at about 450 m; no airfield near). */
    val low: Boolean get() = !onGround && (altM ?: 99_999.0) < 1_500 && distKm <= 10 && (speedKmh ?: 0.0) >= 60
    /** Airline flight: an airline is known, or the callsign is an ICAO airline code with a number (SWR38). */
    val commercial: Boolean get() = airlineIcao != null || callsign?.matches(Regex("^[A-Z]{3}[0-9][0-9A-Z]*$")) == true
    /** Shown unless private flights are switched off: airlines, Rega, military, emergencies. */
    val wanted: Boolean get() = commercial || rega || military || alarm

    /** Why this one is worth a note, or null. */
    val special: String? get() = when {
        alarm -> "Notfall" + (squawk?.takeIf { it in setOf("7500", "7600", "7700") }?.let { " (Squawk $it)" } ?: "")
        rega -> "Rega"
        military -> "Militär"
        rare -> "Seltener Typ"
        helicopter -> "Helikopter"
        low -> "Tiefflug"
        else -> null
    }

    companion object {
        val RARE = setOf("A388", "B748", "B744", "A124", "A225", "AN22", "A400", "C17", "C5M", "B52", "CONC", "DC3", "JU52", "DC6", "L049", "A3ST", "A337", "BLCF", "B703", "IL76", "IL62", "SR71", "U2")
    }
}

/** A flight this aircraft made since yesterday (OpenSky); airports as ICAO codes. */
data class PastFlight(val callsign: String?, val from: String?, val to: String?, val departed: Long, val arrived: Long)

/**
 * What the Überflug server adds for one aircraft when it has the keys: times from Flightradar24, past flights from
 * OpenSky, contrails and clouds at its level from Open-Meteo. Each part may be missing.
 */
data class FlightExtra(
    val takeoff: Long? = null,
    val runwayTakeoff: String? = null,
    val landed: Long? = null,
    val runwayLanded: String? = null,
    /** Flightradar24's arrival estimate (ms). */
    val eta: Long? = null,
    val to: String? = null,
    /** Where it really goes when it differs (diversion). */
    val toActual: String? = null,
    val history: List<PastFlight> = emptyList(),
    /** persistent, short or none; null when unknown. */
    val contrail: String? = null,
    val tempC: Int? = null,
    val humidityIce: Int? = null,
    val levelHpa: Int? = null,
    val cloudsLow: Int = 0,
    val cloudsMid: Int = 0,
    val cloudsHigh: Int = 0,
)

/** An aircraft with where it flew and its height over time (ms to metres), as far back as the server saw it (two hours at most). */
data class FlightTrack(val plane: Plane?, val trail: List<Pair<Double, Double>>, val heights: List<Pair<Long, Double>>)

/** One row of an airport board: the other end is [place]; [time] is the landing or take-off (ms). */
data class BoardRow(
    val hex: String,
    val flight: String,
    val callsign: String?,
    val airline: String?,
    val airlineIcao: String?,
    val airlineLogo: String?,
    val airlineColor: Long?,
    val place: String?,
    val placeCode: String?,
    val time: Long?,
    /** approach, landing, landed, taxi or departed */
    val status: String,
    val minutes: Int?,
    val type: String?,
    /** [time] is Flightradar24's estimate. */
    val fr24: Boolean,
)

data class AirportBoard(val icao: String, val name: String, val at: Long?, val arrivals: List<BoardRow>, val departures: List<BoardRow>)

data class FlightState(
    val configured: Boolean = false,
    val planes: List<Plane> = emptyList(),
    /** When the server fetched the data (ms since epoch). */
    val at: Long = 0,
    val radiusKm: Double = 50.0,
    val live: Boolean = false,
    val error: String? = null,
    /** Recent positions per aircraft (lat, lon), oldest first, for short trails. */
    val trails: Map<String, List<Pair<Double, Double>>> = emptyMap(),
    val homeLat: Double = 0.0,
    val homeLon: Double = 0.0,
    /** Favourite callsign → the aircraft while it flies, null when it is not in the air; missing = not checked yet. */
    val favorites: Map<String, Plane?> = emptyMap(),
    /** Flightradar24 times of the favourites in the air (take-off, arrival estimate), by callsign. */
    val favTimes: Map<String, FlightExtra> = emptyMap(),
    /** The place the live view looks at instead of the house (e.g. an airport), or null for home. */
    val area: Flights.Area? = null,
)

/**
 * Aircraft around the house, from the own Überflug server (Docker): a live socket while a screen shows them
 * (5 s), otherwise its latest background snapshot every minute (for the notes over running apps).
 */
object Flights {
    /** A place to watch instead of the house. */
    data class Area(val name: String, val lat: Double, val lon: Double)

    val AREAS = listOf(
        Area("LSZH Zürich", 47.4581, 8.5481), Area("LFSB Basel", 47.5896, 7.5299), Area("LSZB Bern", 46.9141, 7.4971),
        Area("LSGG Genf", 46.2381, 6.1090), Area("LSZA Lugano", 46.0040, 8.9106), Area("LSZC Buochs", 46.9744, 8.3969),
    )

    @Volatile private var area: Area? = null

    private fun watchMessage(): String = area?.let { """{"watch":{"lat":${it.lat},"lon":${it.lon}}}""" } ?: """{"watch":"home"}"""

    /** Live view around another place (null: the house again); only while the flight screen is open. */
    @Synchronized fun setArea(a: Area?) {
        if (a == area) return
        area = a
        _state.value = _state.value.copy(planes = emptyList(), trails = emptyMap(), at = 0, area = a, error = null)
        socket?.send(watchMessage())
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(FlightState())
    val state: StateFlow<FlightState> = _state
    private lateinit var app: Context

    private var liveUsers = 0
    private var viewUsers = 0
    private var bgUsers = 0
    /** The home screen found the server's background data stale (mode "on demand"): it goes live instead. */
    private var staleFallback = false
    private var socket: WebSocket? = null
    private var pollJob: Job? = null
    private var pollEvery = 0L
    private var retryJob: Job? = null
    private val noted = LinkedHashMap<String, Long>()
    private var favJob: Job? = null
    /** Favourite → when it was last seen in the air (a new note only after 30 minutes without). */
    private val favSeen = mutableMapOf<String, Long>()
    /** Favourite → when its Flightradar24 times were last asked (they cost credits: every 15 minutes, 5 near landing). */
    private val favAsked = mutableMapOf<String, Long>()
    /** Favourite → it was in the air at the last check, so seeing it on the ground means it has landed. */
    private val favAir = mutableMapOf<String, Boolean>()

    val configured: Boolean get() = Settings.flightServer.isNotBlank() && Secrets.has(Secrets.FLIGHT_TOKEN)

    private val client by lazy { Http.client.newBuilder().pingInterval(25, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build() }

    fun init(ctx: Context) {
        app = ctx.applicationContext
        _state.value = FlightState(configured = configured)
        demo()
    }

    /**
     * Preview without a server: a snapshot in `flightdemo.json` (app folder on the external storage, only reachable
     * by adb) is shown as if it came live; "favorites" maps callsigns to aircraft,
     * "extra" and "track" are answers of /api/extra and /api/track. Nothing is fetched or sent.
     */
    @Volatile private var demoExtra: JsonObject? = null
    @Volatile private var demoTrack: JsonObject? = null
    private fun demo() {
        val f = java.io.File(app.getExternalFilesDir(null), "flightdemo.json")
        if (!f.exists()) return
        scope.launch {
            val o = runCatching { json.parseToJsonElement(f.readText()).jsonObject }.getOrNull() ?: return@launch
            demoExtra = o.o("extra"); demoTrack = o.o("track")
            val favs = o.o("favorites")?.mapValues { (_, v) -> runCatching { plane(v.jsonObject) }.getOrNull() }.orEmpty()
            while (isActive && f.exists()) {
                o.o("snapshot")?.let { take(it, live = true) }
                _state.value = _state.value.copy(favorites = favs)
                delay(5_000)
            }
            demoExtra = null; demoTrack = null
            // file removed: back to the real state
            _state.value = FlightState(configured = configured)
        }
    }

    fun normalize(input: String): String {
        val t = input.trim().trimEnd('/')
        return if (t.isEmpty() || t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
    }

    private fun request(path: String): Request.Builder? {
        val token = Secrets.get(Secrets.FLIGHT_TOKEN) ?: return null
        val base = Settings.flightServer.ifBlank { return null }
        return Request.Builder().url(base + path).header("Authorization", "Bearer $token").header("User-Agent", Http.USER_AGENT)
    }

    // --- who needs the data ---------------------------------------------------------------------------------

    /** The flight screen: live every 5 s. */
    @Synchronized fun acquireLive() { liveUsers++; update() }
    @Synchronized fun releaseLive() {
        liveUsers = (liveUsers - 1).coerceAtLeast(0)
        if (liveUsers == 0 && area != null) { area = null; socket?.send(watchMessage()); _state.value = _state.value.copy(planes = emptyList(), trails = emptyMap(), at = 0, area = null) }
        update()
    }

    /** The home screen: the server's own background data every 20 s (no extra requests to the sources). */
    @Synchronized fun acquireView() { viewUsers++; update() }
    @Synchronized fun releaseView() { viewUsers = (viewUsers - 1).coerceAtLeast(0); if (viewUsers == 0) staleFallback = false; update() }

    /** The monitor service: the server's background data once a minute, for the notes. */
    @Synchronized fun acquire() { bgUsers++; update() }
    @Synchronized fun release() { bgUsers = (bgUsers - 1).coerceAtLeast(0); update() }

    /** After the settings changed. */
    @Synchronized fun restart() {
        socket?.close(1000, null); socket = null
        pollJob?.cancel(); pollJob = null
        retryJob?.cancel(); retryJob = null
        staleFallback = false
        _state.value = FlightState(configured = configured)
        update()
    }

    @Synchronized private fun update() {
        val wantLive = configured && (liveUsers > 0 || (viewUsers > 0 && staleFallback))
        if (wantLive && socket == null && retryJob?.isActive != true) openSocket()
        if (!wantLive) { socket?.close(1000, null); socket = null; retryJob?.cancel(); retryJob = null }
        val every = when {
            !configured || wantLive -> 0L
            viewUsers > 0 -> 20_000L
            bgUsers > 0 -> 60_000L
            else -> 0L
        }
        if (every != pollEvery || (every > 0 && pollJob?.isActive != true)) {
            pollJob?.cancel(); pollJob = null; pollEvery = every
            if (every > 0) pollJob = scope.launch { while (isActive) { pollNow(); delay(every) } }
        }
        if (!wantLive && _state.value.live) _state.value = _state.value.copy(live = false)
        // favourites: on the TV all the time (for the notes), elsewhere while the flight screen is open
        val tv = ::app.isInitialized && ch.rolfwalker.hauszentrale.system.Device.isTv(app)
        val wantFav = configured && Settings.flightFavorites.isNotEmpty() && ((tv && bgUsers > 0) || liveUsers > 0)
        if (wantFav && favJob?.isActive != true) favJob = scope.launch { while (isActive) { checkFavorites(); delay(120_000) } }
        if (!wantFav) { favJob?.cancel(); favJob = null }
    }

    // --- favourites ---------------------------------------------------------------------------------------

    /** Adds a flight number, callsign or registration; the server reads it as an ICAO callsign. Returns it, or throws. */
    suspend fun addFavorite(input: String): String {
        val q = input.trim()
        require(q.length in 2..12) { "Bitte ein Rufzeichen wie RGA8 oder eine Flugnummer wie LX 38" }
        val found = get("/api/find?q=" + java.net.URLEncoder.encode(q, "UTF-8"))
        val cs = (found?.s("callsign") ?: found?.a("aircraft")?.firstOrNull()?.jsonObject?.s("callsign")?.trim() ?: q.uppercase().filter { it.isLetterOrDigit() })
            .takeIf { it.matches(Regex("^[A-Z0-9]{2,8}$")) } ?: error("Das ist kein gültiges Rufzeichen")
        if (cs !in Settings.flightFavorites) Settings.flightFavorites = Settings.flightFavorites + cs
        synchronized(this) { update() }
        scope.launch { checkFavorites() }
        return cs
    }

    fun removeFavorite(cs: String) {
        Settings.flightFavorites = Settings.flightFavorites - cs
        favSeen.remove(cs)
        _state.value = _state.value.copy(favorites = _state.value.favorites - cs)
        synchronized(this) { update() }
    }

    fun toggleFavorite(p: Plane) {
        val cs = p.callsign?.trim()?.takeIf { it.isNotEmpty() } ?: return
        if (cs in Settings.flightFavorites) removeFavorite(cs)
        else { Settings.flightFavorites = Settings.flightFavorites + cs; synchronized(this) { update() }; scope.launch { checkFavorites() } }
    }

    /** One aircraft anywhere (the server follows it worldwide), with its trail of the last two hours, oldest first. */
    suspend fun track(hex: String): FlightTrack {
        val o = demoTrack?.takeIf { it.o("aircraft").s("hex").let { h -> h == null || h == hex } } ?: get("/api/track/" + hex.lowercase()) ?: return FlightTrack(null, emptyList(), emptyList())
        return trackOf(o)
    }

    /** Trail points are [lat, lon, altitude in m or null, time in ms]. */
    internal fun trackOf(o: JsonObject): FlightTrack {
        val points = o.a("trail")?.mapNotNull { e -> runCatching { e.jsonArray.map { v -> v.jsonPrimitive.doubleOrNull } }.getOrNull()?.takeIf { it.size >= 2 && it[0] != null && it[1] != null } }.orEmpty()
        return FlightTrack(
            o.o("aircraft")?.let { runCatching { plane(it) }.getOrNull() },
            points.map { it[0]!! to it[1]!! },
            points.mapNotNull { p -> val alt = p.getOrNull(2); val at = p.getOrNull(3); if (alt != null && at != null) at.toLong() to alt else null },
        )
    }

    /** FR24 times, OpenSky history and the sky at its level; null when the server has none of it (older server, no keys). */
    suspend fun extra(p: Plane): FlightExtra? {
        demoExtra?.let { return extraOf(it) }
        val q = buildList {
            p.callsign?.trim()?.takeIf { it.isNotEmpty() }?.let { add("callsign=" + java.net.URLEncoder.encode(it, "UTF-8")) }
            if (p.altM != null && !p.onGround) { add("lat=${p.lat}"); add("lon=${p.lon}"); add("alt=${p.altM.toInt()}") }
        }.joinToString("&")
        val o = runCatching { get("/api/extra/" + p.hex.lowercase() + if (q.isEmpty()) "" else "?$q") }.getOrNull() ?: return null
        return extraOf(o)
    }

    private fun extraOf(o: JsonObject): FlightExtra? {
        val t = o.o("times")
        val sky = o.o("sky")
        val history = o.a("history")?.mapNotNull { e ->
            val h = e as? JsonObject ?: return@mapNotNull null
            PastFlight(h.s("callsign")?.trim(), h.s("from"), h.s("to"), h.l("departed") ?: return@mapNotNull null, h.l("arrived") ?: 0L)
        }.orEmpty()
        if (t == null && sky == null && history.isEmpty()) return null
        return FlightExtra(
            takeoff = t.l("takeoff"), runwayTakeoff = t.s("runwayTakeoff"), landed = t.l("landed"), runwayLanded = t.s("runwayLanded"),
            eta = t.l("eta"), to = t.s("to"), toActual = t.s("toActual"), history = history,
            contrail = sky.s("contrail"), tempC = sky.d("tempC")?.toInt(), humidityIce = sky.d("humidityIce")?.toInt(), levelHpa = sky.d("levelHpa")?.toInt(),
            cloudsLow = sky.o("clouds").d("low")?.toInt() ?: 0, cloudsMid = sky.o("clouds").d("mid")?.toInt() ?: 0, cloudsHigh = sky.o("clouds").d("high")?.toInt() ?: 0,
        )
    }

    /** Live arrivals and departures around an airport, as the server sees them (no timetable). */
    suspend fun board(icao: String): AirportBoard {
        val o = get("/api/board/" + icao.uppercase()) ?: error("Server nicht eingerichtet")
        fun rows(key: String) = o.a(key)?.mapNotNull { e ->
            val r = e as? JsonObject ?: return@mapNotNull null
            val al = r.o("airline")
            BoardRow(
                hex = r.s("hex") ?: return@mapNotNull null, flight = r.s("flight") ?: r.s("callsign")?.trim() ?: return@mapNotNull null,
                callsign = r.s("callsign")?.trim(), airline = al.s("short") ?: al.s("name"), airlineIcao = al.s("icao"), airlineLogo = al.s("logo"),
                airlineColor = al.s("color")?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { 0xFF000000 or it },
                place = r.s("place"), placeCode = r.s("placeCode"), time = r.l("time"), status = r.s("status") ?: "approach",
                minutes = r.d("minutes")?.toInt(), type = r.s("type"), fr24 = r.b("fr24") ?: false,
            )
        }.orEmpty()
        val ap = o.o("airport")
        return AirportBoard(ap.s("icao") ?: icao, ap.s("city") ?: ap.s("name") ?: icao, o.l("at"), rows("arrivals"), rows("departures"))
    }

    /** Flights for a flight number, callsign or registration, worldwide; empty when none is in the air. */
    suspend fun find(input: String): List<Plane> {
        val q = input.trim()
        require(q.length in 2..12) { "Bitte eine Flugnummer wie LX 38, ein Rufzeichen wie SWR38 oder ein Kennzeichen wie HB-JNA" }
        val o = get("/api/find?q=" + java.net.URLEncoder.encode(q, "UTF-8")) ?: error("Server nicht eingerichtet")
        return o.a("aircraft")?.mapNotNull { runCatching { plane(it.jsonObject) }.getOrNull() }.orEmpty()
    }

    private val favLock = kotlinx.coroutines.sync.Mutex()

    suspend fun checkFavorites() {
        if (!favLock.tryLock()) return
        try {
            for (cs in Settings.flightFavorites) {
                val res = runCatching { get("/api/flight/$cs") }.getOrElse { continue }
                val found = res?.a("aircraft")?.mapNotNull { runCatching { plane(it.jsonObject) }.getOrNull() }.orEmpty()
                val plane = found.firstOrNull { !it.onGround }
                _state.value = _state.value.copy(favorites = _state.value.favorites + (cs to plane))
                val now = System.currentTimeMillis()
                if (plane != null) {
                    val known = _state.value.favTimes[cs]
                    val nearLanding = known?.eta?.let { it - now < 25 * 60_000 } == true
                    val asked = favAsked[cs]
                    if (asked == null || now - asked > (if (nearLanding) 5 else 15) * 60_000) {
                        favAsked[cs] = now
                        extra(plane)?.let { _state.value = _state.value.copy(favTimes = _state.value.favTimes + (cs to it)) }
                    }
                    val last = favSeen[cs]
                    favSeen[cs] = now
                    if (last == null || now - last > 30 * 60_000) noteFavorite(plane, timesLine(_state.value.favTimes[cs]))
                } else {
                    val ground = found.firstOrNull { it.onGround }
                    if (favAir[cs] == true && ground != null) noteLanded(ground, _state.value.favTimes[cs])
                    if (ground != null || found.isEmpty()) {
                        favAsked.remove(cs)
                        _state.value = _state.value.copy(favTimes = _state.value.favTimes - cs)
                    }
                }
                favAir[cs] = plane != null
                delay(2_000)
            }
        } finally { favLock.unlock() }
    }

    private val hhmm = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
    private fun clock(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).format(hhmm)

    /** «Gestartet 13:07 (Piste 32) · Ankunft ca. 14:35 in SFO» from Flightradar24; null when it said nothing. */
    fun timesLine(x: FlightExtra?): String? {
        if (x == null) return null
        val start = x.takeoff?.let { "Gestartet ${clock(it)}" + (x.runwayTakeoff?.let { r -> " (Piste $r)" } ?: "") }
        val dest = x.toActual ?: x.to
        val arrive = x.eta?.let { "Ankunft ca. ${clock(it)}" + (dest?.let { d -> " in $d" } ?: "") }
        val diverted = x.toActual?.let { "umgeleitet" }
        return listOfNotNull(start, arrive, diverted).joinToString(" · ").ifEmpty { null }
    }

    private fun noteFavorite(p: Plane, times: String?) {
        if (!::app.isInitialized || !Settings.overlay) return
        if (ch.rolfwalker.hauszentrale.system.Device.isTv(app) && ch.rolfwalker.hauszentrale.system.Device.canDrawOverlays(app)) showCard(p, true, times = times)
    }

    /** A favourite seen in the air before is now on the ground. */
    private fun noteLanded(p: Plane, x: FlightExtra?) {
        if (!::app.isInitialized || !Settings.overlay) return
        if (!ch.rolfwalker.hauszentrale.system.Device.isTv(app) || !ch.rolfwalker.hauszentrale.system.Device.canDrawOverlays(app)) return
        val where = x?.toActual ?: x?.to ?: p.toName ?: p.to
        val line = listOfNotNull("Gelandet um ${clock(System.currentTimeMillis())}" + (where?.let { " in $it" } ?: ""), x?.takeoff?.let { "gestartet ${clock(it)}" }).joinToString(" · ")
        showCard(p, true, label = "FAVORIT GELANDET", times = line)
    }

    /** The card over running apps, with a photo of the aircraft when one comes within a few seconds. */
    private fun showCard(p: Plane, favorite: Boolean, label: String? = null, times: String? = null) {
        scope.launch(Dispatchers.IO) {
            val photo = if (Settings.flightPhotos) runCatching { ch.rolfwalker.hauszentrale.net.PlanePhotos.fetch(p.hex, p.reg) }.getOrNull() else null
            WarningOverlay.flight(app, p, favorite, photo, label, times)
        }
    }

    private suspend fun get(path: String): JsonObject? {
        val req = request(path)?.build() ?: return null
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            client.newCall(req).execute().use { r ->
                when {
                    r.code == 401 -> error("Der Zugangsschlüssel stimmt nicht")
                    !r.isSuccessful -> error(runCatching { json.parseToJsonElement(r.body.string()).jsonObject.s("error") }.getOrNull() ?: "Der Server antwortet mit ${r.code}")
                    else -> json.parseToJsonElement(r.body.string()).jsonObject
                }
            }
        }
    }

    // --- live socket ----------------------------------------------------------------------------------------

    private fun openSocket() {
        val req = request("/api/live")?.let { b ->
            val url = Settings.flightServer.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/api/live"
            b.url(url).build()
        } ?: return
        socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(watchMessage())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                if (msg.s("type") == "snapshot") msg.o("snapshot")?.let { take(it, live = true) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (code == 1008) fail(webSocket, "Der Zugangsschlüssel stimmt nicht", retry = false)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                fail(webSocket, if (response?.code == 401) "Der Zugangsschlüssel stimmt nicht" else "Server nicht erreichbar (${t.message ?: t.javaClass.simpleName})", retry = response?.code != 401)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (code != 1000) fail(webSocket, "Verbindung getrennt", retry = true)
            }
        })
    }

    @Synchronized private fun fail(ws: WebSocket, text: String, retry: Boolean) {
        if (socket !== ws) return
        socket = null
        _state.value = _state.value.copy(error = text, live = false)
        if (retry) retryJob = scope.launch { delay(15_000); synchronized(this@Flights) { retryJob = null; update() } }
    }

    // --- background snapshot --------------------------------------------------------------------------------

    suspend fun pollNow() {
        val req = request("/api/now")?.build() ?: return
        runCatching {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                client.newCall(req).execute().use { r ->
                    when {
                        r.code == 401 -> error("Der Zugangsschlüssel stimmt nicht")
                        r.code == 503 -> null
                        !r.isSuccessful -> error("Der Server antwortet mit ${r.code}")
                        else -> json.parseToJsonElement(r.body.string()).jsonObject
                    }
                }
            }
        }.onSuccess { o -> o?.let { take(it, live = false) } }
            .onFailure { _state.value = _state.value.copy(error = it.message ?: "Fehler") }
    }

    /** One look, for the settings test: number of aircraft or an error. */
    suspend fun test(): String {
        val req = request("/api/config")?.build() ?: error("Adresse und Schlüssel fehlen")
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            client.newCall(req).execute().use { r ->
                when {
                    r.code == 401 -> error("Der Zugangsschlüssel stimmt nicht")
                    !r.isSuccessful -> error("Der Server antwortet mit ${r.code}")
                    else -> {
                        val o = json.parseToJsonElement(r.body.string()).jsonObject
                        val mode = if (o.s("mode") == "always") "holt laufend" else "holt nur bei Bedarf"
                        "Verbunden · Überflug ${o.s("version") ?: ""} · Umkreis ${o.d("radiusKm")?.toInt() ?: "?"} km · $mode"
                    }
                }
            }
        }
    }

    // --- parsing --------------------------------------------------------------------------------------------

    private fun take(snap: JsonObject, live: Boolean) {
        val a = area
        val tgt = snap.o("target")
        if (a != null) {
            // a background snapshot is the house; a late live one may still be the previous place
            if (!live) return
            val tl = tgt.d("lat"); val tn = tgt.d("lon")
            if (tl == null || tn == null || kotlin.math.abs(tl - a.lat) > 0.05 || kotlin.math.abs(tn - a.lon) > 0.05) return
        }
        val at = snap.l("at") ?: System.currentTimeMillis()
        val radius = snap.o("target").d("radiusKm") ?: _state.value.radiusKm
        val planes = snap.a("aircraft")?.mapNotNull { runCatching { plane(it.jsonObject) }.getOrNull() }.orEmpty()
            .filter { Settings.flightPrivate || it.wanted }.sortedBy { it.distKm }
        val old = _state.value.trails
        val trails = planes.associate { p ->
            val prev = old[p.hex].orEmpty()
            val next = if (prev.lastOrNull() == (p.lat to p.lon)) prev else prev + (p.lat to p.lon)
            p.hex to next.takeLast(if (live) 24 else 4)
        }
        val stale = !live && System.currentTimeMillis() - at > 4 * 60_000
        if (stale && viewUsers > 0 && !staleFallback) synchronized(this) { staleFallback = true; update() }
        if (stale && staleFallback) return
        val target = snap.o("target")
        _state.value = FlightState(true, if (stale) emptyList() else planes, at, radius, live, null, trails, target.d("lat") ?: 0.0, target.d("lon") ?: 0.0, _state.value.favorites, _state.value.favTimes, a)
        if (!stale && a == null) note(planes)
    }

    private fun plane(o: JsonObject): Plane? {
        val info = o.o("info")
        val airline = info.o("airline")
        fun place(p: JsonObject?) = p?.let { it.s("iata") ?: it.s("icao") }
        val raw = Plane(
            hex = o.s("hex") ?: return null,
            callsign = o.s("callsign")?.trim(),
            flight = info.s("flight"),
            reg = o.s("reg"),
            type = o.s("type"),
            typeName = info.s("typeName") ?: o.s("desc"),
            lat = o.d("lat") ?: return null,
            lon = o.d("lon") ?: return null,
            altM = o.d("altM"),
            onGround = o.b("onGround") ?: false,
            speedKmh = o.d("speedKmh"),
            track = o.d("track"),
            vrateMs = o.d("vrateMs"),
            squawk = o.s("squawk"),
            category = o.s("category"),
            military = o.b("military") ?: false,
            emergency = o.s("emergency")?.takeIf { it != "none" },
            distKm = o.d("distKm") ?: 0.0,
            bearing = o.d("bearing") ?: 0.0,
            airline = airline.s("short") ?: airline.s("name"),
            airlineIcao = airline.s("icao"),
            airlineLogo = airline.s("logo"),
            airlineColor = airline.s("color")?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { 0xFF000000 or it },
            from = place(info.o("from")),
            to = place(info.o("to")),
            fromName = info.o("from").let { it.s("city") ?: it.s("name") },
            toName = info.o("to").let { it.s("city") ?: it.s("name") },
            fromLat = info.o("from").d("lat"),
            fromLon = info.o("from").d("lon"),
            toLat = info.o("to").d("lat"),
            toLon = info.o("to").d("lon"),
        )
        return checked(raw)
    }

    /**
     * Routes come from a database by callsign; airlines reuse callsigns (Ryanair, easyJet), so it is sometimes
     * another flight's route. Dropped when the aircraft is far off the line between the airports or flies away
     * from the destination.
     */
    internal fun checked(p: Plane): Plane {
        val fl = p.fromLat; val fo = p.fromLon; val tl = p.toLat; val to = p.toLon
        if (fl == null || fo == null || tl == null || to == null || p.onGround) return p
        val total = gcKm(fl, fo, tl, to)
        val dFrom = gcKm(fl, fo, p.lat, p.lon); val dTo = gcKm(p.lat, p.lon, tl, to)
        if (total < 50 || dFrom < 120 || dTo < 120) return p
        val detour = (dFrom + dTo) / total
        val heading = p.track?.let { t ->
            val b = bearing(p.lat, p.lon, tl, to)
            kotlin.math.abs(((t - b + 540) % 360) - 180)
        }
        val wrong = detour > 1.3 || (heading != null && heading > 100 && dTo > 200)
        if (!wrong) return p
        return p.copy(
            from = null, to = null, fromName = null, toName = null, fromLat = null, fromLon = null, toLat = null, toLon = null,
            routeDoubt = "${p.from ?: "?"} → ${p.to ?: "?"}",
        )
    }

    private fun gcKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
        val a = Math.pow(kotlin.math.sin((p2 - p1) / 2), 2.0) + kotlin.math.cos(p1) * kotlin.math.cos(p2) * Math.pow(kotlin.math.sin(Math.toRadians(lon2 - lon1) / 2), 2.0)
        return 2 * 6371.0 * kotlin.math.asin(kotlin.math.sqrt(a.coerceIn(0.0, 1.0)))
    }

    private fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2); val dl = Math.toRadians(lon2 - lon1)
        val y = kotlin.math.sin(dl) * kotlin.math.cos(p2)
        val x = kotlin.math.cos(p1) * kotlin.math.sin(p2) - kotlin.math.sin(p1) * kotlin.math.cos(p2) * kotlin.math.cos(dl)
        return (Math.toDegrees(kotlin.math.atan2(y, x)) + 360) % 360
    }

    // --- notes over running apps ----------------------------------------------------------------------------

    private fun note(planes: List<Plane>) {
        if (!::app.isInitialized || !Settings.overlay) return
        val now = System.currentTimeMillis()
        noted.entries.removeAll { now - it.value > 45 * 60_000 }
        val pick = planes.firstOrNull { p ->
            p.hex !in noted && !p.onGround && (
                (Settings.flightSpecial && p.special != null) ||
                    (Settings.flightOverhead && p.distKm <= 2.5 && (p.altM ?: 99_999.0) < 6_000)
                )
        } ?: return
        noted[pick.hex] = now
        // on the home screen the aircraft is in view anyway; the card is for films and other apps on the TV
        if (ch.rolfwalker.hauszentrale.system.Device.isTv(app) && !ch.rolfwalker.hauszentrale.system.Alerts.launcherVisible && ch.rolfwalker.hauszentrale.system.Device.canDrawOverlays(app)) showCard(pick, false)
    }
}

/** When an aircraft comes closest to the house if it keeps its course and speed: [side] is where it then is, seen from home. */
data class Pass(val plane: Plane, val at: Long, val closestKm: Double, val side: Double)

/** Straight-line forecast on a flat map around the house; null on the ground, slow, turning away or not coming near. */
fun Plane.pass(now: Long, maxKm: Double = 3.0, maxMinutes: Double = 15.0): Pass? {
    if (onGround) return null
    val t = track ?: return null
    val v = speedKmh ?: return null
    if (v < 60) return null
    val b = Math.toRadians(bearing)
    val px = distKm * kotlin.math.sin(b)
    val py = distKm * kotlin.math.cos(b)
    val vx = v / 60.0 * kotlin.math.sin(Math.toRadians(t))
    val vy = v / 60.0 * kotlin.math.cos(Math.toRadians(t))
    val minutes = -(px * vx + py * vy) / (vx * vx + vy * vy)
    if (minutes <= 0.1 || minutes > maxMinutes) return null
    val cx = px + vx * minutes
    val cy = py + vy * minutes
    val closest = kotlin.math.hypot(cx, cy)
    if (closest > maxKm) return null
    return Pass(this, now + (minutes * 60_000).toLong(), closest, (Math.toDegrees(kotlin.math.atan2(cx, cy)) + 360) % 360)
}

/** The next aircraft to pass near the house, soonest first. */
fun FlightState.nextPass(now: Long): Pass? = if (area != null) null else planes.mapNotNull { it.pass(now) }.minByOrNull { it.at }
