package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.BuildConfig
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.Request
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One team in the NHL table; [rank] within its division, [wild] 1 or 2 for a wildcard place. */
data class NhlRow(
    val division: String, val conference: String, val rank: Int, val leagueRank: Int, val team: HTeam,
    val gp: Int, val w: Int, val l: Int, val otl: Int, val pts: Int, val gf: Int, val ga: Int, val l10: String, val streak: String, val wild: Int,
)
data class NhlLeader(val name: String, val team: HTeam, val value: Double)

/**
 * The Nashville Predators and the whole NHL, straight from the league's open web interface (no account, no key).
 * The answers are turned into the same shapes as those of the Swiss hockey app, so cards, page, status bar and Hub
 * draw both alike. Season list every 30 minutes, the running game every 30 seconds.
 */
object Nhl {
    const val TEAM = "NSH"
    private const val BASE = "https://api-web.nhle.com/v1/"
    private const val MIN = 60_000L

    data class League(
        val table: List<NhlRow> = emptyList(), val points: List<NhlLeader> = emptyList(), val goals: List<NhlLeader> = emptyList(),
        val assists: List<NhlLeader> = emptyList(), val wins: List<NhlLeader> = emptyList(), val savePct: List<NhlLeader> = emptyList(),
        val gaa: List<NhlLeader> = emptyList(),
    )

    /** A game of the season list. [type] 1 preparation, 2 regular season, 3 play-offs. */
    internal data class Entry(val g: HSched, val start: Long, val type: Int, val arena: String?)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(Hockey.State())
    val state: StateFlow<Hockey.State> = _state
    private val _detail = MutableStateFlow(HockeyDetail.Detail())
    val detail: StateFlow<HockeyDetail.Detail> = _detail
    private val _league = MutableStateFlow(League())
    val league: StateFlow<League> = _league
    /** Events of the running (or just ended) game: game id to events. */
    @Volatile var running: Pair<String, List<HDEvent>>? = null
    private val notifier = HockeyNotifier("Nashville")

    private lateinit var app: Context
    private var job: Job? = null
    private var users = 0
    private var bgUsers = 0
    private val lock = Mutex()

    private var season: List<Entry> = emptyList(); private var seasonId = ""; private var seasonAt = 0L
    private var tableAt = 0L
    private var swiss: Map<Long, String> = emptyMap(); private var numbers: Map<Long, Int> = emptyMap(); private var rosterAt = 0L
    private var leagueAt = 0L; private var statsAt = 0L
    private var older: List<HSched>? = null
    /** Last finished game in full, so it is fetched only once. */
    private var done: Pair<String, JsonObject>? = null

    fun init(ctx: Context) { app = ctx.applicationContext; _state.value = Hockey.State(configured = configured()) }
    fun configured() = Settings.nhl

    @Synchronized fun acquireView() { users++; update(); scope.launch { refresh() } }
    @Synchronized fun releaseView() { users = (users - 1).coerceAtLeast(0); update() }
    @Synchronized fun acquire() { bgUsers++; update() }
    @Synchronized fun release() { bgUsers = (bgUsers - 1).coerceAtLeast(0); update() }

    /** Switched on or off in the settings. */
    fun restart() {
        notifier.reset(); running = null
        _state.value = Hockey.State(configured = configured())
        synchronized(this) { job?.cancel(); job = null; update() }
    }

    @Synchronized private fun update() {
        val want = configured() && (users > 0 || bgUsers > 0)
        if (want && job?.isActive != true) job = scope.launch {
            while (isActive) { refresh(); delay(if (_state.value.hot) 30_000 else 5 * MIN) }
        }
        if (!want) { job?.cancel(); job = null }
    }

    suspend fun refresh(): String? = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!configured()) { _state.value = Hockey.State(); return@withLock "Ausgeschaltet" }
            val err = runCatching { load() }.exceptionOrNull()?.let { if (it is java.io.IOException) "NHL nicht erreichbar" else it.message ?: "Fehler" }
            if (err != null) _state.value = _state.value.copy(configured = true, error = err)
            err
        }
    }

    private fun get(path: String): JsonObject {
        // debug builds: answers from files put there by adb, to see a running game without one
        if (BuildConfig.DEBUG) {
            val f = java.io.File(app.getExternalFilesDir(null), "nhl/" + path.substringBefore('?').replace('/', '_') + ".json")
            if (f.exists()) return json.parseToJsonElement(f.readText()).obj()!!
        }
        return Http.client.newCall(Request.Builder().url(BASE + path).header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) error("NHL antwortet ${r.code}")
            json.parseToJsonElement(r.body.string()).obj() ?: error("Unerwartete Antwort der NHL")
        }
    }

    private fun load() {
        val now = System.currentTimeMillis()
        if (season.isEmpty() || now - seasonAt > 30 * MIN) {
            val o = get("club-schedule-season/$TEAM/now")
            season = schedule(o); seasonId = o.s("currentSeason").orEmpty(); seasonAt = now
        }
        if (now - rosterAt > 24 * 60 * MIN) runCatching { get("roster/$TEAM/current") }.getOrNull()?.let { r ->
            val all = listOf("forwards", "defensemen", "goalies").flatMap { k -> r.a(k)?.mapNotNull { it.obj() }.orEmpty() }
            swiss = all.filter { it.s("birthCountry") == "CHE" }.mapNotNull { p -> p.l("id")?.let { it to p.t("lastName") } }.toMap()
            numbers = all.mapNotNull { p -> p.l("id")?.let { id -> p.l("sweaterNumber")?.let { id to it.toInt() } } }.toMap()
            rosterAt = now
        }
        if (_league.value.table.isEmpty() || now - tableAt > 30 * MIN) runCatching { table(get("standings/now")) }.getOrNull()?.let { _league.value = _league.value.copy(table = it); tableAt = now }

        val before = _state.value.game
        val e = pick(season, now)
        val near = e != null && e.start - now < 40 * MIN
        val full = if (e == null || !near) null else done?.takeIf { it.first == e.g.id }?.second ?: runCatching { get("gamecenter/${e.g.id}/landing") }.getOrElse { if (before?.live == true) throw it else null }
        val events = full?.let(::events).orEmpty()
        val game = if (e == null) null else if (full != null) game(full, e, events) else plain(e)
        if (e != null && full != null && game?.finished == true && done?.first != e.g.id && full.s("gameState") in setOf("FINAL", "OFF")) {
            done = e.g.id to full
            // result, table and next game change with the end of a game
            seasonAt = 0; tableAt = 0
        }
        val me = _league.value.table.firstOrNull { it.team.id == TEAM }
        val st = Hockey.State(
            configured = true,
            mode = when { game == null -> null; game.live -> "live"; game.finished -> "result"; e!!.start - now < 30 * MIN -> "pregame"; else -> "next" },
            team = me?.team ?: HTeam(TEAM, TEAM, "Nashville Predators", logo(TEAM), null),
            game = game, rank = me?.rank, rankIn = me?.division, points = me?.pts, gamesPlayed = me?.gp,
            form = form(season), note = if (game?.live == true || game?.finished == true) points(full, swiss) else null,
            updatedAt = System.currentTimeMillis(),
        )
        if (game != null && (game.live || game.finished)) running = game.id to events
        _state.value = st
        notifier.notify(app, st, if (full != null) events else null)
        if (users > 0) runCatching { page(st, full, events) }
    }

    /** The game to show: running or about to start, else the result of the last 20 hours, else the next one. */
    internal fun pick(all: List<Entry>, now: Long): Entry? {
        all.firstOrNull { it.g.status != "finished" && now in it.start - 30 * MIN..it.start + 6 * 60 * MIN }?.let { return it }
        all.lastOrNull { it.g.status == "finished" && now - it.start < 20 * 60 * MIN && it.start < now }?.let { return it }
        return all.firstOrNull { it.g.status != "finished" && it.start > now }
    }

    // ---------------------------------------------------------------- everything for the open page

    private fun page(st: Hockey.State, now: JsonObject?, events: List<HDEvent>) {
        val t = System.currentTimeMillis()
        val finished = season.filter { it.g.status == "finished" && it.type > 1 }
        val g = st.game
        val shown = g != null && (g.live || g.finished) && now != null
        val id = if (shown) g!!.id else finished.lastOrNull()?.g?.id
        val full = if (shown) now else id?.let { i -> done?.takeIf { it.first == i }?.second ?: runCatching { get("gamecenter/$i/landing") }.getOrNull()?.also { done = i to it } }
        val sched = if (shown) season.first { it.g.id == id }.g.copy(homeScore = g!!.home.score, awayScore = g.away.score, decision = g.decision, status = g.status) else finished.lastOrNull()?.g
        val cur = _detail.value
        // figures of a finished game stay as they are
        val keep = !(g?.live == true) && cur.game?.id == id && cur.game?.status == sched?.status && cur.stats.isNotEmpty()
        val rail = if (keep || id == null) null else runCatching { get("gamecenter/$id/right-rail") }.getOrNull()
        val box = if (keep || id == null) null else runCatching { get("gamecenter/$id/boxscore") }.getOrNull()
        _detail.value = cur.copy(
            game = sched, events = if (shown) events else full?.let(::events).orEmpty(),
            stats = rail?.let(::stats) ?: cur.stats.takeIf { cur.game?.id == id }.orEmpty(),
            goaliesHome = box?.let { goalies(it, "homeTeam") } ?: cur.goaliesHome.takeIf { cur.game?.id == id }.orEmpty(),
            goaliesAway = box?.let { goalies(it, "awayTeam") } ?: cur.goaliesAway.takeIf { cur.game?.id == id }.orEmpty(),
            last = finished.takeLast(8).reversed().map { it.g },
            next = season.filter { it.g.status != "finished" && it.start > t - 6 * 60 * MIN && it.g.id != id }.take(8).map { it.g },
            loadedAt = t,
        )
        if (t - statsAt > 30 * MIN) runCatching { get("club-stats/$TEAM/now") }.getOrNull()?.let { c ->
            _detail.value = _detail.value.copy(leaders = leaders(c, numbers), season = _league.value.table.firstOrNull { it.team.id == TEAM }?.let { figures(c, get("standings/now")) })
            statsAt = t
        }
        if (t - leagueAt > 30 * MIN) {
            val s = runCatching { get("skater-stats-leaders/current?categories=points,goals,assists&limit=10") }.getOrNull()
            val k = runCatching { get("goalie-stats-leaders/current?categories=wins,savePctg,goalsAgainstAverage&limit=10") }.getOrNull()
            if (s != null && k != null) {
                _league.value = _league.value.copy(points = top(s, "points"), goals = top(s, "goals"), assists = top(s, "assists"), wins = top(k, "wins"), savePct = top(k, "savePctg"), gaa = top(k, "goalsAgainstAverage"))
                leagueAt = t
            }
        }
        // the three seasons before this one, once
        if (older == null) seasonId.take(4).toIntOrNull()?.let { y ->
            val lists = (1..3).map { n -> runCatching { schedule(get("club-schedule-season/$TEAM/${y - n}${y - n + 1}")) }.getOrNull() }
            if (lists.all { it != null }) older = lists.flatMap { it!! }.filter { it.type > 1 && it.g.status == "finished" }.map { it.g }
        }
        val opp = st.opponent?.takeIf { g?.finished != true } ?: _detail.value.next.firstOrNull()?.let { if (it.home.id == TEAM) it.away else it.home }
        _detail.value = _detail.value.copy(h2hOpp = opp, h2h = if (opp == null) emptyList() else (finished.map { it.g } + older.orEmpty()).filter { it.home.id == opp.id || it.away.id == opp.id }.sortedByDescending { it.date })
    }

    // ---------------------------------------------------------------- reading the answers (also used by the unit test)

    /** «{"default": "…"}», the NHL's way of writing every name. */
    private fun JsonObject?.t(key: String): String = o(key).s("default") ?: s(key).orEmpty()

    /** The league only has SVG logos; the same ones as PNG from ESPN. */
    internal fun logo(abbr: String): String? = abbr.takeIf { it.matches(Regex("[A-Z]{3}")) }?.let {
        val n = when (it) { "LAK" -> "la"; "NJD" -> "nj"; "SJS" -> "sj"; "TBL" -> "tb"; "UTA" -> "utah"; else -> it.lowercase() }
        "https://a.espncdn.com/i/teamlogos/nhl/500-dark/$n.png"
    }

    private fun team(o: JsonObject?): HTeam {
        val a = o.s("abbrev").orEmpty()
        return HTeam(a, a, listOf(o.t("placeName"), o.t("commonName")).filter { it.isNotBlank() }.joinToString(" ").ifBlank { a }, logo(a), null)
    }

    private val hm = DateTimeFormatter.ofPattern("HH:mm")
    private fun decision(o: JsonObject): String? = when (o.o("gameOutcome").s("lastPeriodType")) { "OT" -> "overtime"; "SO" -> "shootout"; "REG" -> "regulation"; else -> null }
    private fun status(o: JsonObject) = when (o.s("gameState")) {
        "LIVE", "CRIT" -> if (o.o("clock").b("inIntermission") == true) "intermission" else "live"
        "OVER", "FINAL", "OFF" -> "finished"
        "PRE" -> "pregame"
        else -> "scheduled"
    }

    /** The season list in Swiss time; postponed and cancelled games are left out. */
    internal fun schedule(o: JsonObject, zone: ZoneId = ZoneId.systemDefault()): List<Entry> = o.a("games")?.mapNotNull { it.obj() }.orEmpty().mapNotNull { g ->
        if (g.s("gameScheduleState") in setOf("PPD", "CNCL", "SUSP")) return@mapNotNull null
        val at = runCatching { Instant.parse(g.s("startTimeUTC")) }.getOrNull() ?: return@mapNotNull null
        val z = at.atZone(zone)
        val st = status(g)
        Entry(
            HSched(g.s("id") ?: return@mapNotNull null, z.toLocalDate().toString(), if (g.s("gameScheduleState") == "TBD") null else z.format(hm), st, decision(g),
                team(g.o("homeTeam")), team(g.o("awayTeam")), g.o("homeTeam").l("score")?.toInt(), g.o("awayTeam").l("score")?.toInt()),
            at.toEpochMilli(), g.l("gameType")?.toInt() ?: 2, g.o("venue").s("default"),
        )
    }.sortedBy { it.start }

    private fun plain(e: Entry) = HGame(
        e.g.id, e.g.status, HSide(e.g.home, e.g.homeScore, null), HSide(e.g.away, e.g.awayScore, null), e.g.home.id == TEAM, e.g.date, e.g.time, null, e.arena,
        null, null, null, emptyList(), e.g.decision, null, null,
    )

    /** Period as in the Swiss game: 1 to 3, 4 for any overtime, 5 for the shootout. */
    private fun period(p: JsonObject?): Int? = when (p.s("periodType")) { null -> null; "OT" -> 4; "SO" -> 5; else -> p.l("number")?.toInt() }
    private fun seconds(t: String?): Int? = t?.split(':')?.takeIf { it.size == 2 }?.let { (m, s) -> (m.toIntOrNull() ?: return null) * 60 + (s.toIntOrNull() ?: return null) }
    private fun mmss(s: Int) = "%02d:%02d".format(s / 60, s % 60)
    /** Time since the start of the game, as in the Swiss league: 03:55 in the third period is 43:55. */
    private fun total(p: JsonObject?, t: String?): String? { val n = p.l("number")?.toInt() ?: return t; return mmss((n - 1) * 1200 + (seconds(t) ?: return t)) }

    internal fun game(o: JsonObject, e: Entry, events: List<HDEvent>): HGame {
        val st = status(o); val p = o.o("periodDescriptor"); val n = period(p)
        val h = o.o("homeTeam"); val a = o.o("awayTeam")
        val on = st == "live" || st == "intermission" || st == "finished"
        val len = if (n == 4 && o.l("gameType") != 3L) 300 else 1200
        val left = o.o("clock").l("secondsRemaining")?.toInt()
        // how many periods to list: those begun, an overtime only with its goal
        val begun = if (!on) 0 else if ((n ?: 0) >= 4) 3 else n ?: 0
        val goals = events.filter { it.type == "goal" }
        val per = ((1..begun) + if (goals.any { it.period == 4 }) listOf(4) else emptyList()).map { i -> goals.count { it.period == i && it.teamId == h.s("abbrev") } to goals.count { it.period == i && it.teamId == a.s("abbrev") } }
        val sit = o.o("situation")
        fun pp(t: String) = sit.o(t)?.takeIf { x -> x.a("situationDescriptions")?.any { it.toString().contains("PP") } == true }
        val power = if (st != "live") null else (pp("homeTeam")?.let { h } ?: pp("awayTeam")?.let { a }).s("abbrev")?.let { "Powerplay $it" }
        val last = events.lastOrNull()
        return HGame(
            e.g.id, st, HSide(e.g.home, if (on) h.l("score")?.toInt() ?: 0 else null, h.l("sog")?.toInt()), HSide(e.g.away, if (on) a.l("score")?.toInt() ?: 0 else null, a.l("sog")?.toInt()),
            e.g.home.id == TEAM, e.g.date, e.g.time, null, e.arena,
            HockeyDetail.periodName(n), when (n) { null -> null; 4 -> "OT"; 5 -> "SO"; else -> "$n." },
            if (st == "live" && n != 5 && left != null) mmss((len - left).coerceAtLeast(0)) else null, per,
            if (st == "finished") decision(o) ?: when (n) { 4 -> "overtime"; 5 -> "shootout"; else -> "regulation" } else null, power,
            last?.let { HEvent(it.type, it.teamId, it.player, it.time, null, if (it.home != null) "${it.home}:${it.away}" else null, null) },
        )
    }

    /** Goals and penalties in the order they happened. */
    internal fun events(o: JsonObject): List<HDEvent> {
        val s = o.o("summary")
        val goals = s.a("scoring")?.mapNotNull { it.obj() }.orEmpty().filter { it.o("periodDescriptor").s("periodType") != "SO" }.flatMap { p ->
            val d = p.o("periodDescriptor")
            p.a("goals")?.mapNotNull { it.obj() }.orEmpty().map { g ->
                HDEvent("g" + (g.s("eventId") ?: "${g.l("homeScore")}-${g.l("awayScore")}"), "goal", period(d), total(d, g.s("timeInPeriod")), g.t("teamAbbrev"), g.t("name").ifBlank { g.t("lastName") },
                    g.a("assists")?.mapNotNull { it.obj() }.orEmpty().map { x -> x.t("lastName").ifBlank { x.t("name") } },
                    listOfNotNull(when (g.s("strength")) { "pp" -> "PP"; "sh" -> "SH"; else -> null }, when (g.s("goalModifier")) { "empty-net" -> "EN"; "penalty-shot" -> "PS"; else -> null }),
                    g.l("homeScore")?.toInt(), g.l("awayScore")?.toInt(), null, null)
            }
        }
        val pens = s.a("penalties")?.mapNotNull { it.obj() }.orEmpty().flatMap { p ->
            val d = p.o("periodDescriptor")
            p.a("penalties")?.mapNotNull { it.obj() }.orEmpty().map { x ->
                val who = x.o("committedByPlayer")?.let { c -> listOf(c.t("firstName"), c.t("lastName")).filter { it.isNotBlank() }.joinToString(" ") }?.takeIf { it.isNotBlank() } ?: "Teamstrafe"
                HDEvent("p${d.l("number")}-${x.s("timeInPeriod")}-$who-${x.s("descKey")}", "penalty", period(d), total(d, x.s("timeInPeriod")), x.t("teamAbbrev"), who, emptyList(), emptyList(), null, null, foul(x.s("descKey")), x.l("duration")?.toInt())
            }
        }
        return (goals + pens).sortedWith(compareBy({ it.period ?: 0 }, { seconds(it.time) ?: 0 }))
    }

    private fun foul(k: String?): String? = when (k) {
        null -> null
        "tripping" -> "Beinstellen"; "hooking" -> "Haken"; "holding" -> "Halten"; "holding-the-stick" -> "Stock halten"; "interference" -> "Behinderung"
        "goaltender-interference", "interference-goalkeeper" -> "Behinderung des Goalies"; "slashing" -> "Stockschlag"; "high-sticking", "high-sticking-double-minor" -> "Hoher Stock"
        "cross-checking" -> "Crosscheck"; "roughing" -> "Übertriebene Härte"; "fighting" -> "Faustkampf"; "boarding" -> "Bandencheck"; "charging" -> "Unerlaubter Körperangriff"
        "elbowing" -> "Ellbogencheck"; "kneeing" -> "Kniecheck"; "delaying-game-puck-over-glass", "delaying-game" -> "Spielverzögerung"
        "too-many-men-on-the-ice" -> "Zu viele Spieler auf dem Eis"; "unsportsmanlike-conduct" -> "Unsportliches Verhalten"; "misconduct" -> "Disziplinarstrafe"
        else -> k.replace('-', ' ')
    }

    /** What the Swiss players of the team did: «Josi 1 Tor, 1 Assist»; null if they did not score. */
    internal fun points(o: JsonObject?, swiss: Map<Long, String>): String? {
        val goals = o?.o("summary").a("scoring")?.mapNotNull { it.obj() }.orEmpty().filter { it.o("periodDescriptor").s("periodType") != "SO" }.flatMap { p -> p.a("goals")?.mapNotNull { it.obj() }.orEmpty() }
        return swiss.mapNotNull { (id, name) ->
            val g = goals.count { it.l("playerId") == id }; val a = goals.count { x -> x.a("assists")?.any { it.obj().l("playerId") == id } == true }
            if (g + a == 0) null else name + " " + listOfNotNull(if (g > 0) "$g " + (if (g == 1) "Tor" else "Tore") else null, if (a > 0) "$a " + (if (a == 1) "Assist" else "Assists") else null).joinToString(", ")
        }.joinToString(" · ").takeIf { it.isNotBlank() }
    }

    private fun form(all: List<Entry>) = all.filter { it.g.status == "finished" && it.type > 1 }.takeLast(5).mapNotNull { e ->
        val h = e.g.homeScore ?: return@mapNotNull null; val a = e.g.awayScore ?: return@mapNotNull null
        (if (e.g.decision == "overtime") "OT" else if (e.g.decision == "shootout") "SO" else "") + if ((h > a) == (e.g.home.id == TEAM)) "W" else "L"
    }

    internal fun stats(o: JsonObject): List<HStat> {
        val m = o.a("teamGameStats")?.mapNotNull { it.obj() }.orEmpty().associateBy { it.s("category") }
        fun line(label: String, key: String): HStat? = m[key]?.let { x ->
            val h = x.s("homeValue") ?: return null; val a = x.s("awayValue") ?: return null
            HStat(label, h, a, h.substringBefore('/').toDoubleOrNull(), a.substringBefore('/').toDoubleOrNull())
        }
        fun won(s: HStat) = s.copy(home = s.home.substringBefore('/'), away = s.away.substringBefore('/'))
        return listOfNotNull(line("Schüsse aufs Tor", "sog"), line("Powerplay-Tore", "powerPlay"), line("Bullys gewonnen", "faceoffWins")?.let(::won),
            line("Geblockte Schüsse", "blockedShots"), line("Checks", "hits"), line("Strafminuten", "pim"))
    }

    private fun goalies(o: JsonObject, side: String) = o.o("playerByGameStats").o(side).a("goalies")?.mapNotNull { it.obj() }.orEmpty().mapNotNull { g ->
        val sh = g.l("shotsAgainst")?.toInt() ?: 0; val sv = g.l("saves")?.toInt() ?: 0
        if (sh == 0) null else HGoalie(g.t("name"), sv, sh, sv * 100.0 / sh)
    }

    internal fun table(o: JsonObject): List<NhlRow> = o.a("standings")?.mapNotNull { it.obj() }.orEmpty().map { r ->
        fun i(k: String) = r.l(k)?.toInt() ?: 0
        val a = r.t("teamAbbrev")
        NhlRow(r.s("divisionName").orEmpty(), r.s("conferenceName").orEmpty(), i("divisionSequence"), i("leagueSequence"), HTeam(a, a, r.t("teamName"), logo(a), null),
            i("gamesPlayed"), i("wins"), i("losses"), i("otLosses"), i("points"), i("goalFor"), i("goalAgainst"), "${i("l10Wins")}-${i("l10Losses")}-${i("l10OtLosses")}",
            (when (r.s("streakCode")) { "W" -> "S"; "L" -> "N"; "OT" -> "NnV"; else -> "" }) + (r.l("streakCount") ?: ""), i("wildcardSequence"))
    }.sortedWith(compareBy({ it.division }, { it.rank }))

    private fun leaders(o: JsonObject, numbers: Map<Long, Int>) = o.a("skaters")?.mapNotNull { it.obj() }.orEmpty().map { p ->
        HLeader("${p.t("firstName")} ${p.t("lastName")}", numbers[p.l("playerId")], p.l("gamesPlayed")?.toInt() ?: 0, p.l("goals")?.toInt() ?: 0, p.l("assists")?.toInt() ?: 0, p.l("points")?.toInt() ?: 0)
    }.sortedWith(compareByDescending<HLeader> { it.points }.thenByDescending { it.goals }).take(10)

    /** Season figures; goals per period and power play chances are not available from the league's web interface. */
    internal fun figures(club: JsonObject, standings: JsonObject): HSeason? {
        val r = standings.a("standings")?.mapNotNull { it.obj() }?.firstOrNull { it.t("teamAbbrev") == TEAM } ?: return null
        fun split(p: String): HSplit {
            fun i(k: String) = r.l(p + k)?.toInt() ?: 0
            return HSplit(i("GamesPlayed"), i("Wins"), i("Wins") - i("RegulationWins"), i("OtLosses"), i("Losses") + i("OtLosses"), i("Points"), i("GoalsFor"), i("GoalsAgainst"))
        }
        val sk = club.a("skaters")?.mapNotNull { it.obj() }.orEmpty(); val go = club.a("goalies")?.mapNotNull { it.obj() }.orEmpty()
        fun List<JsonObject>.sum(k: String) = sumOf { it.l(k) ?: 0L }.toDouble()
        val gp = r.d("gamesPlayed")?.takeIf { it > 0 } ?: return null
        val shots = sk.sum("shots"); val against = go.sum("shotsAgainst")
        return HSeason(gp.toInt(), split("home"), split("road"), emptyList(), shots / gp, against / gp, if (shots > 0) sk.sum("goals") * 100 / shots else null,
            if (against > 0) go.sum("saves") * 100 / against else null, sk.sum("powerPlayGoals").toInt(), 0, 0, 0, last10 = split("l10"))
    }

    internal fun top(o: JsonObject, key: String) = o.a(key)?.mapNotNull { it.obj() }.orEmpty().map { p ->
        val a = p.s("teamAbbrev").orEmpty()
        NhlLeader("${p.t("firstName")} ${p.t("lastName")}", HTeam(a, a, p.t("teamName"), logo(a), null), p.d("value") ?: 0.0)
    }
}
