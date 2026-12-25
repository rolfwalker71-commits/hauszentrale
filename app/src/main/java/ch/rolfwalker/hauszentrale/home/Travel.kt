package ch.rolfwalker.hauszentrale.home

import android.content.Context
import android.util.Xml
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Http
import ch.rolfwalker.hauszentrale.system.Alerts
import ch.rolfwalker.hauszentrale.system.Device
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.net.URLEncoder

/** One departure from a station board (transport.opendata.ch). */
data class Departure(
    val at: Long,            // planned, epoch ms
    val delayMin: Int,       // 0 = on time
    val line: String,        // "S2", "IR 26", "Bus 401"
    val category: String,    // S, IR, B, …
    val to: String,
    val platform: String?,
    val cancelled: Boolean,
    val name: String = "",          // journey number
    val operator: String = "",
    val live: Boolean = false,      // real-time data present
    val occupancy: Int? = null,     // 2nd class: 1 low, 2 medium, 3 high
    val stops: List<Stop> = emptyList(),  // from this station to the end
) {
    val real get() = at + delayMin * 60_000L
    val key get() = "$line|$at|$to"
}

/** A stop on a journey: planned times plus the delay known for it. */
data class Stop(val name: String, val arr: Long?, val dep: Long?, val delay: Int?, val platform: String?)

data class Board(val station: String, val departures: List<Departure>, val error: String? = null)

/** A road traffic message (ASTRA via opentransportdata.swiss), German text. */
data class TrafficMsg(val id: String, val type: String, val text: String, val road: String?, val jamKm: Double?, val delayMin: Int?, val closed: Boolean) {
    /** Roadworks and maintenance (also lane closures because of them): not shown in the list, only real closures are. */
    val roadworks: Boolean get() = type.contains("Works", true) || type.contains("Maintenance", true) ||
        Regex("Baustelle|Bauarbeiten|Belagsarbeiten|Unterhaltsarbeiten|Reinigungsarbeiten|Arbeiten", RegexOption.IGNORE_CASE).containsMatchIn(text)
    /** Queue in front of the Gotthard road tunnel. */
    val gotthard get() = text.contains("Gotthard", ignoreCase = true) && (jamKm != null || delayMin != null || type.contains("Abnormal", true))
    val southbound get() = Regex("Basel\\s*(-|->|→|&gt;)+\\s*Chiasso|Richtung (Chiasso|Süden|Airolo)|Nordportal", RegexOption.IGNORE_CASE).containsMatchIn(text)
}

/** A mountain pass from the TCS pass page: 0 open, 1 open with restrictions, 2 closed, -1 unknown. */
data class PassInfo(val key: String, val name: String, val status: Int, val statusText: String, val info: String?)

/** An Alertswiss message (civil protection of the cantons and the federation). */
data class CivilAlert(
    val id: String, val title: String, val text: String, val event: String?, val publisher: String?, val area: String?,
    val severity: String, val allClear: Boolean, val instructions: List<String>, val sent: String?,
)

/** A MeteoSwiss warning for the chosen postcode. */
data class WeatherWarning(val type: Int, val level: Int, val from: Long, val to: Long?, val text: String, val outlook: Boolean) {
    val name get() = WARN_NAMES[type] ?: "Warnung"
    val key get() = "$type:$from"
}

private val WARN_NAMES = mapOf(
    0 to "Wind", 1 to "Gewitter", 2 to "Regen", 3 to "Schnee", 4 to "Glätte", 5 to "Frost", 6 to "Rutschungen",
    7 to "Hitze", 8 to "Lawinen", 9 to "Erdbeben", 10 to "Waldbrand", 11 to "Hochwasser", 12 to "Trockenheit",
)

/** Not weather, so not shown among the MeteoSwiss warnings: avalanches (the SLF bulletin has its own section) and earthquakes. */
private val NOT_WEATHER = setOf(8, 9)

data class TravelState(
    val boards: List<Board> = emptyList(),
    val boardsAt: Long = 0,
    val traffic: List<TrafficMsg> = emptyList(),
    val trafficAt: Long = 0,
    val trafficError: String? = null,
    val trafficConfigured: Boolean = false,
    val warnings: List<WeatherWarning> = emptyList(),
    val warningsAt: Long = 0,
    val warningsError: String? = null,
    val passes: List<PassInfo> = emptyList(),
    val passesAt: Long = 0,
    val passesError: String? = null,
    val civil: List<CivilAlert> = emptyList(),
    val civilAt: Long = 0,
    val civilError: String? = null,
) {
    /** The worst Gotthard queue right now (southbound first). */
    val gotthard: TrafficMsg? get() = traffic.filter { it.gotthard && !it.closed }.sortedWith(compareByDescending<TrafficMsg> { it.southbound }.thenByDescending { it.delayMin ?: 0 }).firstOrNull()
    val closures: List<TrafficMsg> get() = traffic.filter { it.closed }
    val activeWarnings get() = warnings.filter { !it.outlook && it.level >= 2 }
    /**
     * Worth a chip on the start page and a note in the screensaver: level 3 (considerable danger) or higher, in
     * force now or starting within 12 hours. Level 2 (moderate, e.g. gusty wind) stays on the weather and travel pages.
     */
    val relevantWarnings get() = System.currentTimeMillis().let { now ->
        warnings.filter { !it.outlook && it.level >= 3 && it.from < now + 12 * 3_600_000L && (it.to == null || it.to > now) }
    }
    val next: Departure? get() = boards.flatMap { it.departures }.filter { !it.cancelled && it.real > System.currentTimeMillis() + Settings.travelMinutes * 60_000L }.minByOrNull { it.real }
}

/**
 * Out and about: departures, Gotthard and passes, weather warnings. Fetches only while someone looks
 * (home screen, travel screen) or, on the TV, in the background for the notes over films.
 */
object Travel {
    private val _state = MutableStateFlow(TravelState())
    val state: StateFlow<TravelState> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var app: Context
    private var viewUsers = 0
    private var liveUsers = 0
    private var bgUsers = 0
    private var boardJob: Job? = null
    private var bgJob: Job? = null
    private val shownWarnings = mutableSetOf<String>()
    private var gotthardAlerted = false

    fun init(ctx: Context) { app = ctx.applicationContext; _state.value = _state.value.copy(trafficConfigured = trafficKey() != null) }

    private fun tv() = ::app.isInitialized && Device.isTv(app)
    private fun trafficKey() = Secrets.get(Secrets.TRAFFIC_TOKEN)?.takeIf { it.isNotBlank() }

    @Synchronized fun acquireView() { viewUsers++; update() }
    @Synchronized fun releaseView() { viewUsers = (viewUsers - 1).coerceAtLeast(0); update() }
    @Synchronized fun acquireLive() { liveUsers++; update(); scope.launch { refreshBoards(); if (System.currentTimeMillis() - _state.value.passesAt > 30 * 60_000L) refreshPasses() } }
    @Synchronized fun releaseLive() { liveUsers = (liveUsers - 1).coerceAtLeast(0); update() }
    @Synchronized fun acquire() { bgUsers++; update() }
    @Synchronized fun release() { bgUsers = (bgUsers - 1).coerceAtLeast(0); update() }

    /** After settings changed. */
    fun restart() {
        _state.value = _state.value.copy(trafficConfigured = trafficKey() != null)
        synchronized(this) { boardJob?.cancel(); boardJob = null; bgJob?.cancel(); bgJob = null; update() }
    }

    @Synchronized private fun update() {
        val wantBoards = Settings.travelStations.isNotEmpty() && (viewUsers > 0 || liveUsers > 0)
        if (wantBoards && boardJob?.isActive != true) boardJob = scope.launch {
            while (isActive) {
                // the service allows a limited number of calls a day: every 5 minutes on the home screen, every minute on the board
                refreshBoards(); delay(if (liveUsers > 0) 60_000 else 300_000)
            }
        }
        if (!wantBoards) { boardJob?.cancel(); boardJob = null }
        val wantBg = viewUsers > 0 || liveUsers > 0 || (tv() && bgUsers > 0)
        if (wantBg && bgJob?.isActive != true) bgJob = scope.launch {
            var n = 0
            while (isActive) {
                if (n % 3 == 0) refreshWarnings()          // every 15 minutes
                refreshTraffic()                           // every 5 minutes
                if (n % 6 == 0) refreshPasses()            // every 30 minutes
                refreshCivil()                             // every 5 minutes
                n++; delay(300_000)
            }
        }
        if (!wantBg) { bgJob?.cancel(); bgJob = null }
    }

    // --- departures --------------------------------------------------------------------------------------------

    suspend fun refreshBoards() = withContext(Dispatchers.IO) {
        val boards = Settings.travelStations.map { st ->
            runCatching { board(st) }.getOrElse { Board(st, _state.value.boards.firstOrNull { it.station == st }?.departures.orEmpty(), it.message ?: "Fehler") }
        }
        _state.value = _state.value.copy(boards = boards, boardsAt = System.currentTimeMillis())
    }

    private fun board(station: String): Board {
        val url = "https://transport.opendata.ch/v1/stationboard?station=" + URLEncoder.encode(station, "UTF-8") + "&limit=16"
        val o = Http.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) error(if (r.code == 429) "Zu viele Abfragen, später wieder" else "Fahrplan antwortet mit ${r.code}")
            json.parseToJsonElement(r.body.string()).jsonObject
        }
        val name = o.o("station").s("name") ?: station
        val deps = o.a("stationboard").orEmpty().mapNotNull { e ->
            val d = e.obj() ?: return@mapNotNull null
            val stop = d.o("stop")
            val ts = stop.l("departureTimestamp") ?: return@mapNotNull null
            val cat = d.s("category").orEmpty()
            val num = d.s("number").orEmpty()
            val line = when {
                cat == "B" || cat == "BUS" -> "Bus $num".trim()
                num.isBlank() || num.startsWith(cat) -> num.ifBlank { cat }
                cat in setOf("S", "SN") -> "$cat$num"
                else -> "$cat $num"
            }
            Departure(
                at = ts * 1000, delayMin = stop.d("delay")?.toInt() ?: 0, line = line, category = cat,
                to = d.s("to").orEmpty(), platform = stop.o("prognosis").s("platform") ?: stop.s("platform"),
                cancelled = stop.b("cancelled") == true || d.b("cancelled") == true,
                name = d.s("name").orEmpty(), operator = d.s("operator").orEmpty(),
                live = stop.d("delay") != null || stop.o("prognosis").s("departure") != null,
                occupancy = stop.o("prognosis").l("capacity2nd")?.toInt(),
                stops = d.a("passList").orEmpty().mapNotNull { pe ->
                    val p = pe.obj() ?: return@mapNotNull null
                    Stop(
                        p.o("station").s("name") ?: p.o("location").s("name") ?: return@mapNotNull null,
                        p.l("arrivalTimestamp")?.times(1000), p.l("departureTimestamp")?.times(1000),
                        p.d("delay")?.toInt(), p.o("prognosis").s("platform") ?: p.s("platform"),
                    )
                },
            )
        }
        return Board(name, deps)
    }

    // --- MeteoSwiss warnings -----------------------------------------------------------------------------------

    suspend fun refreshWarnings() = withContext(Dispatchers.IO) {
        val plz = Settings.warnPlz.filter { it.isDigit() }.takeIf { it.length == 4 } ?: return@withContext
        runCatching {
            val req = Request.Builder().url("https://app-prod-ws.meteoswiss-app.ch/v1/plzDetail?plz=${plz}00").header("Accept-Language", "de").build()
            val o = Http.client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("MeteoSchweiz antwortet mit ${r.code}")
                json.parseToJsonElement(r.body.string()).jsonObject
            }
            parseWarnings(o)
        }.onSuccess { list ->
            _state.value = _state.value.copy(warnings = list, warningsAt = System.currentTimeMillis(), warningsError = null)
            noteWarnings(list)
        }.onFailure { _state.value = _state.value.copy(warningsError = it.message ?: "Fehler") }
    }

    internal fun parseWarnings(o: JsonObject): List<WeatherWarning> =
        o.a("warnings").orEmpty().mapNotNull { e ->
            val w = e.obj() ?: return@mapNotNull null
            WeatherWarning(
                type = w.d("warnType")?.toInt() ?: return@mapNotNull null, level = w.d("warnLevel")?.toInt() ?: 0,
                from = w.l("validFrom") ?: 0, to = w.l("validTo"), outlook = w.b("outlook") == true,
                text = w.s("htmlText").orEmpty().replace(Regex("<br\\s*/?>"), "\n").replace(Regex("<[^>]+>"), "").replace("&nbsp;", " ").replace("&amp;", "&").trim(),
            )
        }.filter { it.type !in NOT_WEATHER }.sortedByDescending { it.level }

    private fun noteWarnings(list: List<WeatherWarning>) {
        val level = Settings.warnOverlayLevel
        val fresh = list.filter { !it.outlook && it.level >= level && shownWarnings.add(it.key) }
        if (ch.rolfwalker.hauszentrale.system.Device.isTv(app)) list.filter { !it.outlook && it.level >= level && (it.to == null || it.to > System.currentTimeMillis()) }.any { w ->
            val t = spokenTime(w.from)
            Speakers.once(app, Speakers.Kind.WARNING, "w:${w.key}", "Achtung, Unwetterwarnung: ${w.name}, Stufe ${w.level}, " + if (t == null) "gilt ab sofort" else "ab $t")
        }
        if (fresh.isEmpty() || !canNote()) return
        val w = fresh.first()
        WarningOverlay.weather(app, w, Settings.warnPlz)
    }

    private fun spokenTime(ms: Long): String? {
        val t = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
        if (!t.toInstant().isAfter(java.time.Instant.now())) return null
        val day = when (t.toLocalDate()) { java.time.LocalDate.now() -> "heute"; java.time.LocalDate.now().plusDays(1) -> "morgen"; else -> "%02d.%02d.".format(t.dayOfMonth, t.monthValue) }
        return "$day %02d:%02d Uhr".format(t.hour, t.minute)
    }

    // --- Alertswiss -------------------------------------------------------------------------------------------

    private const val CIVIL_URL = "https://www.alert.swiss/content/alertswiss-internet/de/home/_jcr_content/polyalert.alertswiss_alerts.actual.json"
    private val shownCivil = mutableSetOf<String>()

    suspend fun refreshCivil() = withContext(Dispatchers.IO) {
        if (!Settings.civilOn) { _state.value = _state.value.copy(civil = emptyList(), civilAt = 0, civilError = null); return@withContext }
        runCatching {
            val req = Request.Builder().url(CIVIL_URL).header("Accept-Language", "de").build()
            val body = Http.client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("Alertswiss antwortet mit ${r.code}")
                r.body.string()
            }
            parseCivil(body)
        }.onSuccess { list ->
            _state.value = _state.value.copy(civil = list, civilAt = System.currentTimeMillis(), civilError = null)
            val fresh = list.filter { !it.allClear && shownCivil.add(it.id) }
            if (ch.rolfwalker.hauszentrale.system.Device.isTv(app)) list.filter { !it.allClear }.any { Speakers.once(app, Speakers.Kind.WARNING, "a:${it.id}", "Meldung von Alertswiss: " + it.title) }
            if (fresh.isNotEmpty() && Settings.civilCard && canNote()) WarningOverlay.civil(app, fresh.first())
        }.onFailure { _state.value = _state.value.copy(civilError = it.message ?: "Fehler") }
    }

    fun parseCivil(body: String, cantons: Set<String> = Settings.civilCantonSet()): List<CivilAlert> {
        fun clean(t: String?) = t.orEmpty().replace(Regex("<br\\s*/?>"), "\n").replace(Regex("<[^>]+>"), "").replace("&nbsp;", " ").replace("&amp;", "&").trim()
        return json.parseToJsonElement(body).obj().a("alerts").orEmpty().mapNotNull { e ->
            val o = e.obj() ?: return@mapNotNull null
            val id = o.s("identifier") ?: return@mapNotNull null
            // no tests
            if (o.b("testAlert") == true || o.b("technicalTestAlert") == true || id.startsWith("TEST")) return@mapNotNull null
            val areas = o.a("areas").orEmpty().mapNotNull { it.obj() }
            val regions = areas.flatMap { a -> a.a("regions").orEmpty().mapNotNull { it.obj().s("region") } }.toSet()
            if (o.b("nationWide") != true && regions.none { it in cantons }) return@mapNotNull null
            CivilAlert(
                id = id, title = clean(o.o("title").s("title")).ifBlank { o.s("event") ?: "Meldung" },
                text = clean(o.o("description").s("description")), event = o.s("event"), publisher = o.s("publisherName"),
                area = areas.mapNotNull { a -> a.o("description").s("description") }.joinToString(", ").ifBlank { null },
                severity = o.s("severity").orEmpty(), allClear = o.b("allClear") == true,
                instructions = o.a("instructions").orEmpty().mapNotNull { it.obj().s("text")?.let(::clean) }.filter { it.isNotBlank() },
                sent = o.s("sent"),
            )
        }
    }

    // --- passes (TCS) ------------------------------------------------------------------------------------------

    /** The passes on Rolf's routes, in this order (keys as on the TCS page). */
    private val PASS_KEYS = listOf("gotthardpass", "furkapass", "sustenpass", "klausenpass", "oberalppass")
    private const val PASS_URL = "https://www.tcs.ch/de/tools/verkehrsinfo/paesse-in-der-schweiz.php"

    suspend fun refreshPasses() = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(PASS_URL).header("Accept-Language", "de-CH").build()
            Http.client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("TCS antwortet mit ${r.code}")
                parsePasses(r.body.string())
            }
        }.onSuccess { list ->
            _state.value = _state.value.copy(passes = list, passesAt = System.currentTimeMillis(),
                passesError = if (list.isEmpty()) "Pässe: keine Angabe (TCS-Seite hat sich geändert?)" else null)
        }.onFailure { _state.value = _state.value.copy(passesError = it.message ?: "Fehler") }
    }

    /** Reads the pass list of the TCS page (HTML, one `<li class="item" data-search="…">` per pass). */
    fun parsePasses(html: String): List<PassInfo> {
        val items = html.split("<li class=\"item\" data-search=\"").drop(1).associateBy { it.substringBefore('"') }
        fun clean(t: String) = android.text.Html.fromHtml(t, android.text.Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ").trim()
        return PASS_KEYS.mapNotNull { k ->
            val it = items[k] ?: return@mapNotNull null
            val name = Regex("<h2>(.*?)</h2>", RegexOption.DOT_MATCHES_ALL).find(it)?.groupValues?.get(1)?.let(::clean)?.substringBefore(",") ?: return@mapNotNull null
            val st = Regex("title=\"Status\"[^>]*/>\\s*([^<]+?)\\s*</div>").find(it)?.groupValues?.get(1)?.let(::clean).orEmpty()
            val code = when {
                st.startsWith("Geschlossen", true) -> 2
                st.contains("einschränk", true) -> 1
                st.startsWith("Offen", true) -> 0
                else -> -1
            }
            val info = Regex("status-additional-info\">(.*?)(</br>|<br|<span)", RegexOption.DOT_MATCHES_ALL).find(it)?.groupValues?.get(1)?.let(::clean)?.takeIf { t -> t.isNotBlank() }
            PassInfo(k, name, code, st.ifBlank { "unbekannt" }, info)
        }
    }

    // --- road traffic ------------------------------------------------------------------------------------------

    private const val TRAFFIC_URL = "https://api.opentransportdata.swiss/TDP/Soap_Datex2/TrafficSituations/Pull"
    private val PULL_BODY = """<?xml version="1.0" encoding="utf-8"?>
<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"><soap:Body>
<d2LogicalModel xmlns:xsd="http://www.w3.org/2001/XMLSchema" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" modelBaseVersion="2" xmlns="http://datex2.eu/schema/2/2_0">
<exchange><supplierIdentification><country>ch</country><nationalIdentifier>FEDRO</nationalIdentifier></supplierIdentification>
<subscription><operatingMode>operatingMode1</operatingMode><subscriptionStartTime>2025-05-01T08:00:00.00+01:00</subscriptionStartTime>
<subscriptionState>active</subscriptionState><updateMethod>singleElementUpdate</updateMethod><target><address></address><protocol>http</protocol></target></subscription>
</exchange></d2LogicalModel></soap:Body></soap:Envelope>"""

    /** Settings: checks the key once; returns a line for the user. */
    suspend fun testTraffic(): String { val n = fetchTraffic(); return "Verbunden · ${n.first} Meldungen in der Schweiz, ${n.second.size} für dich" }

    suspend fun refreshTraffic() {
        if (trafficKey() == null) { _state.value = _state.value.copy(trafficConfigured = false, traffic = emptyList()); return }
        runCatching { fetchTraffic() }
            .onSuccess { (_, mine) ->
                _state.value = _state.value.copy(traffic = mine, trafficAt = System.currentTimeMillis(), trafficError = null, trafficConfigured = true)
                noteGotthard()
            }
            .onFailure { _state.value = _state.value.copy(trafficError = it.message ?: "Fehler", trafficConfigured = true) }
    }

    /** All current messages of Switzerland, read as a stream (a few MB), kept only when they match [Settings.trafficWatch]. */
    private suspend fun fetchTraffic(): Pair<Int, List<TrafficMsg>> = withContext(Dispatchers.IO) {
        val key = trafficKey() ?: error("Kein Schlüssel eingetragen")
        val req = Request.Builder().url(TRAFFIC_URL)
            .header("Authorization", if (key.startsWith("Bearer ")) key else "Bearer $key")
            .header("SOAPAction", "http://opentransportdata.swiss/TDP/Soap_Datex2/Pull/v1/pullTrafficMessages")
            .post(PULL_BODY.toRequestBody("text/xml; charset=utf-8".toMediaType())).build()
        val client = Http.client.newBuilder().readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build()
        client.newCall(req).execute().use { r ->
            when {
                r.code == 401 || r.code == 403 -> error("Der Schlüssel wird nicht angenommen (${r.code})")
                r.code == 429 -> error("Zu viele Abfragen, später wieder")
                !r.isSuccessful -> error("Verkehrsmeldungen antworten mit ${r.code}")
            }
            val all = parse(r.body.byteStream())
            val watch = Settings.trafficWatch.ifEmpty { Settings.DEFAULT_TRAFFIC_WATCH.split(',') }
            // whole words only: «Uri» must not match «Saint-Maurice», «Susten» not the village in the Valais
            val words = watch.map { it.trim() }.filter { it.isNotEmpty() }.map { Regex("(?<!\\p{L})" + Regex.escape(it) + (if (it.length <= 4) "(?!\\p{L})" else ""), RegexOption.IGNORE_CASE) }
            all.size to all.filter { m -> !m.text.startsWith("Aufgehoben") && !m.text.contains("Ortschaft Susten") && words.any { it.containsMatchIn(m.text) } }.distinctBy { it.text }
        }
    }

    private fun parse(input: java.io.InputStream): List<TrafficMsg> {
        val out = mutableListOf<TrafficMsg>()
        val p = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false); setInput(input, "UTF-8") }
        var id = ""; var type = ""; var text: String? = null; var inRecord = false; var lang: String? = null; var closed = false
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            val local = p.name?.substringAfter(':')
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (local) {
                    "situationRecord" -> {
                        inRecord = true; text = null; closed = false
                        id = p.getAttributeValue(null, "id").orEmpty()
                        type = (p.getAttributeValue(null, "xsi:type") ?: (0 until p.attributeCount).firstOrNull { p.getAttributeName(it).endsWith("type") }?.let { p.getAttributeValue(it) }).orEmpty().substringAfter(':')
                    }
                    "value" -> lang = p.getAttributeValue(null, "lang")
                    "roadOrCarriagewayOrLaneManagementType", "networkManagementType" -> if (inRecord) {
                        val v = runCatching { p.nextText() }.getOrNull().orEmpty()
                        if (v.contains("Closed", true) || v.contains("closure", true)) closed = true
                    }
                }
                XmlPullParser.TEXT -> if (inRecord && lang != null && text == null && lang!!.startsWith("de")) text = p.text?.trim()
                XmlPullParser.END_TAG -> when (local) {
                    "value" -> lang = null
                    "situationRecord" -> {
                        inRecord = false
                        text?.takeIf { it.isNotBlank() }?.let { t -> out += message(id, type, t, closed) }
                    }
                }
            }
        }
        return out
    }

    private fun message(id: String, type: String, t: String, closedTag: Boolean): TrafficMsg {
        @Suppress("NAME_SHADOWING") val t = t.removePrefix("Freigegeben:").trim()
        val road = Regex("\\b(A\\d{1,2}|H\\d{1,2})\\b").find(t)?.value
        val km = Regex("(\\d+(?:[.,]\\d+)?)\\s*km\\s*(?:Stau|stockend|Kolonne)", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)
            ?: Regex("(?:Stau|Kolonne)[^.]{0,40}?(\\d+(?:[.,]\\d+)?)\\s*km", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)
        val delay = Regex("(?:Zeitverlust|Wartezeit|Verlustzeit)[^0-9]{0,20}(?:(\\d+)\\s*(?:Std|Stunde)[^0-9]{0,10})?(?:(\\d+)\\s*Min)?", RegexOption.IGNORE_CASE).find(t)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0; val mi = m.groupValues[2].toIntOrNull() ?: 0
            (h * 60 + mi).takeIf { it > 0 }
        }
        val closed = closedTag || Regex("gesperrt|Sperrung|geschlossen|Wintersperre", RegexOption.IGNORE_CASE).containsMatchIn(t)
        return TrafficMsg(id, type, t, road, km?.replace(',', '.')?.toDoubleOrNull(), delay, closed)
    }

    private fun noteGotthard() {
        val limit = Settings.gotthardAlertMin
        val g = _state.value.gotthard
        val d = g?.delayMin ?: 0
        if (limit <= 0 || d < limit) { if (d < limit / 2) gotthardAlerted = false; return }
        if (gotthardAlerted || !canNote()) return
        gotthardAlerted = true
        WarningOverlay.traffic(app, g!!)
    }

    private fun canNote() = ::app.isInitialized && tv() && Settings.overlay && !Alerts.launcherVisible && Device.canDrawOverlays(app)
}
