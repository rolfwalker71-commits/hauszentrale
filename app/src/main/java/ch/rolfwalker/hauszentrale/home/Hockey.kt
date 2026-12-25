package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Http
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request

data class HTeam(val id: String, val abbr: String, val name: String, val logo: String?, val color: Long?)
data class HSide(val team: HTeam, val score: Int?, val shots: Int?)
data class HEvent(val type: String, val team: String?, val player: String?, val time: String?, val period: String?, val score: String?, val ageSec: Int?)
data class HGame(
    val id: String, val status: String, val home: HSide, val away: HSide, val isHome: Boolean,
    val date: String, val time: String?, val startAt: String?, val arena: String?,
    val period: String?, val periodShort: String?, val clock: String?, val periods: List<Pair<Int, Int>>,
    val decision: String?, val powerplay: String?, val lastEvent: HEvent?,
) {
    val live get() = status == "live" || status == "intermission"
    val finished get() = status == "finished"
    /** Score line from the home side: "3:2", or null before face-off. */
    val score get() = if (home.score != null && away.score != null) "${home.score}:${away.score}" else null
}
data class HRow(val id: String, val date: String, val time: String?, val isHome: Boolean, val opp: HTeam, val score: String?, val result: String?, val status: String)
data class HStanding(val rank: Int, val id: String, val abbr: String, val logo: String?, val gp: Int, val pts: Int, val gd: Int, val fav: Boolean, val breakAfter: Boolean)

/**
 * The favourite hockey team from Rolf's own hockey app (hockeyapp.rolfwalker.ch): the «gameday» widget view model,
 * read with the device cookie of a login with name and PIN, as the hockey app on the phone does. Every 5 minutes, every 30 seconds around a game.
 */
object Hockey {
    data class State(
        val configured: Boolean = false,
        val mode: String? = null,          // next | pregame | live | result
        val team: HTeam? = null,
        val game: HGame? = null,
        val games: List<HRow> = emptyList(),
        val standings: List<HStanding> = emptyList(),
        val rank: Int? = null,
        /** Division the rank belongs to (NHL). */
        val rankIn: String? = null,
        val points: Int? = null,
        val gamesPlayed: Int? = null,
        val form: List<String> = emptyList(),
        /** NHL: what the Swiss players of the team scored in the game. */
        val note: String? = null,
        val error: String? = null,
        val updatedAt: Long = 0,
    ) {
        /** Live or just before face-off: worth showing on the home screen and the screensaver. */
        val hot get() = game != null && (mode == "live" || mode == "pregame" || game.live)
        val opponent get() = game?.let { if (it.isHome) it.away.team else it.home.team }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private lateinit var app: Context
    private var job: Job? = null
    private var users = 0
    private var bgUsers = 0

    fun init(ctx: Context) { app = ctx.applicationContext; _state.value = State(configured = configured()) }

    fun configured() = (ch.rolfwalker.hauszentrale.BuildConfig.DEBUG && ::app.isInitialized && java.io.File(app.getExternalFilesDir(null), "hockeydemo.json").exists()) || Settings.hockeyUrl.startsWith("https://") && Settings.hockeyTeam.isNotBlank() && Secrets.has(Secrets.HOCKEY_DEVICE)

    @Synchronized fun acquireView() { users++; update(); scope.launch { refresh() } }
    @Synchronized fun releaseView() { users = (users - 1).coerceAtLeast(0); update() }
    @Synchronized fun acquire() { bgUsers++; update() }
    @Synchronized fun release() { bgUsers = (bgUsers - 1).coerceAtLeast(0); update() }

    fun restart() {
        HockeyDetail.reset(); HockeyDetail.clear()
        _state.value = State(configured = configured())
        synchronized(this) { job?.cancel(); job = null; update() }
    }

    @Synchronized private fun update() {
        val want = configured() && (users > 0 || bgUsers > 0)
        if (want && job?.isActive != true) job = scope.launch {
            while (isActive) {
                refresh()
                delay(if (_state.value.hot) 30_000 else 300_000)
            }
        }
        if (!want) { job?.cancel(); job = null }
    }

    suspend fun refresh(): String? = withContext(Dispatchers.IO) {
        if (demo()) return@withContext null
        if (!configured()) { _state.value = State(); return@withContext "Nicht eingerichtet" }
        val err = runCatching { load() }.exceptionOrNull()?.let { it.message ?: "Fehler" }
        if (err != null) _state.value = _state.value.copy(configured = true, error = err)
        err
    }

    private fun load() {
        val base = Settings.hockeyUrl.trimEnd('/')
        val url = "$base/api/widget/team/${Settings.hockeyTeam}/gameday".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("v", "2")?.build()
            ?: error("Adresse ungültig")
        val body = Http.client.newCall(authed(Request.Builder().url(url)).build()).execute().use { r ->
            when (r.code) {
                200 -> r.body.string()
                401 -> error("Abgemeldet: in den Einstellungen neu anmelden (PIN geändert oder Gerät entfernt?)")
                404 -> error("Team nicht gefunden")
                429 -> error("Zu viele Anfragen")
                else -> error("Server antwortet ${r.code}")
            }
        }
        val st = parse(body)
        val before = _state.value.game
        _state.value = st
        // events of a running game (and of one that has just ended) for the notifications and the open page
        val g = st.game
        val full = if (g != null && (g.live || (g.finished && before?.id == g.id && before.live))) runCatching { HockeyDetail.game(g.id) }.getOrNull() else null
        if (g != null && full != null) HockeyDetail.running = g.id to full.events
        HockeyDetail.notify(app, st, full?.events)
        if (users > 0) runCatching { HockeyDetail.loadPage(st) }
    }


    /**
     * Debug preview without a login: `hockeydemo.json` in the app folder on the external storage (only reachable by adb)
     * holds a «gameday» answer plus the page data. Nothing is fetched or sent.
     */
    private fun demo(): Boolean {
        if (!ch.rolfwalker.hauszentrale.BuildConfig.DEBUG) return false
        val f = java.io.File(app.getExternalFilesDir(null), "hockeydemo.json")
        if (!f.exists()) return false
        val o = runCatching { json.parseToJsonElement(f.readText()).obj() }.getOrNull() ?: return false
        _state.value = parse(o.o("gameday").toString())
        HockeyDetail.demo(o)
        return true
    }

    private const val COOKIE = "hk_device"

    internal fun authed(b: Request.Builder) = b.header("User-Agent", Http.USER_AGENT)
        .header("Cookie", "$COOKIE=" + (Secrets.get(Secrets.HOCKEY_DEVICE) ?: error("Nicht angemeldet")))

    /**
     * Signs in like the hockey app does: display name plus the shared PIN give a device cookie, which the server
     * lists under Mehr → Geräte. Only the cookie is kept (Keystore), never the PIN. Returns an error text or null.
     */
    suspend fun login(url: String, name: String, pin: String): String? = withContext(Dispatchers.IO) {
        val base = url.trim().trimEnd('/')
        if (!base.startsWith("https://")) return@withContext "Nur https-Adressen"
        runCatching {
            val body = kotlinx.serialization.json.buildJsonObject { put("name", kotlinx.serialization.json.JsonPrimitive(name.trim())); put("pin", kotlinx.serialization.json.JsonPrimitive(pin.trim())) }.toString()
            val req = Request.Builder().url("$base/api/auth/login").header("User-Agent", Http.USER_AGENT)
                .post(okhttp3.RequestBody.create("application/json".toMediaType(), body)).build()
            val token = Http.client.newCall(req).execute().use { r ->
                val text = r.body.string()
                if (!r.isSuccessful) error(runCatching { json.parseToJsonElement(text).obj().s("error") ?: json.parseToJsonElement(text).obj().o("error").s("message") }.getOrNull() ?: "Server antwortet ${r.code}")
                r.headers("Set-Cookie").firstOrNull { it.startsWith("$COOKIE=") }?.substringAfter('=')?.substringBefore(';')?.takeIf { it.isNotBlank() }
                    ?: error("Anmeldung ohne Geräte-Cookie (ist der PIN-Schutz auf dem Server aus?)")
            }
            Settings.hockeyUrl = base
            Secrets.set(Secrets.HOCKEY_DEVICE, token)
            null
        }.getOrElse { it.message ?: "Fehler" }
    }

    fun logout() { Secrets.set(Secrets.HOCKEY_DEVICE, ""); restart() }

    /** All teams of the league, for picking the favourite: id to name. */
    suspend fun teams(): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val body = Http.client.newCall(authed(Request.Builder().url("${Settings.hockeyUrl.trimEnd('/')}/api/teams")).build()).execute().use { r ->
            if (!r.isSuccessful) error(if (r.code == 401) "Nicht angemeldet" else "Server antwortet ${r.code}")
            r.body.string()
        }
        json.parseToJsonElement(body).obj().a("data")?.mapNotNull { e -> e.obj()?.let { o -> (o.s("id") ?: return@mapNotNull null) to (o.s("name") ?: o.s("abbreviation") ?: "?") } }.orEmpty().sortedBy { it.second }
    }

    /** The «gameday» view model as state (also used by the unit test). */
    internal fun parse(body: String): State {
        val o = json.parseToJsonElement(body).obj() ?: error("Unerwartete Antwort")
        val game = o.o("game")?.let(::game)
        return State(
            configured = true,
            mode = o.s("mode"),
            team = o.o("team")?.let(::team),
            game = game,
            games = o.a("games")?.mapNotNull { it.obj()?.let(::row) }.orEmpty(),
            standings = o.a("standings")?.mapNotNull { it.obj()?.let(::standing) }.orEmpty(),
            rank = o.l("rank")?.toInt(),
            points = o.l("points")?.toInt(),
            gamesPlayed = o.l("gamesPlayed")?.toInt(),
            form = o.a("form")?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty(),
            updatedAt = System.currentTimeMillis(),
        )
    }

    private fun team(o: kotlinx.serialization.json.JsonObject) = HTeam(
        o.s("id").orEmpty(), o.s("abbr").orEmpty(), o.s("name").orEmpty(), o.s("logo"),
        o.s("color")?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { 0xFF000000 or it },
    )
    private fun side(o: kotlinx.serialization.json.JsonObject) = HSide(team(o), o.l("score")?.toInt(), o.l("shots")?.toInt())
    private fun game(o: kotlinx.serialization.json.JsonObject): HGame? = HGame(
        o.s("id").orEmpty(), o.s("status") ?: "scheduled", side(o.o("home") ?: return null),
        side(o.o("away") ?: return null), o.b("isHome") ?: true, o.s("date").orEmpty(), o.s("time"), o.s("startAt"), o.s("arena"),
        o.s("period"), o.s("periodShort"), o.s("clock"),
        o.a("periods")?.mapNotNull { p -> p.arr()?.let { a -> ((a.getOrNull(0) as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: 0) to ((a.getOrNull(1) as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: 0) } }.orEmpty(),
        o.s("decision"), o.s("powerplay"),
        o.o("lastEvent")?.let { e -> HEvent(e.s("type").orEmpty(), e.s("team"), e.s("player"), e.s("time"), e.s("period"), e.s("score"), e.l("ageSec")?.toInt()) },
    )
    private fun row(o: kotlinx.serialization.json.JsonObject): HRow? = HRow(
        o.s("id").orEmpty(), o.s("date").orEmpty(), o.s("time"), o.b("isHome") ?: true, o.o("opp")?.let(::team) ?: return null,
        o.s("score"), o.s("result"), o.s("status") ?: "scheduled",
    )
    private fun standing(o: kotlinx.serialization.json.JsonObject) = HStanding(
        o.l("rank")?.toInt() ?: 0, o.s("id").orEmpty(), o.s("abbr").orEmpty(), o.s("logo"),
        o.l("gp")?.toInt() ?: 0, o.l("pts")?.toInt() ?: 0, o.l("gd")?.toInt() ?: 0, o.b("fav") ?: false, o.b("breakAfter") ?: false,
    )
}
