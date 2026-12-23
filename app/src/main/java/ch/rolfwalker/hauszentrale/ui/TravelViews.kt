package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Board
import ch.rolfwalker.hauszentrale.home.Departure
import ch.rolfwalker.hauszentrale.home.TrafficMsg
import ch.rolfwalker.hauszentrale.home.Travel
import ch.rolfwalker.hauszentrale.home.TravelState
import ch.rolfwalker.hauszentrale.home.WeatherWarning
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

fun warnColor(level: Int) = when { level >= 4 -> Color(0xFFFF5A50); level == 3 -> Hz.warn; else -> Color(0xFFF0C83C) }

internal fun lineColor(d: Departure) = when (d.category) {
    "S", "SN" -> Color(0xFF5B9BFF)
    "B", "BUS", "NFB" -> Color(0xFFF2A541)
    "IR", "IC", "ICE", "EC", "RE", "PE", "EXT" -> Color(0xFFFF5A50)
    else -> Hz.teal
}

@Composable
internal fun rememberMinute(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(15_000); now = System.currentTimeMillis() } }
    return now
}

/** "in 4'", "jetzt", or the time when more than an hour away. */
internal fun countdown(d: Departure, now: Long): String {
    val m = ((d.real - now) / 60_000).toInt()
    return when { m <= 0 -> "jetzt"; m < 60 -> "in $m'"; else -> Fmt.clock(d.real) }
}

// --- header pills (TV) ------------------------------------------------------------------------------------------

@Composable
fun TravelPill(st: TravelState) {
    val now = rememberMinute()
    val g = st.gotthard
    val next = st.next
    val text = listOfNotNull(
        next?.let { "${it.line} → ${it.to} ${countdown(it, now)}" },
        when {
            g?.delayMin != null -> "Gotthard ${Fmt.minutes(g.delayMin)}"
            g?.jamKm != null -> "Gotthard ${Fmt.km(g.jamKm).substringBefore(" (")}"
            st.trafficConfigured && st.trafficAt > 0 -> "Gotthard frei"
            else -> null
        },
    ).joinToString(" · ").ifBlank { "Unterwegs" }
    val warn = (g?.delayMin ?: 0) >= 30
    Row(
        Modifier.background(if (warn) Hz.warn.copy(alpha = 0.16f) else Color(0x14FFFFFF), RoundedCornerShape(50))
            .border(1.dp, if (warn) Hz.warn.copy(alpha = 0.55f) else Color(0x30FFFFFF), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Train, null, tint = Hz.blue, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (warn) Hz.warnText else Hz.text, maxLines = 1)
    }
}

@Composable
fun WarnPill(st: TravelState) {
    val w = st.relevantWarnings.maxByOrNull { it.level } ?: return
    val more = st.relevantWarnings.size - 1
    Row(
        Modifier.background(warnColor(w.level).copy(alpha = 0.18f), RoundedCornerShape(50)).border(1.dp, warnColor(w.level).copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Warning, null, tint = warnColor(w.level), modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(6.dp))
        Text("${w.name} Stufe ${w.level}" + if (more > 0) " +$more" else "", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text, maxLines = 1)
    }
}

// --- screen -----------------------------------------------------------------------------------------------------

@Composable
fun TravelScreen(tv: Boolean, onBack: () -> Unit) {
    DisposableEffect(Unit) { Travel.acquireLive(); onDispose { Travel.releaseLive() } }
    val st by Travel.state.collectAsStateWithLifecycle()
    val now = rememberMinute()
    val box = Modifier.background(Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(14.dp)
    androidx.activity.compose.BackHandler(onBack = onBack)
    val boards = st.boards.ifEmpty { Settings.travelStations.map { Board(it, emptyList()) } }
    // pages: one per station, then traffic and warnings
    val titles = boards.map { it.station.substringAfter(", ").takeIf { n -> n != it.station } ?: it.station } + "Verkehr und Warnungen"
    val pager = androidx.compose.foundation.pager.rememberPagerState { titles.size }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val firsts = remember(titles.size) { List(titles.size) { androidx.compose.ui.focus.FocusRequester() } }
    var detail by remember { mutableStateOf<String?>(null) }
    fun go(i: Int) {
        if (i !in titles.indices) return
        scope.launch { pager.animateScrollToPage(i); delay(60); runCatching { firsts[i].requestFocus() } }
    }
    LaunchedEffect(Unit) { if (tv) { delay(250); runCatching { firsts[0].requestFocus() } } }
    Page("Unterwegs", onBack, tv) {
        // tabs: where am I, what is left and right
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            titles.forEachIndexed { i, t ->
                val on = pager.currentPage == i
                Text(
                    t, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) Color.Black else Hz.text.copy(alpha = 0.8f), maxLines = 1,
                    modifier = Modifier.background(if (on) Hz.accent else Color(0x14FFFFFF), RoundedCornerShape(50))
                        .then(if (tv) Modifier else Modifier.androidxClickable { go(i) }).padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            if (tv) Text("◀ ▶ Seite wechseln · OK zeigt die Verbindung", fontSize = 10.sp, color = Hz.muted)
        }
        androidx.compose.foundation.pager.HorizontalPager(
            pager, Modifier.fillMaxWidth().weight(1f).onPreviewKeyEvent { e ->
                if (!tv || e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    androidx.compose.ui.input.key.Key.DirectionRight -> { go(pager.currentPage + 1); true }
                    androidx.compose.ui.input.key.Key.DirectionLeft -> { go(pager.currentPage - 1); true }
                    else -> false
                }
            },
            pageSpacing = 16.dp, userScrollEnabled = !tv, verticalAlignment = Alignment.Top,
        ) { page ->
            if (page < boards.size) BoardPage(boards[page], now, tv, box, firsts[page]) { detail = it.key }
            else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // a real (full width) focus target: a zero-size one made the pager jump to the page before when the content changed
                Box(Modifier.fillMaxWidth().height(1.dp).focusRequester(firsts[page]).focusable()) {}
                if (st.civil.isNotEmpty()) CivilBox(st, box.fillMaxWidth())
                if (st.activeWarnings.isNotEmpty()) WarningsBox(st, box.fillMaxWidth())
                TrafficBox(st, box.fillMaxWidth())
                PassesBox(st, box.fillMaxWidth())
                if (st.activeWarnings.isEmpty()) WarningsBox(st, box.fillMaxWidth())
                if (st.civil.isEmpty() && Settings.civilOn) CivilBox(st, box.fillMaxWidth())
            }
        }
        Text("Fahrplan: transport.opendata.ch · Verkehr: ASTRA über opentransportdata.swiss · Pässe: TCS · Warnungen: MeteoSchweiz, Alertswiss (BABS)", fontSize = 9.sp, color = Hz.faint, modifier = Modifier.padding(top = 6.dp))
    }
    detail?.let { k ->
        val d = st.boards.flatMap { it.departures }.firstOrNull { it.key == k }
        if (d == null) detail = null else JourneyDialog(d, boards.firstOrNull { b -> b.departures.any { it.key == k } }?.station.orEmpty(), now) { detail = null }
    }
}

private fun Modifier.androidxClickable(onClick: () -> Unit) = this.then(Modifier.clickable(onClick = onClick))

@Composable
private fun BoardPage(b: Board, now: Long, tv: Boolean, box: Modifier, first: androidx.compose.ui.focus.FocusRequester, onOpen: (Departure) -> Unit) {
    val list = b.departures.filter { it.real > now - 60_000 }
    val reach = now + Settings.travelMinutes * 60_000L
    Column(box.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
            Icon(if (list.firstOrNull()?.category in setOf("B", "BUS", "NFB")) Icons.Outlined.DirectionsBus else Icons.Outlined.Train, null, tint = Hz.blue, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text("Ab ${b.station}", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Hz.text, modifier = Modifier.weight(1f))
            if (Settings.travelMinutes > 0) Text("${Settings.travelMinutes}' zu Fuss", fontSize = 10.sp, color = Hz.muted)
        }
        b.error?.let { Text(it, fontSize = 11.sp, color = Hz.warnText) }
        if (list.isEmpty()) {
            Text(if (b.error == null) "Wird geladen …" else "Keine Abfahrten", fontSize = 12.sp, color = Hz.muted)
            Box(Modifier.fillMaxWidth().height(1.dp).focusRequester(first).focusable()) {}
        }
        list.forEachIndexed { i, d ->
            Focusable({ onOpen(d) }, (if (i == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth(), shape = RoundedCornerShape(8.dp), focusScale = 1f) { f ->
                DepartureRow(d, now, tv, d.real < reach, Modifier.background(if (f) Color(0x24FFFFFF) else Color.Transparent).padding(horizontal = 6.dp, vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun DepartureRow(d: Departure, now: Long, tv: Boolean, gone: Boolean, modifier: Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            d.line, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1,
            modifier = Modifier.width(if (tv) 62.dp else 54.dp).background(lineColor(d).copy(alpha = if (gone) 0.35f else 0.85f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
        Spacer(Modifier.width(9.dp))
        Text(Fmt.clock(d.at), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (gone) Hz.faint else Hz.text, modifier = Modifier.width(44.dp))
        if (d.delayMin > 0) Text("+${d.delayMin}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Hz.warn, modifier = Modifier.width(30.dp)) else Spacer(Modifier.width(30.dp))
        Text(
            d.to, fontSize = 13.sp, color = if (gone) Hz.faint else Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            textDecoration = if (d.cancelled) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
        )
        if (d.live) Text("LIVE", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Hz.okText, modifier = Modifier.padding(horizontal = 4.dp))
        d.platform?.let { Text((if (d.category in setOf("B", "BUS", "NFB")) "Kante " else "Gl. ") + it, fontSize = 10.sp, color = Hz.muted, modifier = Modifier.padding(horizontal = 6.dp)) }
        Text(if (d.cancelled) "fällt aus" else countdown(d, now), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (d.cancelled) Hz.warn else if (gone) Hz.faint else Hz.okText, modifier = Modifier.width(56.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

/** One connection: live status and all stops with their times. */
@Composable
private fun JourneyDialog(d: Departure, from: String, now: Long, onDismiss: () -> Unit) {
    val fr = remember { androidx.compose.ui.focus.FocusRequester() }
    val scroll = rememberScrollState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.widthIn(max = 620.dp).fillMaxWidth(0.9f).fillMaxHeight(0.88f).background(Color(0xF2161B23), RoundedCornerShape(16.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp)).padding(18.dp)
                .onPreviewKeyEvent { e ->
                    // the stop list scrolls with up and down; the only button stays focused
                    if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        androidx.compose.ui.input.key.Key.DirectionDown -> { scope.launch { scroll.animateScrollBy(260f) }; true }
                        androidx.compose.ui.input.key.Key.DirectionUp -> { scope.launch { scroll.animateScrollBy(-260f) }; true }
                        else -> false
                    }
                },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.line, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.background(lineColor(d), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
                Spacer(Modifier.width(10.dp))
                Text("→ ${d.to}", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Hz.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val (txt, col) = when {
                    d.cancelled -> "FÄLLT AUS" to Hz.warn
                    !d.live -> "FAHRPLAN" to Hz.muted
                    d.delayMin > 0 -> "LIVE +${d.delayMin}'" to Hz.warn
                    else -> "LIVE pünktlich" to Hz.okText
                }
                Text(txt, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = col, modifier = Modifier.border(1.dp, col.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 3.dp))
            }
            Text(
                listOfNotNull(
                    "Ab $from ${Fmt.clock(d.at)}" + if (d.delayMin > 0) " (heute ${Fmt.clock(d.real)})" else "",
                    d.platform?.let { if (d.category in setOf("B", "BUS", "NFB")) "Kante $it" else "Gleis $it" },
                    if (!d.cancelled) countdown(d, now) else null,
                    d.operator.takeIf { it.isNotBlank() },
                    d.occupancy?.let { when (it) { 1 -> "wenig besetzt"; 2 -> "mittel besetzt"; 3 -> "stark besetzt"; else -> null } },
                ).joinToString(" · "),
                fontSize = 12.sp, color = Hz.muted,
            )
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
                if (d.stops.isEmpty()) Text("Keine Halte bekannt.", fontSize = 12.sp, color = Hz.muted)
                d.stops.forEachIndexed { i, s ->
                    val t = s.dep ?: s.arr
                    val passed = t != null && t + (s.delay ?: 0) * 60_000L < now
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Box(Modifier.width(18.dp), contentAlignment = Alignment.Center) {
                            Dot(if (i == 0) Hz.accent else if (i == d.stops.lastIndex) Hz.blue else if (passed) Hz.faint else Hz.text.copy(alpha = 0.7f), if (i == 0 || i == d.stops.lastIndex) 9.dp else 6.dp)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(t?.let { Fmt.clock(it) } ?: "", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (passed) Hz.faint else Hz.text, modifier = Modifier.width(46.dp))
                        Text((s.delay ?: 0).takeIf { it > 0 }?.let { "+$it" } ?: "", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Hz.warn, modifier = Modifier.width(32.dp))
                        Text(s.name, fontSize = 13.sp, color = if (passed) Hz.faint else Hz.text, fontWeight = if (i == 0 || i == d.stops.lastIndex) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        s.platform?.let { Text((if (d.category in setOf("B", "BUS", "NFB")) "Kante " else "Gl. ") + it, fontSize = 10.sp, color = Hz.muted) }
                    }
                }
            }
            Text("Zeiten laut Fahrplan, Verspätung aus Echtzeitdaten, soweit vorhanden · ▲ ▼ blättert", fontSize = 9.5.sp, color = Hz.faint)
            ActionButton("Schliessen", onDismiss, Modifier.focusRequester(fr), primary = true)
        }
    }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
}

@Composable
private fun TrafficBox(st: TravelState, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.DirectionsCar, null, tint = Hz.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text("Gotthard und Pässe", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Hz.text, modifier = Modifier.weight(1f))
            if (st.trafficAt > 0) Text(Fmt.clock(st.trafficAt), fontSize = 10.sp, color = Hz.faint)
        }
        when {
            !st.trafficConfigured -> Text("Für Verkehrsmeldungen braucht es einen Gratis-Schlüssel von opentransportdata.swiss: Einstellungen → Unterwegs.", fontSize = 11.5.sp, color = Hz.muted)
            st.trafficError != null && st.trafficAt == 0L -> Text(st.trafficError, fontSize = 11.5.sp, color = Hz.warnText)
            st.trafficAt == 0L -> Text("Wird geladen …", fontSize = 12.sp, color = Hz.muted)
            else -> {
                val g = st.gotthard
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Gotthard-Strassentunnel", fontSize = 13.sp, color = Hz.text, modifier = Modifier.weight(1f))
                    Text(
                        when { g == null -> "kein Stau"; g.delayMin != null -> "+" + Fmt.minutes(g.delayMin); g.jamKm != null -> Fmt.km(g.jamKm).substringBefore(" (") + " Stau"; else -> "Behinderung" },
                        fontSize = 15.sp, fontWeight = FontWeight.Bold, color = when { g == null -> Hz.okText; (g.delayMin ?: 0) >= 30 -> Hz.warn; else -> Hz.accent },
                    )
                }
                // only closures (passes, closed roads); roadworks are left out
                val others = st.traffic.filter { it != g && it.closed && !it.roadworks }
                if (others.isEmpty()) Text("Keine Sperrungen auf deinen Strecken.", fontSize = 11.sp, color = Hz.muted)
                if (others.size > 3) Text("${others.size} Sperrungen · mit den Pfeiltasten durchgehen, die gewählte wird ganz angezeigt", fontSize = 10.5.sp, color = Hz.muted)
                others.sortedByDescending { it.closed }.take(80).forEach { TrafficRow(it) }
                if (g != null) TrafficRow(g)
            }
        }
    }
}

@Composable
private fun PassesBox(st: TravelState, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.DirectionsCar, null, tint = Hz.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text("Pässe", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Hz.text, modifier = Modifier.weight(1f))
            if (st.passesAt > 0) Text("Quelle: TCS · " + Fmt.clock(st.passesAt), fontSize = 10.sp, color = Hz.faint)
        }
        when {
            st.passes.isEmpty() && st.passesError != null -> Text(st.passesError, fontSize = 11.5.sp, color = Hz.muted)
            st.passes.isEmpty() -> Text("Wird geladen …", fontSize = 12.sp, color = Hz.muted)
            else -> st.passes.forEach { p ->
                val c = when (p.status) { 0 -> Hz.okText; 1 -> Hz.accent; 2 -> Hz.warn; else -> Hz.muted }
                Focusable({}, Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp), focusScale = 1f) { f ->
                    Column(Modifier.fillMaxWidth().background(if (f) Color(0x1FFFFFFF) else Color.Transparent).padding(horizontal = 5.dp, vertical = 3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Dot(c, 8.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(p.name, fontSize = 13.sp, color = Hz.text, modifier = Modifier.weight(1f))
                            Text(p.statusText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c)
                        }
                        p.info?.let { Text(it, fontSize = 10.5.sp, color = Hz.muted, maxLines = if (f) 6 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 16.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrafficRow(m: TrafficMsg) {
    // focusable, so the remote can walk through a long list (the column scrolls along); the chosen one opens fully
    var open by remember { mutableStateOf(false) }
    Focusable({ open = !open }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp), focusScale = 1f) { f ->
        Row(Modifier.fillMaxWidth().background(if (f) Color(0x1FFFFFFF) else Color.Transparent).padding(horizontal = 5.dp, vertical = 3.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 4.dp)) { Dot(if (m.closed) Hz.warn else Hz.accent, 7.dp) }
            Spacer(Modifier.width(7.dp))
            Text(m.text, fontSize = 11.sp, color = Hz.text.copy(alpha = 0.9f), maxLines = if (f || open) 20 else 2, overflow = TextOverflow.Ellipsis, lineHeight = 14.sp)
        }
    }
}

@Composable
private fun CivilBox(st: TravelState, modifier: Modifier) {
    val red = Color(0xFFFF5A5A)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Warning, null, tint = if (st.civil.isNotEmpty()) red else Hz.muted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text("Alertswiss " + Settings.civilCantonSet().sorted().joinToString(", "), fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Hz.text, modifier = Modifier.weight(1f))
            Text("Bevölkerungsschutz", fontSize = 10.sp, color = Hz.faint)
        }
        when {
            st.civilError != null && st.civilAt == 0L -> Text(st.civilError, fontSize = 11.5.sp, color = Hz.warnText)
            st.civilAt == 0L -> Text("Wird geladen …", fontSize = 12.sp, color = Hz.muted)
            st.civil.isEmpty() -> Text("Keine Meldungen für " + Settings.civilCantonSet().sorted().joinToString(", ") + " und die ganze Schweiz.", fontSize = 12.sp, color = Hz.okText)
            else -> st.civil.forEach { a ->
                val c = if (a.allClear) Hz.okText else red
                Focusable({}, Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp), focusScale = 1f) { f ->
                    Column(
                        Modifier.fillMaxWidth().background(c.copy(alpha = 0.10f), RoundedCornerShape(8.dp)).border(1.dp, c.copy(alpha = 0.45f), RoundedCornerShape(8.dp)).padding(9.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text((if (a.allClear) "Entwarnung: " else "") + a.title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = c, modifier = Modifier.weight(1f))
                            a.publisher?.let { Text(it, fontSize = 10.sp, color = Hz.muted) }
                        }
                        Text(listOfNotNull(a.event, a.area, a.sent).joinToString(" · "), fontSize = 11.sp, color = Hz.muted)
                        if (a.text.isNotBlank()) Text(a.text, fontSize = 11.sp, color = Hz.text.copy(alpha = 0.9f), maxLines = if (f) 20 else 4, overflow = TextOverflow.Ellipsis, lineHeight = 14.sp)
                        if (f) a.instructions.forEach { Text("• " + it, fontSize = 11.sp, color = Hz.text) }
                    }
                }
            }
        }
    }
}

@Composable
fun CivilPill(st: TravelState) {
    val a = st.civil.firstOrNull { !it.allClear } ?: return
    val red = Color(0xFFFF5A5A)
    Row(
        Modifier.background(red.copy(alpha = 0.18f), RoundedCornerShape(50)).border(1.dp, red.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Warning, null, tint = red, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(6.dp))
        Text("Alertswiss: " + a.title.take(28), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text, maxLines = 1)
    }
}

@Composable
fun WarningsBox(st: TravelState, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Warning, null, tint = st.activeWarnings.maxByOrNull { it.level }?.let { warnColor(it.level) } ?: Hz.muted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text("Warnungen ${Settings.warnPlz}", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Hz.text, modifier = Modifier.weight(1f))
            Text("MeteoSchweiz", fontSize = 10.sp, color = Hz.faint)
        }
        val list = st.warnings.filter { it.level >= 2 }
        when {
            st.warningsError != null && st.warningsAt == 0L -> Text(st.warningsError, fontSize = 11.5.sp, color = Hz.warnText)
            st.warningsAt == 0L -> Text("Wird geladen …", fontSize = 12.sp, color = Hz.muted)
            list.isEmpty() -> Text("Keine Warnungen. Alles ruhig.", fontSize = 12.sp, color = Hz.okText)
            else -> list.forEach { WarningRow(it) }
        }
    }
}

@Composable
private fun WarningRow(w: WeatherWarning) = Focusable({}, Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp), focusScale = 1f) { _ ->
    Column(
        Modifier.fillMaxWidth().background(warnColor(w.level).copy(alpha = 0.10f), RoundedCornerShape(8.dp)).border(1.dp, warnColor(w.level).copy(alpha = 0.45f), RoundedCornerShape(8.dp)).padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${w.name} · Stufe ${w.level}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = warnColor(w.level), modifier = Modifier.weight(1f))
            if (w.outlook) Text("Vorabinformation", fontSize = 10.sp, color = Hz.muted)
        }
        Text("Gültig " + Fmt.dayClock(w.from) + (w.to?.let { " bis " + Fmt.dayClock(it) } ?: ""), fontSize = 11.sp, color = Hz.muted)
        if (w.text.isNotBlank()) Text(w.text, fontSize = 11.sp, color = Hz.text.copy(alpha = 0.9f), maxLines = 6, overflow = TextOverflow.Ellipsis, lineHeight = 14.sp)
    }
}

// --- phone card -------------------------------------------------------------------------------------------------

@Composable
fun TravelCard(st: TravelState, focused: Boolean, modifier: Modifier = Modifier) {
    val now = rememberMinute()
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.Train, "Unterwegs", tag = st.boards.firstOrNull()?.station)
        st.activeWarnings.maxByOrNull { it.level }?.let { w ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(warnColor(w.level), 7.dp); Spacer(Modifier.width(6.dp))
                Text("${w.name}-Warnung Stufe ${w.level}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = warnColor(w.level))
            }
        }
        val reach = now + Settings.travelMinutes * 60_000L
        val deps = st.boards.flatMap { it.departures }.filter { !it.cancelled && it.real >= reach }.sortedBy { it.real }.take(3)
        if (deps.isEmpty()) Text(if (st.boardsAt == 0L) "Wird geladen …" else "Keine Abfahrten", fontSize = 11.sp, color = Hz.muted)
        deps.forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.line, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, modifier = Modifier.width(50.dp).background(lineColor(d).copy(alpha = 0.85f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                Spacer(Modifier.width(7.dp))
                Text(d.to, fontSize = 12.sp, color = Hz.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (d.delayMin > 0) Text("+${d.delayMin} ", fontSize = 11.sp, color = Hz.warn)
                Text(countdown(d, now), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.okText)
            }
        }
        if (st.trafficConfigured && st.trafficAt > 0) {
            val g = st.gotthard
            Text(
                "Gotthard: " + when { g == null -> "kein Stau"; g.delayMin != null -> "+" + Fmt.minutes(g.delayMin); g.jamKm != null -> Fmt.km(g.jamKm).substringBefore(" (") + " Stau"; else -> "Behinderung" } +
                    st.closures.size.takeIf { it > 0 }?.let { " · $it Sperrung" + if (it > 1) "en" else "" }.orEmpty(),
                fontSize = 11.sp, color = if (g == null) Hz.muted else Hz.accent,
            )
        }
    }
}
