package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Http
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Request

/** One event of a game: goal, penalty, period end and so on (from /api/games/{id}). */
data class HDEvent(
    val id: String, val type: String, val period: Int?, val time: String?, val teamId: String?, val player: String?,
    val assists: List<String>, val tags: List<String>, val home: Int?, val away: Int?, val detail: String?, val pim: Int?,
)
data class HStat(val label: String, val home: String, val away: String, val homeVal: Double?, val awayVal: Double?)
data class HGoalie(val name: String, val saves: Int?, val shots: Int?, val pct: Double?)
data class HLeader(val name: String, val number: Int?, val gp: Int, val goals: Int, val assists: Int, val points: Int)
data class HSched(
    val id: String, val date: String, val time: String?, val status: String, val decision: String?,
    val home: HTeam, val away: HTeam, val homeScore: Int?, val awayScore: Int?,
) {
    val score get() = if (homeScore != null && awayScore != null) "$homeScore:$awayScore" else null
}

/** One line of the full league table. */
data class HTableRow(
    val rank: Int, val team: HTeam, val gp: Int, val pts: Int, val w: Int, val otw: Int, val sow: Int, val otl: Int, val sol: Int, val l: Int,
    val gf: Int, val ga: Int, val streak: List<String>, val breakAfter: Boolean,
)
data class HSplit(val games: Int, val wins: Int, val otWins: Int, val otLosses: Int, val losses: Int, val points: Int, val gf: Int, val ga: Int)
data class HPeriod(val label: String, val gf: Int, val ga: Int)
/** Season figures of the team (regular season). */
data class HSeason(
    val games: Int, val home: HSplit, val away: HSplit, val periods: List<HPeriod>,
    val shotsFor: Double?, val shotsAgainst: Double?, val shootPct: Double?, val savePct: Double?,
    val ppGoals: Int, val ppOpp: Int, val pkSit: Int, val pkGa: Int, val last10: HSplit? = null,
)

/**
 * The extra figures for the hockey page (only while it is open) and the events of a running game (also in the
 * background on the TV, for the notifications): one game in full, last and next games, the team's scorers.
 */
object HockeyDetail {
    data class Detail(
        val game: HSched? = null,
        val events: List<HDEvent> = emptyList(),
        val stats: List<HStat> = emptyList(),
        val goaliesHome: List<HGoalie> = emptyList(),
        val goaliesAway: List<HGoalie> = emptyList(),
        val last: List<HSched> = emptyList(),
        val next: List<HSched> = emptyList(),
        val leaders: List<HLeader> = emptyList(),
        val table: List<HTableRow> = emptyList(),
        val season: HSeason? = null,
        /** Head to head with the next opponent, newest first. */
        val h2hOpp: HTeam? = null,
        val h2h: List<HSched> = emptyList(),
        val loadedAt: Long = 0,
    )

    private val _detail = MutableStateFlow(Detail())
    val detail: StateFlow<Detail> = _detail
    /** Events of the running (or just ended) game, also in the background: game id to events. */
    @Volatile var running: Pair<String, List<HDEvent>>? = null
    private var leadersAt = 0L
    private var leadersTeam = ""
    private var extrasAt = 0L
    private var extrasKey = ""

    fun clear() { _detail.value = Detail(); leadersAt = 0 }

    private fun get(path: String): JsonObject? {
        val url = Settings.hockeyUrl.trimEnd('/') + path
        return Http.client.newCall(Hockey.authed(Request.Builder().url(url)).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            json.parseToJsonElement(r.body.string()).obj()
        }
    }

    /** Full detail of one game: events, statistics, goalies. Null if the server has none. */
    fun game(id: String): Detail? {
        val d = get("/api/games/$id")?.o("data") ?: return null
        return parseGame(d)
    }

    /** Everything for the open page. [live] is the game of the day if it runs or has ended. */
    fun loadPage(st: Hockey.State) {
        val team = Settings.hockeyTeam
        val last = runCatching { get("/api/games/previous?team=$team&limit=5")?.a("data")?.mapNotNull { it.obj()?.let(::sched) } }.getOrNull().orEmpty()
            .sortedByDescending { it.date + (it.time ?: "") }
        val next = runCatching { get("/api/games/next?team=$team&limit=6")?.a("data")?.mapNotNull { it.obj()?.let(::sched) } }.getOrNull().orEmpty()
            .filter { it.status != "finished" }.sortedBy { it.date + (it.time ?: "") }
        val g = st.game
        val focusId = if (g != null && (g.live || g.finished)) g.id else last.firstOrNull()?.id
        val full = focusId?.let { runCatching { game(it) }.getOrNull() }
        if (team != leadersTeam || System.currentTimeMillis() - leadersAt > 30 * 60_000) {
            runCatching { get("/api/leaders?team=$team")?.o("data")?.a("leaders")?.mapNotNull { it.obj()?.let(::leader) } }.getOrNull()?.let { l ->
                _detail.value = _detail.value.copy(leaders = l.take(10)); leadersAt = System.currentTimeMillis(); leadersTeam = team
            }
        }
        // table, season figures and head to head change slowly: every 10 minutes
        val opp = g?.takeIf { !it.finished }?.let { if (it.isHome) it.away.team else it.home.team }
            ?: next.firstOrNull()?.let { if (it.home.id == team) it.away else it.home }
        val key = team + "|" + opp?.id
        if (key != extrasKey || System.currentTimeMillis() - extrasAt > 10 * 60_000) {
            val table = runCatching { get("/api/standings")?.o("data")?.a("rows")?.mapNotNull { it.obj()?.let(::tableRow) } }.getOrNull()
            val season = runCatching { get("/api/season-stats?team=$team")?.o("data")?.let(::season) }.getOrNull()
            val h2h = opp?.let { o ->
                runCatching { get("/api/h2h?a=$team&b=${o.id}&seasons=4")?.o("data")?.a("seasons")?.flatMap { se -> se.obj()?.a("games")?.mapNotNull { it.obj()?.let(::sched) }.orEmpty() } }.getOrNull()
            }
            val c = _detail.value
            _detail.value = c.copy(
                table = table ?: c.table, season = season ?: c.season,
                h2hOpp = opp, h2h = (h2h ?: c.h2h.takeIf { c.h2hOpp?.id == opp?.id }.orEmpty()).filter { it.status == "finished" }.sortedByDescending { it.date },
            )
            if (table != null) { extrasAt = System.currentTimeMillis(); extrasKey = key }
        }
        val cur = _detail.value
        _detail.value = (full ?: Detail()).copy(
            last = last, next = next, leaders = cur.leaders, table = cur.table, season = cur.season, h2hOpp = cur.h2hOpp, h2h = cur.h2h,
            loadedAt = System.currentTimeMillis(),
        )
    }

    /** Debug preview, see Hockey.demo. */
    internal fun demo(o: JsonObject) {
        val g = o.o("game")?.let(::parseGame) ?: Detail()
        Hockey.state.value.game?.let { running = it.id to g.events }
        _detail.value = g.copy(
            last = o.a("last")?.mapNotNull { it.obj()?.let(::sched) }.orEmpty(), next = o.a("next")?.mapNotNull { it.obj()?.let(::sched) }.orEmpty(),
            leaders = o.a("leaders")?.mapNotNull { it.obj()?.let(::leader) }.orEmpty(), table = o.a("table")?.mapNotNull { it.obj()?.let(::tableRow) }.orEmpty(),
            season = o.o("season")?.let(::season), h2hOpp = o.o("h2hOpp")?.let { team(it, null) },
            h2h = o.a("h2h")?.mapNotNull { it.obj()?.let(::sched) }.orEmpty(), loadedAt = System.currentTimeMillis(),
        )
    }

    internal fun parseGame(d: JsonObject): Detail {
        val g = d.o("game")?.let(::sched)
        val events = d.a("events")?.mapNotNull { e -> e.obj()?.let(::event) }.orEmpty()
        val stats = d.o("teamStats")?.a("stats")?.mapNotNull { it.obj() }.orEmpty().associate { (it.s("key") ?: "") to (it.s("home") to it.s("away")) }
        fun goalies(side: String) = d.o("playerStats")?.o(side)?.a("goalies")?.mapNotNull { it.obj() }?.map { o ->
            HGoalie(o.s("name").orEmpty(), o.l("saves")?.toInt(), o.l("shotsAgainst")?.toInt(), o.d("savePct"))
        }?.filter { (it.shots ?: 0) > 0 }.orEmpty()
        return Detail(game = g, events = events, stats = stats(stats), goaliesHome = goalies("home"), goaliesAway = goalies("away"), loadedAt = System.currentTimeMillis())
    }

    /** The figures worth a line, in German, as reported by SIHF (nothing recalculated except PP «Tore/Chancen»). */
    private fun stats(m: Map<String, Pair<String?, String?>>): List<HStat> {
        fun num(v: String?) = v?.trim()?.removeSuffix("%")?.replace(',', '.')?.toDoubleOrNull()
        fun pair(label: String, key: String): HStat? {
            val (h, a) = m[key] ?: return null
            if (h == null && a == null) return null
            return HStat(label, h ?: "–", a ?: "–", num(h), num(a))
        }
        val pp = m["PPG"]?.let { (hg, ag) ->
            val (ho, ao) = m["PP OP"] ?: (null to null)
            if (hg == null && ag == null) null
            else HStat("Powerplay-Tore", listOfNotNull(hg, ho).joinToString("/"), listOfNotNull(ag, ao).joinToString("/"), num(hg), num(ag))
        }
        return listOfNotNull(
            pair("Schüsse aufs Tor", "SOG Total"), pp, pair("Bullys gewonnen", "FOW Total"),
            pair("Geblockte Schüsse", "BkS"), pair("Strafminuten", "PIM Total"),
        )
    }

    private fun team(o: JsonObject?, idFallback: String?) = HTeam(
        o.s("id") ?: idFallback.orEmpty(), o.s("abbreviation") ?: o.s("abbr").orEmpty(), o.s("name").orEmpty(), o.s("logo"),
        o.s("color")?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { 0xFF000000 or it },
    ).let { t -> t.copy(logo = t.logo?.let { if (it.startsWith("/")) Settings.hockeyUrl.trimEnd('/') + it else it }) }

    internal fun sched(o: JsonObject): HSched? = HSched(
        o.s("id") ?: return null, o.s("date").orEmpty(), o.s("time"), o.s("status") ?: "scheduled", o.s("decision"),
        team(o.o("home"), o.s("homeTeamId")), team(o.o("away"), o.s("awayTeamId")), o.l("homeScore")?.toInt(), o.l("awayScore")?.toInt(),
    )

    internal fun tableRow(o: JsonObject): HTableRow? {
        val id = o.s("teamId") ?: return null
        fun i(k: String) = o.l(k)?.toInt() ?: 0
        return HTableRow(
            i("rank"), team(o.o("team"), id), i("gamesPlayed"), i("points"), i("wins"), i("overtimeWins"), i("shootoutWins"),
            i("overtimeLosses"), i("shootoutLosses"), i("losses"), i("goalsFor"), i("goalsAgainst"), strings(o, "streak"), o.b("zoneBreakAfter") ?: false,
        )
    }

    internal fun season(o: JsonObject): HSeason {
        fun split(x: JsonObject?): HSplit {
            fun i(k: String) = x?.l(k)?.toInt() ?: 0
            return HSplit(i("games"), i("wins"), i("otWins"), i("otLosses"), i("losses"), i("points"), i("gf"), i("ga"))
        }
        val sh = o.o("shots"); val st = o.o("specialTeams")
        return HSeason(
            o.l("games")?.toInt() ?: 0, split(o.o("home")), split(o.o("away")),
            o.a("periods")?.mapNotNull { it.obj() }?.map { HPeriod(it.s("label").orEmpty(), it.l("gf")?.toInt() ?: 0, it.l("ga")?.toInt() ?: 0) }.orEmpty(),
            sh?.d("forPerGame"), sh?.d("againstPerGame"), sh?.d("shootingPct"), sh?.d("savePct"),
            st?.l("ppGoals")?.toInt() ?: 0, st?.l("ppOpportunities")?.toInt() ?: 0, st?.l("pkSituations")?.toInt() ?: 0, st?.l("pkGoalsAgainst")?.toInt() ?: 0,
        )
    }

    private fun strings(o: JsonObject, key: String) = o.a(key)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()

    private fun event(o: JsonObject) = HDEvent(
        o.s("id").orEmpty(), o.s("type").orEmpty(), o.l("period")?.toInt(), o.s("time"), o.s("teamId"), o.s("player"),
        strings(o, "assists"), strings(o, "tags"), o.l("homeScore")?.toInt(), o.l("awayScore")?.toInt(), o.s("detail"), o.l("penaltyMinutes")?.toInt(),
    )

    private fun leader(o: JsonObject) = HLeader(
        o.s("name").orEmpty(), o.l("number")?.toInt(), o.l("gp")?.toInt() ?: 0, o.l("goals")?.toInt() ?: 0, o.l("assists")?.toInt() ?: 0, o.l("points")?.toInt() ?: 0,
    )

    fun periodName(p: Int?) = when (p) { null -> null; 4 -> "Verlängerung"; 5 -> "Penaltyschiessen"; else -> "$p. Drittel" }

    private val notifier = HockeyNotifier("Hockey")
    fun reset() = notifier.reset()
    fun notify(app: Context, st: Hockey.State, events: List<HDEvent>?) = notifier.notify(app, st, events)
}

/** Cards over the running film on the TV for one team; [where] is the card on the start page with the details. */
class HockeyNotifier(private val where: String) {
    private var seenGame: String? = null
    private val seenEvents = mutableSetOf<String>()
    private val seenGoals = mutableSetOf<String>()
    private var lastStatus: String? = null
    private var lastScore: Pair<Int?, Int?>? = null

    fun reset() { seenGame = null; seenEvents.clear(); seenGoals.clear(); lastStatus = null; lastScore = null }

    /**
     * Compares the newest state of the game of the day with what was known before and shows what is new: goals,
     * penalties, face-off, intermissions and the final score. The first look at a game only remembers.
     */
    @Synchronized fun notify(app: Context, st: Hockey.State, events: List<HDEvent>?) {
        val g = st.game ?: return
        if (seenGame != g.id) {
            seenGame = g.id; seenEvents.clear(); seenGoals.clear()
            events?.forEach { seenEvents += it.id }
            g.home.score?.let { h -> g.away.score?.let { a -> seenGoals += "$h-$a" } }
            lastStatus = g.status
            lastScore = g.home.score to g.away.score
            return
        }
        val show = ch.rolfwalker.hauszentrale.system.Device.isTv(app) && Settings.overlay
        val ourId = st.team?.id
        fun teamOf(id: String?) = when (id) { g.home.team.id -> g.home.team; g.away.team.id -> g.away.team; else -> null }
        val new = events.orEmpty().filter { it.id !in seenEvents }
        new.forEach { seenEvents += it.id }

        // goals: from the events (scorer, assists), or from the score if the events are not there yet
        new.filter { it.type == "goal" && it.home != null && it.away != null }.forEach { e ->
            val key = "${e.home}-${e.away}"
            if (!seenGoals.add(key)) return@forEach
            val t = teamOf(e.teamId)
            val ours = t != null && t.id == ourId
            if (show && Settings.hockeyGoals) ch.rolfwalker.hauszentrale.system.WarningOverlay.hockey(
                app, if (ours) "TOR!" else if (t != null) "TOR ${t.abbr}" else "TOR", "${g.home.team.abbr} ${e.home} : ${e.away} ${g.away.team.abbr}",
                listOfNotNull(
                    e.player?.let { p -> p + (if (e.assists.isNotEmpty()) " (" + e.assists.joinToString(", ") + ")" else "") },
                    listOfNotNull(HockeyDetail.periodName(e.period), e.time, goalTags(e.tags)).joinToString(" · ").takeIf { it.isNotBlank() },
                ).joinToString("\n"),
                ours, listOfNotNull(t ?: g.home.team, if (t == null) g.away.team else null), 12_000, where,
            )
        }
        val h = g.home.score; val a = g.away.score
        val (ph, pa) = lastScore ?: (h to a)
        lastScore = h to a
        if (h != null && a != null && (h + a) > 0 && seenGoals.add("$h-$a") && g.live) {
            val ours = if (g.isHome) h > (ph ?: 0) else a > (pa ?: 0)
            if (show && Settings.hockeyGoals) ch.rolfwalker.hauszentrale.system.WarningOverlay.hockey(
                app, if (ours) "TOR!" else "GEGENTOR", "${g.home.team.abbr} $h : $a ${g.away.team.abbr}", listOfNotNull(g.period, g.clock).joinToString(" · "),
                ours, listOfNotNull(if (ours) st.team ?: (if (g.isHome) g.home.team else g.away.team) else st.opponent), 12_000, where,
            )
        }

        // penalties
        if (show && Settings.hockeyPenalties) new.filter { it.type == "penalty" }.takeLast(2).forEach { e ->
            val t = teamOf(e.teamId)
            ch.rolfwalker.hauszentrale.system.WarningOverlay.hockey(
                app, "STRAFE" + (t?.let { " ${it.abbr}" } ?: ""),
                listOfNotNull(e.pim?.let { "$it Min" }, e.player).joinToString(" · ").ifBlank { "Strafe" },
                listOfNotNull(e.detail, listOfNotNull(HockeyDetail.periodName(e.period), e.time).joinToString(" · ").takeIf { it.isNotBlank() }).joinToString("\n"),
                false, listOfNotNull(t), 8_000, where,
            )
        }

        // face-off, intermission, final score
        val before = lastStatus
        lastStatus = g.status
        if (before == null || before == g.status || !show || !Settings.hockeyStatus) return
        val title = "${g.home.team.abbr} ${h ?: 0} : ${a ?: 0} ${g.away.team.abbr}"
        val both = listOf(g.home.team, g.away.team)
        when {
            g.status == "live" && (before == "scheduled" || before == "pregame") ->
                ch.rolfwalker.hauszentrale.system.WarningOverlay.hockey(app, "SPIELBEGINN", "${g.home.team.abbr} – ${g.away.team.abbr}",
                    listOfNotNull(g.home.team.name + " gegen " + g.away.team.name, g.arena).joinToString("\n"), true, both, 10_000, where)
            g.status == "intermission" ->
                ch.rolfwalker.hauszentrale.system.WarningOverlay.hockey(app, "PAUSE", title,
                    listOfNotNull(g.period?.let { "nach dem $it" }, g.periods.joinToString("  ") { "${it.first}:${it.second}" }.takeIf { it.isNotBlank() }).joinToString("\n"), false, both, 10_000, where)
            g.finished -> {
                val us = if (g.isHome) h else a; val them = if (g.isHome) a else h
                val label = when { us == null || them == null -> "SCHLUSS"; us > them -> "SIEG"; else -> "NIEDERLAGE" } +
                    when (g.decision) { "overtime" -> " N.V."; "shootout" -> " N.P."; else -> "" }
                ch.rolfwalker.hauszentrale.system.WarningOverlay.hockey(app, label, title,
                    g.periods.joinToString("  ") { "${it.first}:${it.second}" }.ifBlank { "Schlussresultat" }, us != null && them != null && us > them, both, 15_000, where)
            }
        }
    }

    private fun goalTags(tags: List<String>): String? = tags.mapNotNull { t ->
        when {
            t.startsWith("PP") -> "Powerplay"; t.startsWith("SH") -> "Unterzahl"; t == "EN" -> "ins leere Tor"; t == "GWG" -> "Siegtor"; t == "PS" -> "Penalty"; else -> null
        }
    }.distinct().joinToString(", ").takeIf { it.isNotBlank() }
}
