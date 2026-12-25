package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SportsHockey
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.home.HGame
import ch.rolfwalker.hauszentrale.home.HTeam
import ch.rolfwalker.hauszentrale.home.Hockey
import ch.rolfwalker.hauszentrale.home.Nhl
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayName = DateTimeFormatter.ofPattern("EE", Locale.GERMAN)
private val dayDate = DateTimeFormatter.ofPattern("dd.MM.yyyy")

/** "heute", "morgen" or "Sa 20.12.2026". */
internal fun hockeyDay(date: String, short: Boolean = false): String {
    val d = runCatching { LocalDate.parse(date) }.getOrNull() ?: return date
    val today = LocalDate.now()
    return when (d) {
        today -> "heute"
        today.plusDays(1) -> "morgen"
        today.minusDays(1) -> "gestern"
        else -> d.format(dayName).removeSuffix(".") + if (short) "" else " " + d.format(dayDate)
    }
}

/** Short line for the header pill and the screensaver: "HCAP – EVZ 2:1 · 2. Drittel" or "heute 19:45 gegen EVZ". */
internal fun hockeyLine(st: Hockey.State): String? {
    val g = st.game ?: return null
    val opp = st.opponent?.abbr ?: "?"
    val vs = if (g.isHome) "gegen $opp" else "in $opp"
    return when {
        g.live -> "${g.home.team.abbr} ${g.score ?: "0:0"} ${g.away.team.abbr}" + (g.periodShort?.let { (if (it.first().isDigit()) " · $it Drittel" else " · $it") } ?: "")
        g.finished -> "${g.home.team.abbr} ${g.score.orEmpty()} ${g.away.team.abbr}" + decision(g).let { if (it.isBlank()) "" else " $it" }
        else -> listOfNotNull(hockeyDay(g.date, short = true), g.time).joinToString(" ") + " $vs"
    }
}

private fun decision(g: HGame) = when (g.decision) { "overtime" -> "n.V."; "shootout" -> "n.P."; else -> "" }

@Composable
fun TeamLogo(team: HTeam?, size: Dp) {
    val version by ch.rolfwalker.hauszentrale.net.Logos.version.collectAsStateWithLifecycle()
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
    val logo = remember(team?.logo, version, px) { ch.rolfwalker.hauszentrale.net.Logos.sharp(team?.logo, px)?.asImageBitmap() }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (logo != null) Image(logo, team?.name, Modifier.fillMaxSize(), filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
        else Box(Modifier.fillMaxSize().background(team?.color?.let { Color(it) } ?: Color(0x22FFFFFF), CircleShape), contentAlignment = Alignment.Center) {
            Text(team?.abbr.orEmpty(), fontSize = (size.value / 4).sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
        }
    }
}

@Composable
fun HockeyPill(st: Hockey.State) {
    val live = st.game?.live == true
    val c = if (live) Hz.accent else Color(0x30FFFFFF)
    Row(
        Modifier.background(if (live) Hz.accent.copy(alpha = 0.16f) else Color(0x14FFFFFF), RoundedCornerShape(50)).border(1.dp, c, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (live) { Dot(Hz.warn); Spacer(Modifier.width(6.dp)) }
        else { Icon(Icons.Outlined.SportsHockey, null, tint = Hz.blue, modifier = Modifier.size(13.dp)); Spacer(Modifier.width(6.dp)) }
        // only today's game is news on the start page; otherwise just the team
        val text = if (st.hot || st.game?.date == LocalDate.now().toString()) hockeyLine(st) else st.team?.abbr ?: "Hockey"
        Text(text ?: "Hockey", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text, maxLines = 1)
    }
}

private val HOCKEY_PAGES = listOf("Spiel", "Tabelle", "Saison", "Spielplan", "Direktvergleich")
private val NHL_PAGES = listOf("Spiel", "Tabelle", "Statistik", "Saison", "Spielplan", "Direktvergleich")

@Composable
fun HockeyScreen(tv: Boolean, onBack: () -> Unit, nhl: Boolean = false) {
    val pages = if (nhl) NHL_PAGES else HOCKEY_PAGES
    DisposableEffect(nhl) { if (nhl) Nhl.acquireView() else Hockey.acquireView(); onDispose { if (nhl) Nhl.releaseView() else Hockey.releaseView() } }
    val st by (if (nhl) Nhl.state else Hockey.state).collectAsStateWithLifecycle()
    val d by (if (nhl) Nhl.detail else ch.rolfwalker.hauszentrale.home.HockeyDetail.detail).collectAsStateWithLifecycle()
    val league by Nhl.league.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(onBack = onBack)
    val box = Modifier.background(Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(12.dp)
    val pager = androidx.compose.foundation.pager.rememberPagerState { pages.size }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    fun go(i: Int) { if (i in pages.indices) scope.launch { pager.animateScrollToPage(i) } }
    Page(st.team?.name ?: "Hockey", onBack, tv) {
        if (!st.configured) { Text(if (nhl) "Ausgeschaltet: Einstellungen → Hockey." else "Noch nicht eingerichtet: Einstellungen → Hockey.", fontSize = 13.sp, color = Hz.muted); return@Page }
        st.error?.let { Text(it, fontSize = 12.sp, color = Hz.warnText, modifier = Modifier.padding(bottom = 6.dp)) }
        if (st.updatedAt == 0L && st.error == null) { Text("Lade …", fontSize = 13.sp, color = Hz.muted); return@Page }
        LaunchedEffect(Unit) { if (tv) { kotlinx.coroutines.delay(200); runCatching { focus.requestFocus() } } }
        // page chips: where am I, what is left and right
        Row(Modifier.fillMaxWidth().then(if (tv) Modifier else Modifier.horizontalScroll(rememberScrollState())).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            pages.forEachIndexed { i, t ->
                val on = pager.currentPage == i
                Text(
                    t, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) Color.Black else Hz.text.copy(alpha = 0.8f), maxLines = 1,
                    modifier = Modifier.background(if (on) Hz.accent else Color(0x14FFFFFF), RoundedCornerShape(50))
                        .then(if (tv) Modifier else Modifier.clickable { go(i) }).padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
            if (tv) Spacer(Modifier.weight(1f))
            if (tv) Text("◀ ▶ blättern", fontSize = 10.sp, color = Hz.muted)
        }
        Box(Modifier.fillMaxWidth().weight(1f).onPreviewKeyEvent { e ->
                if (!tv || e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    androidx.compose.ui.input.key.Key.DirectionRight -> { go(pager.currentPage + 1); true }
                    androidx.compose.ui.input.key.Key.DirectionLeft -> { go(pager.currentPage - 1); true }
                    else -> false
                }
        }) {
            // the focus sits inside the key handler, so ◀ ▶ reach it
            Box(Modifier.size(1.dp).focusRequester(focus).focusable())
            androidx.compose.foundation.pager.HorizontalPager(
                pager, Modifier.fillMaxSize(), pageSpacing = 16.dp, userScrollEnabled = !tv, verticalAlignment = Alignment.Top,
            ) { page ->
                when (pages[page]) {
                    "Spiel" -> GamePage(st, d, tv, box)
                    "Tabelle" -> if (nhl) NhlTablePage(league, tv, box) else TablePage(st, d, tv, box)
                    "Statistik" -> NhlStatsPage(league, tv, box)
                    "Saison" -> SeasonPage(d, tv, box)
                    "Spielplan" -> SchedulePage(st, d, tv, box)
                    else -> H2hPage(st, d, box)
                }
            }
        }
    }
}

/** Page 1: the game in view, its goals, figures and the team's scorers. */
@Composable
private fun GamePage(st: Hockey.State, d: ch.rolfwalker.hauszentrale.home.HockeyDetail.Detail, tv: Boolean, box: Modifier) {
    if (tv) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1.1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GameCard(st, box, compact = true)
            Schedule(st, d, box.weight(1f))
        }
        Course(d, box.weight(1f).fillMaxHeight())
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GameStats(d, box)
            Scorers(d, box.weight(1f))
        }
    } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GameCard(st, box)
        Course(d, box.fillMaxWidth())
        GameStats(d, box.fillMaxWidth())
        Scorers(d, box.fillMaxWidth())
    }
}

/** Page 2: the whole league table with wins, losses, goals and form. */
@Composable
private fun TablePage(st: Hockey.State, d: ch.rolfwalker.hauszentrale.home.HockeyDetail.Detail, tv: Boolean, box: Modifier) {
    val rows = d.table
    if (rows.isEmpty()) { Standings(st, box.then(Modifier.fillMaxWidth()), compact = tv); return }
    val fav = st.team?.id
    val n = rows.size.coerceAtLeast(1)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // fit all rows on the TV page, never smaller than legible
        val rowH = if (tv) ((maxHeight - 64.dp) / n).coerceIn(18.dp, 30.dp) else 30.dp
        val wide = maxWidth > 560.dp
        Column(box.fillMaxWidth().then(if (tv) Modifier else Modifier.verticalScroll(rememberScrollState())), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            @Composable fun Cell(t: String, w: Dp, bold: Boolean = false, c: Color = Hz.muted, size: Float = 12f) =
                Text(t, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, color = c, modifier = Modifier.width(w), textAlign = TextAlign.End, maxLines = 1)
            Row(Modifier.padding(horizontal = 6.dp)) {
                Text("TABELLE", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp, color = Hz.muted, modifier = Modifier.weight(1f))
                Cell("Sp", 32.dp, size = 10f); if (wide) { Cell("S", 30.dp, size = 10f); Cell("SnV", 36.dp, size = 10f); Cell("NnV", 36.dp, size = 10f); Cell("N", 30.dp, size = 10f) }
                Cell("Tore", 62.dp, size = 10f); Cell("TD", 40.dp, size = 10f); Cell("Pkt", 40.dp, size = 10f)
                if (wide) Text("Form", fontSize = 10.sp, color = Hz.faint, modifier = Modifier.padding(start = 14.dp).width(118.dp))
            }
            rows.forEach { r ->
                val me = r.team.id == fav
                Row(
                    Modifier.fillMaxWidth().height(rowH).background(if (me) Hz.accent.copy(alpha = 0.18f) else Color.Transparent, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${r.rank}", fontSize = 12.sp, color = Hz.muted, modifier = Modifier.width(24.dp))
                    TeamLogo(r.team, (rowH - 4.dp).coerceAtMost(20.dp)); Spacer(Modifier.width(8.dp))
                    Text(if (wide) r.team.name.ifBlank { r.team.abbr } else r.team.abbr, fontSize = 12.5.sp, fontWeight = if (me) FontWeight.Bold else FontWeight.Normal, color = Hz.text,
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Cell("${r.gp}", 32.dp)
                    if (wide) { Cell("${r.w}", 30.dp); Cell("${r.otw + r.sow}", 36.dp); Cell("${r.otl + r.sol}", 36.dp); Cell("${r.l}", 30.dp) }
                    Cell("${r.gf}:${r.ga}", 62.dp)
                    val gd = r.gf - r.ga
                    Cell((if (gd > 0) "+" else "") + gd, 40.dp, c = if (gd > 0) Hz.okText else if (gd < 0) Hz.warnText else Hz.muted)
                    Cell("${r.pts}", 40.dp, bold = true, c = Hz.text, size = 13f)
                    if (wide) Row(Modifier.padding(start = 14.dp).width(118.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        r.streak.takeLast(5).forEach { f -> FormChip(f) }
                    }
                }
                if (r.breakAfter) Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x40FFFFFF)))
            }
            if (wide) Text("S Sieg · SnV Sieg nach Verlängerung oder Penaltyschiessen · NnV Niederlage danach · N Niederlage · TD Tordifferenz",
                fontSize = 9.5.sp, color = Hz.faint, modifier = Modifier.padding(top = 4.dp, start = 6.dp))
        }
    }
}

@Composable
private fun FormChip(f: String) {
    val win = f.endsWith("W") && !f.endsWith("L")
    val label = when (f) { "W" -> "S"; "L" -> "N"; "OTW", "SOW" -> "S*"; else -> "N*" }
    Text(label, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.Black, textAlign = TextAlign.Center,
        modifier = Modifier.width(21.dp).background(if (win) Hz.ok else Color(0xFFB0B8C4), RoundedCornerShape(4.dp)).padding(vertical = 1.dp))
}

/** The whole NHL: Western Conference on the left, Eastern on the right, each with its two divisions. */
@Composable
private fun NhlTablePage(l: Nhl.League, tv: Boolean, box: Modifier) {
    if (l.table.isEmpty()) { Text("Lade …", fontSize = 13.sp, color = Hz.muted); return }
    val sides = listOf("Western" to listOf("Central", "Pacific"), "Eastern" to listOf("Atlantic", "Metropolitan"))
    @Composable fun Side(conf: String, divs: List<String>, m: Modifier, rowH: Dp) = Column(m) {
        divs.forEachIndexed { i, div ->
            @Composable fun Cell(t: String, w: Dp, bold: Boolean = false, c: Color = Hz.muted, size: Float = 11.5f) =
                Text(t, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, color = c, modifier = Modifier.width(w), textAlign = TextAlign.End, maxLines = 1)
            Row(Modifier.padding(start = 5.dp, end = 5.dp, top = if (i == 0) 0.dp else 8.dp, bottom = 2.dp)) {
                Text("${div.uppercase()} · $conf", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = Hz.muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                listOf("Sp" to 24, "S" to 22, "N" to 22, "NnV" to 28, "TD" to 32, "Pkt" to 28, "Liga" to 30).forEach { (t, w) -> Cell(t, w.dp, size = 9.5f) }
            }
            l.table.filter { it.division == div }.forEach { r ->
                val me = r.team.id == Nhl.TEAM
                Row(Modifier.fillMaxWidth().height(rowH).background(if (me) Hz.accent.copy(alpha = 0.22f) else Color.Transparent, RoundedCornerShape(5.dp)).padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${r.rank}", fontSize = 11.sp, color = Hz.muted, modifier = Modifier.width(16.dp))
                    TeamLogo(r.team, 18.dp); Spacer(Modifier.width(6.dp))
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (tv) r.team.name else r.team.abbr, fontSize = 11.5.sp, fontWeight = if (me) FontWeight.Bold else FontWeight.Normal, color = Hz.text, modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (r.wild in 1..2) Text(" WC", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Hz.okText, maxLines = 1)
                    }
                    val gd = r.gf - r.ga
                    Cell("${r.gp}", 24.dp); Cell("${r.w}", 22.dp); Cell("${r.l}", 22.dp); Cell("${r.otl}", 28.dp)
                    Cell((if (gd > 0) "+" else "") + gd, 32.dp, c = if (gd > 0) Hz.okText else if (gd < 0) Hz.warnText else Hz.muted)
                    Cell("${r.pts}", 28.dp, bold = true, c = Hz.text, size = 12.5f); Cell("${r.leagueRank}.", 30.dp, c = Hz.faint)
                }
                // the first three of a division are in the play-offs
                if (r.rank == 3) Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x40FFFFFF)))
            }
        }
    }
    val legend = "NnV Niederlage nach Verlängerung oder Penaltyschiessen · TD Tordifferenz · Liga: Rang in der ganzen NHL · Über dem Strich und WC (Wildcard): Playoff-Platz"
    if (tv) BoxWithConstraints(Modifier.fillMaxSize()) {
        val rowH = ((maxHeight - 90.dp) / 16).coerceIn(17.dp, 24.dp)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { sides.forEach { (c, d) -> Side(c, d, box.weight(1f), rowH) } }
            Text(legend, fontSize = 9.5.sp, color = Hz.faint)
        }
    } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 2.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        sides.forEach { (c, d) -> Side(c, d, box.fillMaxWidth(), 27.dp) }
        Text(legend, fontSize = 9.5.sp, color = Hz.faint)
    }
}

/** The best of the whole league: points, goals, assists and the goalies. */
@Composable
private fun NhlStatsPage(l: Nhl.League, tv: Boolean, box: Modifier) {
    if (l.points.isEmpty()) { Text("Lade …", fontSize = 13.sp, color = Hz.muted); return }
    val de = Locale("de", "CH")
    val n = if (tv) 7 else 10
    @Composable fun Best(title: String, list: List<ch.rolfwalker.hauszentrale.home.NhlLeader>, m: Modifier, f: (Double) -> String) = Column(m, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        TileTitle(title)
        list.take(n).forEachIndexed { i, p ->
            val me = p.team.id == Nhl.TEAM
            Row(Modifier.fillMaxWidth().background(if (me) Hz.accent.copy(alpha = 0.22f) else Color.Transparent, RoundedCornerShape(4.dp)), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", fontSize = 10.sp, color = Hz.faint, modifier = Modifier.width(18.dp))
                TeamLogo(p.team, 17.dp); Spacer(Modifier.width(6.dp))
                Text(p.name, fontSize = 11.5.sp, fontWeight = if (me) FontWeight.Bold else FontWeight.Normal, color = Hz.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(f(p.value), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Hz.text, maxLines = 1)
            }
        }
    }
    val whole = { v: Double -> "${v.toInt()}" }
    val all: List<@Composable (Modifier) -> Unit> = listOf(
        { m -> Best("PUNKTE", l.points, m, whole) }, { m -> Best("TORE", l.goals, m, whole) }, { m -> Best("ASSISTS", l.assists, m, whole) },
        { m -> Best("GOALIES: SIEGE", l.wins, m, whole) }, { m -> Best("GOALIES: FANGQUOTE", l.savePct, m) { "%.1f %%".format(de, it * 100) } }, { m -> Best("GOALIES: GEGENTORE PRO SPIEL", l.gaa, m) { "%.2f".format(de, it) } },
    )
    if (tv) Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        all.chunked(3).forEach { r -> Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) { r.forEach { it(box.weight(1f).fillMaxHeight()) } } }
    } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { all.forEach { it(box.fillMaxWidth()) } }
}

/** Page 3: home and away record, goals per period, shots, special teams and the scorers. */
@Composable
private fun SeasonPage(d: ch.rolfwalker.hauszentrale.home.HockeyDetail.Detail, tv: Boolean, box: Modifier) {
    val s = d.season
    val de = Locale("de", "CH")
    @Composable fun Figures(m: Modifier) = Column(m, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TileTitle("SAISON", s?.let { "${it.games} Spiele, Qualifikation" })
        if (s == null) { Text(if (d.loadedAt == 0L) "Lade …" else "Keine Saisonzahlen", fontSize = 11.sp, color = Hz.muted); return@Column }
        (listOf("Heim" to s.home, "Auswärts" to s.away) + listOfNotNull(s.last10?.let { "Letzte 10" to it })).forEach { (n, r) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(n, fontSize = 12.sp, color = Hz.muted, modifier = Modifier.width(70.dp))
                Text("${r.wins} Siege · ${r.losses} Niederlagen" + (if (r.otWins + r.otLosses > 0) " (${r.otWins + r.otLosses} nach Verl.)" else ""),
                    fontSize = 12.5.sp, color = Hz.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${r.gf}:${r.ga}", fontSize = 12.sp, color = Hz.muted, modifier = Modifier.width(54.dp), textAlign = TextAlign.End)
                Text("${r.points} P", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Hz.text, modifier = Modifier.width(48.dp), textAlign = TextAlign.End)
            }
        }
        if (s.periods.isNotEmpty()) Text("TORE PRO DRITTEL", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp, color = Hz.muted, modifier = Modifier.padding(top = 4.dp))
        val max = s.periods.maxOfOrNull { maxOf(it.gf, it.ga) }?.coerceAtLeast(1) ?: 1
        s.periods.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (p.label == "OT") "Verl." else "${p.label}. Dr.", fontSize = 11.5.sp, color = Hz.muted, modifier = Modifier.width(52.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Box(Modifier.fillMaxWidth(p.gf.toFloat() / max).height(6.dp).background(Hz.accent, RoundedCornerShape(3.dp)))
                    Box(Modifier.fillMaxWidth(p.ga.toFloat() / max).height(6.dp).background(Hz.blue, RoundedCornerShape(3.dp)))
                }
                Text("${p.gf}:${p.ga}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.width(56.dp), textAlign = TextAlign.End)
            }
        }
        if (s.periods.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(8.dp).background(Hz.accent, RoundedCornerShape(2.dp)).align(Alignment.CenterVertically)); Text("geschossen", fontSize = 10.sp, color = Hz.faint)
            Box(Modifier.size(8.dp).background(Hz.blue, RoundedCornerShape(2.dp)).align(Alignment.CenterVertically)); Text("erhalten", fontSize = 10.sp, color = Hz.faint)
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fun pct(v: Double?) = v?.let { "%.1f %%".format(de, it) } ?: "–"
            fun per(v: Double?) = v?.let { "%.1f".format(de, it) } ?: "–"
            Figure("Schüsse/Spiel", per(s.shotsFor), "erhalten ${per(s.shotsAgainst)}", Modifier.weight(1f))
            Figure("Schussquote", pct(s.shootPct), "Fangquote ${pct(s.savePct)}", Modifier.weight(1f))
            if (s.ppOpp == 0 && s.pkSit == 0) Figure("Powerplay-Tore", "${s.ppGoals}", "in ${s.games} Spielen", Modifier.weight(1f))
            else Figure("Powerplay", if (s.ppOpp > 0) "%.1f %%".format(de, s.ppGoals * 100.0 / s.ppOpp) else "–", "${s.ppGoals} Tore aus ${s.ppOpp}", Modifier.weight(1f))
            if (s.pkSit > 0) Figure("Unterzahl", if (s.pkSit > 0) "%.1f %%".format(de, 100 - s.pkGa * 100.0 / s.pkSit) else "–", "${s.pkGa} Gegentore aus ${s.pkSit}", Modifier.weight(1f))
        }
    }
    if (tv) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Figures(box.weight(1.4f).fillMaxHeight())
        Scorers(d, box.weight(1f).fillMaxHeight(), wide = true)
    } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Figures(box.fillMaxWidth())
        Scorers(d, box.fillMaxWidth(), wide = true)
    }
}

@Composable
private fun Figure(title: String, value: String, sub: String, modifier: Modifier) {
    Column(modifier.background(Color(0x0FFFFFFF), RoundedCornerShape(8.dp)).padding(8.dp)) {
        Text(title, fontSize = 10.sp, color = Hz.muted, maxLines = 1)
        Text(value, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Hz.text, maxLines = 1)
        Text(sub, fontSize = 9.5.sp, color = Hz.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Page 4: the last results and the coming games, side by side on the TV. */
@Composable
private fun SchedulePage(st: Hockey.State, d: ch.rolfwalker.hauszentrale.home.HockeyDetail.Detail, tv: Boolean, box: Modifier) {
    val teamId = st.team?.id
    @Composable fun Results(m: Modifier) = Column(m, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TileTitle("RESULTATE")
        if (d.last.isEmpty()) Text(if (d.loadedAt == 0L) "Lade …" else "Noch keine", fontSize = 11.sp, color = Hz.muted)
        d.last.forEach { g -> SchedRow(g, teamId, true, big = true) }
    }
    @Composable fun Coming(m: Modifier) = Column(m, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TileTitle("NÄCHSTE SPIELE")
        if (d.next.isEmpty()) Text(if (d.loadedAt == 0L) "Lade …" else "Keine angesetzt", fontSize = 11.sp, color = Hz.muted)
        d.next.forEach { g -> SchedRow(g, teamId, false, big = true) }
    }
    if (tv) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Results(box.weight(1f).fillMaxHeight()); Coming(box.weight(1f).fillMaxHeight())
    } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Results(box.fillMaxWidth()); Coming(box.fillMaxWidth())
    }
}

/** Page 5: all games against the next opponent in the last seasons. */
@Composable
private fun H2hPage(st: Hockey.State, d: ch.rolfwalker.hauszentrale.home.HockeyDetail.Detail, box: Modifier) {
    val teamId = st.team?.id
    val opp = d.h2hOpp
    Column(box.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TileTitle("DIREKTVERGLEICH", opp?.let { "gegen ${it.name.ifBlank { it.abbr }}, letzte 4 Saisons" })
        if (opp == null) { Text("Kein nächster Gegner bekannt", fontSize = 11.sp, color = Hz.muted); return@Column }
        if (d.h2h.isEmpty()) { Text(if (d.loadedAt == 0L) "Lade …" else "Keine Spiele gegeneinander", fontSize = 11.sp, color = Hz.muted); return@Column }
        var w = 0; var l = 0; var gf = 0; var ga = 0
        d.h2h.forEach { g ->
            val home = g.home.id == teamId
            val us = (if (home) g.homeScore else g.awayScore) ?: return@forEach; val them = (if (home) g.awayScore else g.homeScore) ?: return@forEach
            if (us > them) w++ else l++; gf += us; ga += them
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
            TeamLogo(st.team, 44.dp)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("$w : $l", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 34.sp, color = Hz.text)
                Text("Siege · Tore $gf:$ga in ${d.h2h.size} Spielen", fontSize = 11.sp, color = Hz.muted)
            }
            TeamLogo(opp, 44.dp)
        }
        d.h2h.forEach { g -> SchedRow(g, teamId, true, big = true, withYear = true) }
    }
}

@Composable
private fun TileTitle(text: String, right: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp, color = Hz.muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        right?.let { Text(it, fontSize = 10.sp, color = Hz.faint, maxLines = 1) }
    }
}

private fun gameTitle(g: ch.rolfwalker.hauszentrale.home.HSched?) = g?.let { "${it.home.abbr} ${it.score ?: "–"} ${it.away.abbr}" }

/** Goals and penalties of the game in view (the running one, else the last one), newest at the bottom. */
@Composable
private fun Course(d: ch.rolfwalker.hauszentrale.home.HockeyDetail.Detail, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        val g = d.game
        TileTitle("VERLAUF", gameTitle(g))
        // goals only: with the penalties the list grew too long for the page
        val evs = d.events.filter { it.type == "goal" }
        if (g == null || evs.isEmpty()) { Text(if (d.loadedAt == 0L) "Lade …" else "Noch keine Tore", fontSize = 11.sp, color = Hz.muted); return@Column }
        var period: Int? = null
        evs.takeLast(16).forEach { e ->
            if (e.period != period) {
                period = e.period
                Text(ch.rolfwalker.hauszentrale.home.HockeyDetail.periodName(e.period).orEmpty(), fontSize = 9.5.sp, color = Hz.faint, modifier = Modifier.padding(top = 2.dp))
            }
            val t = when (e.teamId) { g.home.id -> g.home; g.away.id -> g.away; else -> null }
            val goal = e.type == "goal"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(e.time ?: "", fontSize = 10.sp, color = Hz.faint, modifier = Modifier.width(36.dp))
                TeamLogo(t, 16.dp); Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (goal) e.player ?: "Tor" else listOfNotNull(e.pim?.let { "$it'" }, e.player).joinToString(" ").ifBlank { "Strafe" },
                        fontSize = 11.5.sp, fontWeight = if (goal) FontWeight.SemiBold else FontWeight.Normal, color = if (goal) Hz.text else Hz.muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    val sub = if (goal) e.assists.joinToString(", ") else e.detail.orEmpty()
                    if (sub.isNotBlank()) Text(sub, fontSize = 9.5.sp, color = Hz.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (goal && e.home != null && e.away != null) Text("${e.home}:${e.away}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Hz.accent)
            }
        }
    }
}

/** Shots, power play, face-offs, blocks, penalty minutes and the goalies, side by side. */
@Composable
private fun GameStats(d: ch.rolfwalker.hauszentrale.home.HockeyDetail.Detail, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        val g = d.game
        Row(verticalAlignment = Alignment.CenterVertically) {
            TeamLogo(g?.home, 18.dp)
            Text("STATISTIK", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp, color = Hz.muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            TeamLogo(g?.away, 18.dp)
        }
        if (d.stats.isEmpty()) { Text(if (d.loadedAt == 0L) "Lade …" else "Noch keine Zahlen", fontSize = 11.sp, color = Hz.muted); return@Column }
        d.stats.forEach { s ->
            Column {
                Row {
                    Text(s.home, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.width(44.dp))
                    Text(s.label, fontSize = 9.5.sp, color = Hz.muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f), maxLines = 1)
                    Text(s.away, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, textAlign = TextAlign.End, modifier = Modifier.width(44.dp))
                }
                val h = s.homeVal ?: 0.0; val a = s.awayVal ?: 0.0
                if (h + a > 0) Row(Modifier.fillMaxWidth().height(3.dp)) {
                    Box(Modifier.weight((h / (h + a)).toFloat().coerceAtLeast(0.01f)).fillMaxHeight().background(Hz.accent, RoundedCornerShape(2.dp)))
                    Spacer(Modifier.width(2.dp))
                    Box(Modifier.weight((a / (h + a)).toFloat().coerceAtLeast(0.01f)).fillMaxHeight().background(Hz.blue, RoundedCornerShape(2.dp)))
                }
            }
        }
        val goalie = { list: List<ch.rolfwalker.hauszentrale.home.HGoalie> -> list.joinToString(", ") { k -> k.name.substringAfterLast(' ') + (k.pct?.let { " " + "%.1f".format(java.util.Locale("de", "CH"), it) + " %" } ?: "") } }
        if (d.goaliesHome.isNotEmpty() || d.goaliesAway.isNotEmpty()) Row {
            Text(goalie(d.goaliesHome), fontSize = 9.5.sp, color = Hz.muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Goalies", fontSize = 9.sp, color = Hz.faint, modifier = Modifier.padding(horizontal = 4.dp))
            Text(goalie(d.goaliesAway), fontSize = 9.5.sp, color = Hz.muted, modifier = Modifier.weight(1f), textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The team's best scorers of the regular season. */
@Composable
private fun Scorers(d: ch.rolfwalker.hauszentrale.home.HockeyDetail.Detail, modifier: Modifier, wide: Boolean = false) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row {
            Text("TOPSKORER", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp, color = Hz.muted, modifier = Modifier.weight(1f))
            (if (wide) listOf("Sp", "T", "A", "P") else listOf("T", "A", "P")).forEach { Text(it, fontSize = 10.sp, color = Hz.faint, modifier = Modifier.width(if (wide) 30.dp else 24.dp), textAlign = TextAlign.End) }
        }
        if (d.leaders.isEmpty()) { Text(if (d.loadedAt == 0L) "Lade …" else "Noch keine Skorer", fontSize = 11.sp, color = Hz.muted); return@Column }
        val cw = if (wide) 30.dp else 24.dp; val fs = if (wide) 12.5f else 11f
        d.leaders.take(if (wide) 10 else 8).forEach { l ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = if (wide) Modifier.padding(vertical = 2.dp) else Modifier) {
                Text(l.number?.toString() ?: "", fontSize = 10.sp, color = Hz.faint, modifier = Modifier.width(22.dp))
                Text(l.name, fontSize = fs.sp, color = Hz.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (wide) Text("${l.gp}", fontSize = fs.sp, color = Hz.faint, modifier = Modifier.width(cw), textAlign = TextAlign.End)
                Text("${l.goals}", fontSize = fs.sp, color = Hz.muted, modifier = Modifier.width(cw), textAlign = TextAlign.End)
                Text("${l.assists}", fontSize = fs.sp, color = Hz.muted, modifier = Modifier.width(cw), textAlign = TextAlign.End)
                Text("${l.points}", fontSize = (fs + 0.5f).sp, fontWeight = FontWeight.Bold, color = Hz.text, modifier = Modifier.width(cw), textAlign = TextAlign.End)
            }
        }
    }
}

/** Last results and the next games. */
@Composable
private fun Schedule(st: Hockey.State, d: ch.rolfwalker.hauszentrale.home.HockeyDetail.Detail, modifier: Modifier) {
    val teamId = st.team?.id
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TileTitle("RESULTATE")
        d.last.take(3).reversed().forEach { g -> SchedRow(g, teamId, true) }
        TileTitle("NÄCHSTE SPIELE")
        if (d.next.isEmpty()) Text(if (d.loadedAt == 0L) "Lade …" else "Keine angesetzt", fontSize = 11.sp, color = Hz.muted)
        d.next.take(4).forEach { g -> SchedRow(g, teamId, false) }
    }
}

@Composable
private fun SchedRow(g: ch.rolfwalker.hauszentrale.home.HSched, teamId: String?, result: Boolean, big: Boolean = false, withYear: Boolean = false) {
    val home = g.home.id == teamId
    val opp = if (home) g.away else g.home
    Row(verticalAlignment = Alignment.CenterVertically) {
        val day = if (withYear) runCatching { LocalDate.parse(g.date).format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) }.getOrDefault(g.date) else hockeyDay(g.date, short = !big)
        Text(day, fontSize = if (big) 12.sp else 10.5.sp, color = Hz.muted, modifier = Modifier.width(if (big) 130.dp else 78.dp), maxLines = 1)
        TeamLogo(opp, if (big) 22.dp else 16.dp); Spacer(Modifier.width(if (big) 8.dp else 5.dp))
        Text((if (home) if (big) "Heim gegen " else "" else "@ ") + (if (big) opp.name.ifBlank { opp.abbr } else opp.abbr), fontSize = if (big) 13.sp else 11.5.sp, color = Hz.text,
            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (result) {
            val us = if (home) g.homeScore else g.awayScore; val them = if (home) g.awayScore else g.homeScore
            val win = us != null && them != null && us > them
            Text(
                if (us != null && them != null) "$us:$them" + when (g.decision) { "overtime" -> " n.V."; "shootout" -> " n.P."; else -> "" } else "–",
                fontSize = if (big) 14.sp else 11.5.sp, fontWeight = FontWeight.Bold, color = if (win) Hz.okText else Hz.warnText,
            )
        } else Text(g.time.orEmpty(), fontSize = if (big) 13.sp else 11.sp, color = Hz.muted)
    }
}

@Composable
private fun GameCard(st: Hockey.State, box: Modifier, compact: Boolean = false) {
    val g = st.game
    Column(box.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
        val label = when {
            g == null -> "KEIN SPIEL ANGESETZT"
            g.live -> if (g.status == "intermission") "PAUSE" else "LIVE"
            g.finished -> "SCHLUSS" + decision(g).let { if (it.isBlank()) "" else " $it" }
            else -> (hockeyDay(g.date) + (g.time?.let { ", $it" } ?: "")).uppercase()
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (g?.live == true) { Dot(Hz.warn, 8.dp); Spacer(Modifier.width(7.dp)) }
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, color = if (g?.live == true) Hz.warnText else Hz.muted)
            Spacer(Modifier.weight(1f))
            g?.arena?.let { Text(it, fontSize = 10.sp, color = Hz.faint, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (g == null) return@Column
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Side(g.home.team, Modifier.weight(1f), compact)
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(if (compact) 96.dp else 170.dp)) {
                Text(g.score ?: (g.time ?: "–"), fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = if (compact) 32.sp else 48.sp, color = Hz.text, maxLines = 1)
                val sub = when {
                    g.live -> listOfNotNull(g.period, g.clock).joinToString(" · ")
                    g.finished -> g.periods.joinToString("  ") { "${it.first}:${it.second}" }
                    else -> if (g.isHome) "Heimspiel" else "Auswärts"
                }
                Text(sub, fontSize = 12.sp, color = Hz.muted, maxLines = 1)
                g.powerplay?.let { Text(it, fontSize = 11.sp, color = Hz.accent, maxLines = 1) }
            }
            Side(g.away.team, Modifier.weight(1f), compact)
        }
        st.note?.takeIf { g.live || g.finished }?.let { Text(it, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.accent, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (!compact) g.lastEvent?.takeIf { g.live || g.finished }?.let { e ->
            val what = when (e.type) { "goal" -> "Tor"; "penalty" -> "Strafe"; "period_end" -> "Drittelsende"; else -> "Penalty" }
            Text(
                listOfNotNull(what + (e.team?.let { " $it" } ?: ""), e.player, e.score, listOfNotNull(e.period, e.time).joinToString(" ").takeIf { it.isNotBlank() }).joinToString(" · "),
                fontSize = 12.sp, color = Hz.text.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (st.form.isNotEmpty() || st.rank != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            st.rank?.let { Text("Rang $it" + (st.rankIn?.let { r -> " $r" } ?: "") + (st.points?.let { p -> " · $p Punkte" } ?: "") + (st.gamesPlayed?.takeIf { st.rankIn == null }?.let { n -> " aus $n Spielen" } ?: ""), fontSize = 11.sp, color = Hz.muted) }
            Spacer(Modifier.width(6.dp))
            if (st.rankIn != null) st.form.takeLast(5).forEach { FormChip(it) }
            else st.form.takeLast(5).forEach { r ->
                val win = r.startsWith("W")
                Text(r, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.Black, modifier = Modifier.background(if (win) Hz.ok else Color(0xFFB0B8C4), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
            }
        }
    }
}

@Composable
private fun Side(t: HTeam, modifier: Modifier, compact: Boolean = false) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TeamLogo(t, if (compact) 44.dp else 64.dp)
        Text(if (compact) t.abbr else t.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
private fun Standings(st: Hockey.State, modifier: Modifier, compact: Boolean = false) {
    if (st.standings.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row {
            Text("TABELLE", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp, color = Hz.muted, modifier = Modifier.weight(1f))
            Text("Sp", fontSize = 10.sp, color = Hz.faint, modifier = Modifier.width(30.dp), textAlign = TextAlign.End)
            Text("TD", fontSize = 10.sp, color = Hz.faint, modifier = Modifier.width(38.dp), textAlign = TextAlign.End)
            Text("Pkt", fontSize = 10.sp, color = Hz.faint, modifier = Modifier.width(38.dp), textAlign = TextAlign.End)
        }
        st.standings.forEach { s ->
            Row(
                Modifier.fillMaxWidth().background(if (s.fav) Hz.accent.copy(alpha = 0.18f) else Color.Transparent, RoundedCornerShape(5.dp)).padding(horizontal = 4.dp).height(if (compact) 19.dp else 22.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${s.rank}", fontSize = 11.sp, color = Hz.muted, modifier = Modifier.width(22.dp))
                TeamLogo(HTeam(s.id, s.abbr, s.abbr, s.logo, null), 16.dp); Spacer(Modifier.width(7.dp))
                Text(s.abbr, fontSize = 12.sp, fontWeight = if (s.fav) FontWeight.Bold else FontWeight.Normal, color = Hz.text, modifier = Modifier.weight(1f))
                Text("${s.gp}", fontSize = 11.sp, color = Hz.muted, modifier = Modifier.width(30.dp), textAlign = TextAlign.End)
                Text((if (s.gd > 0) "+" else "") + s.gd, fontSize = 11.sp, color = Hz.muted, modifier = Modifier.width(38.dp), textAlign = TextAlign.End)
                Text("${s.pts}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.width(38.dp), textAlign = TextAlign.End)
            }
            if (s.breakAfter) Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).height(1.dp).background(Color(0x40FFFFFF)))
        }
    }
}

/** Phone and tablet: the game of the day or the next one. */
@Composable
fun HockeyCard(st: Hockey.State, focused: Boolean, modifier: Modifier = Modifier) {
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.SportsHockey, st.team?.name ?: "Hockey", tag = st.rank?.let { "Rang $it" })
        Row(verticalAlignment = Alignment.CenterVertically) {
            TeamLogo(st.game?.home?.team, 34.dp)
            Text(hockeyLine(st) ?: st.error ?: "Kein Spiel angesetzt", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 2,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
            TeamLogo(st.game?.away?.team, 34.dp)
        }
        st.note?.let { Text(it, fontSize = 12.sp, color = Hz.accent, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.CenterHorizontally)) }
    }
}
