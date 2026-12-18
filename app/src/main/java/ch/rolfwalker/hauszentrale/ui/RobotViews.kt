package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.collectAsState
import ch.rolfwalker.hauszentrale.home.RobotMaps
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.home.Eufy
import ch.rolfwalker.hauszentrale.home.House
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.home.RobotCommand
import ch.rolfwalker.hauszentrale.home.RobotState
import ch.rolfwalker.hauszentrale.home.RobotStatus
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz

private fun stateColor(r: RobotStatus): Color = when {
    r.errors.isNotEmpty() || r.state == RobotState.FAULT -> Hz.warn
    r.state in setOf(RobotState.CLEANING, RobotState.WASHING, RobotState.MAPPING, RobotState.RETURNING) -> Hz.teal
    else -> Hz.ok
}

private fun batteryColor(b: Int) = when { b <= 15 -> Hz.warn; b <= 40 -> Hz.accent; else -> Hz.ok }

/** What the robot is doing, in one line. */
fun robotLine(r: RobotStatus): String = when {
    r.errors.isNotEmpty() -> Eufy.errorText(r.errors.first())
    r.dustCollecting -> "Station saugt Staub ab"
    r.station != null && r.state in setOf(RobotState.DOCKED, RobotState.CHARGING, RobotState.STANDBY) -> "Station: ${r.station}"
    else -> r.state.label
}

@Composable
fun RobotCard(house: House, focused: Boolean, modifier: Modifier = Modifier) {
    val p = house.robot
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.CleaningServices, p.data?.name ?: "Wischroboter", warnings = house.alerts.count { it.source == ch.rolfwalker.hauszentrale.home.Source.ROBOT })
        val r = p.data
        when {
            !p.configured -> {
                Text("Noch nicht eingerichtet", fontSize = 12.sp, color = Hz.text)
                Text("OK drücken, um das Eufy-Konto einzutragen.", fontSize = 10.sp, color = Hz.muted)
            }
            r == null -> Text(p.error ?: "Wird geladen …", fontSize = 11.sp, color = Hz.warnText, maxLines = 3)
            r != null && RobotMaps.state.collectAsState().value.map != null -> Row(Modifier.height(86.dp), verticalAlignment = Alignment.CenterVertically) {
                // with a floor plan: state and battery as text, the plan beside it
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(stateColor(r), 7.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(r.state.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 2, lineHeight = 15.sp)
                    }
                    r.battery?.let { Text("Akku $it %", fontSize = 10.5.sp, color = batteryColor(it)) }
                    val line = house.robotBusy ?: robotLine(r).takeIf { it != r.state.label }
                    line?.let { Text(it, fontSize = 10.sp, color = if (r.errors.isNotEmpty()) Hz.warnText else Hz.muted, maxLines = 2) }
                    if (p.error != null) Text("Stand ${p.at?.let { Fmt.time(it) } ?: "–"}", fontSize = 10.sp, color = Hz.faint)
                }
                RobotMapMini(Modifier.padding(start = 6.dp).weight(1.25f).fillMaxHeight())
            }
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                r.battery?.let { Ring(it.toDouble(), batteryColor(it), "$it", size = 44.dp, stroke = 4.dp, labelSize = 12) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(stateColor(r), 7.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(r.state.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 1)
                    }
                    val line = house.robotBusy ?: robotLine(r).takeIf { it != r.state.label }
                    line?.let { Text(it, fontSize = 10.5.sp, color = if (r.errors.isNotEmpty()) Hz.warnText else Hz.muted, maxLines = 2) }
                    if (p.error != null) Text("Stand ${p.at?.let { Fmt.time(it) } ?: "–"}", fontSize = 10.sp, color = Hz.faint)
                }
            }
        }
    }
}

@Composable
fun RobotScreen(house: House, tv: Boolean, onBack: () -> Unit) {
    val p = house.robot
    val r = p.data
    var confirm by remember { mutableStateOf<RobotCommand?>(null) }
    var roomsAsk by remember { mutableStateOf<List<Int>?>(null) }
    Page(r?.name ?: "Wischroboter", onBack, tv) {
        if (r == null) { Text(p.error ?: "Wird geladen …", color = Hz.warnText, fontSize = 13.sp); return@Page }
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) { RobotBody(house, r, p.at, tv, { confirm = it }, { roomsAsk = it }) }
    }
    roomsAsk?.let { ids ->
        val names = r?.rooms?.filter { it.id in ids }?.joinToString(", ") { it.name }.orEmpty()
        Choice("$names putzen?", listOf("Starten", "Abbrechen"), onPick = { i ->
            if (i == 0) HouseMonitor.robotCommand(RobotCommand.ROOMS, rooms = ids)
            roomsAsk = null
        }, onDismiss = { roomsAsk = null })
    }
    confirm?.let { c ->
        Choice("Ganze Wohnung putzen?", listOf("Starten", "Abbrechen"), onPick = { i ->
            if (i == 0) HouseMonitor.robotCommand(c)
            confirm = null
        }, onDismiss = { confirm = null })
    }
}

@Composable
private fun RobotBody(house: House, r: RobotStatus, at: java.time.LocalDateTime?, tv: Boolean, ask: (RobotCommand) -> Unit, askRooms: (List<Int>) -> Unit) {
    val p = house.robot
    run {
        val box = Modifier.background(Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(14.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(box.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                r.battery?.let { Ring(it.toDouble(), batteryColor(it), "$it %", size = 72.dp, stroke = 6.dp, labelSize = 15, caption = "Akku") }
                Spacer(Modifier.width(16.dp))
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(stateColor(r), 9.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(r.state.label, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = if (tv) 30.sp else 24.sp, color = Hz.text)
                    }
                    robotLine(r).takeIf { it != r.state.label }?.let { Text(it, fontSize = 12.sp, color = Hz.muted) }
                    Text(listOf("Eufy ${r.model}", p.at?.let { "Stand " + Fmt.time(it) }).filterNotNull().joinToString(" · "), fontSize = 10.5.sp, color = Hz.faint)
                }
            }
            if (r.errors.isNotEmpty()) Column(box.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Meldungen", fontSize = 11.sp, color = Hz.muted)
                r.errors.forEach { Text("• ${Eufy.errorText(it)}", fontSize = 13.sp, color = Hz.warnText) }
                Text("Nach dem Beheben verschwindet die Meldung beim nächsten Abruf.", fontSize = 10.sp, color = Hz.faint)
            }
        }
        Spacer(Modifier.height(4.dp))
        house.robotBusy?.let { Text(it, fontSize = 12.sp, color = if (it.endsWith("…")) Hz.muted else Hz.warnText) }
        val working = r.state in setOf(RobotState.CLEANING, RobotState.WASHING, RobotState.MAPPING)
        val cmds = buildList {
            when {
                working -> { add(RobotCommand.PAUSE); add(RobotCommand.HOME) }
                r.state == RobotState.PAUSED -> { add(RobotCommand.RESUME); add(RobotCommand.STOP); add(RobotCommand.HOME) }
                r.state == RobotState.RETURNING -> { add(RobotCommand.STOP) }
                else -> { add(RobotCommand.START); add(RobotCommand.HOME) }
            }
            if (r.state in setOf(RobotState.DOCKED, RobotState.CHARGING, RobotState.STANDBY)) add(RobotCommand.DUST)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            cmds.forEachIndexed { i, c ->
                ActionButton(c.label, { if (c == RobotCommand.START) ask(c) else HouseMonitor.robotCommand(c) }, primary = i == 0)
            }
            ActionButton("Aktualisieren", { HouseMonitor.refreshRobot() })
        }
        var sel by remember { mutableStateOf(listOf<Int>()) }
        val toggle: (Int) -> Unit = { id -> sel = if (id in sel) sel - id else sel + id }
        RobotMapBox(r, tv, sel, if (working) null else toggle)
        if (r.rooms.isNotEmpty() && !working) RoomsBox(r, tv, sel, toggle, { sel = emptyList() }) { ids -> askRooms(ids) }
        Spacer(Modifier.height(10.dp))
        val infoBox = Modifier.background(Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(12.dp)
        val boxes: List<@Composable (Modifier) -> Unit> = listOf(
            { m -> WearBox(r, m.then(infoBox)) },
            { m -> RunBox(r, m.then(infoBox)) },
            { m -> StationBox(r, m.then(infoBox)) },
        )
        if (tv) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { boxes.forEach { it(Modifier.weight(1f)) } }
        else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { boxes.forEach { it(Modifier.fillMaxWidth()) } }
        Text("Steuerung über die Eufy-Cloud (inoffiziell).", fontSize = 10.sp, color = Hz.faint, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun BoxTitle(text: String) = Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted, modifier = Modifier.padding(bottom = 6.dp))

@Composable
private fun WearBox(r: RobotStatus, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    BoxTitle("Verschleissteile")
    if (r.parts.isEmpty()) Text("Keine Angaben vom Roboter.", fontSize = 11.sp, color = Hz.faint)
    r.parts.forEach { part ->
        val pc = part.remainingPercent
        val col = when { pc <= 0 -> Hz.warn; pc <= 15 -> Hz.accent; else -> Hz.ok }
        Column {
            Row { Text(part.name, fontSize = 12.sp, color = Hz.text, modifier = Modifier.weight(1f)); Text(if (pc <= 0) "fällig" else "${pc.toInt()} % · ${part.remainingHours} h", fontSize = 11.sp, color = if (pc <= 15) Hz.warnText else Hz.muted) }
            Spacer(Modifier.height(3.dp))
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(4.dp).background(Hz.track, RoundedCornerShape(2.dp))) {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth((pc / 100).toFloat().coerceIn(0f, 1f)).height(4.dp).background(col, RoundedCornerShape(2.dp)))
            }
        }
    }
}

@Composable
private fun RunBox(r: RobotStatus, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    BoxTitle(if (r.state == RobotState.CLEANING || r.state == RobotState.PAUSED) "Aktuelle Reinigung" else "Reinigungen")
    r.lastArea?.let { BigNumber("$it m²", size = 22) }
    r.lastDuration?.takeIf { it > 0 }?.let { Text("Dauer " + Fmt.duration(it.toLong()), fontSize = 12.sp, color = Hz.text) }
    if (r.totalCount != null || r.totalArea != null) {
        if (r.lastArea != null) Spacer(Modifier.height(6.dp))
        r.totalCount?.let { BigNumber("$it", size = 22) }
        Text("Reinigungen insgesamt", fontSize = 11.sp, color = Hz.muted)
        Text(listOfNotNull(r.totalArea?.let { java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("de-CH")).format(it) + " m²" }, r.totalHours?.let { "$it Stunden" }).joinToString(" · "), fontSize = 12.sp, color = Hz.text)
        r.totalCount?.takeIf { it > 0 }?.let { n -> r.totalArea?.let { Text("Im Schnitt ${it / n} m² pro Reinigung", fontSize = 11.sp, color = Hz.muted) } }
    } else if (r.lastArea == null) Text("Keine Angaben.", fontSize = 11.sp, color = Hz.faint)
}

private fun levelText(l: Int?) = when (l) { 0 -> "leer"; 1 -> "unter 25 %"; 2 -> "25–50 %"; 3 -> "50–75 %"; 4 -> "über 75 %"; else -> "–" }

@Composable
private fun StationBox(r: RobotStatus, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    BoxTitle("Station")
    val clean = r.cleanWater?.let { "$it %" } ?: r.cleanLevel?.let { levelText(it) }
    Row { Text("Frischwasser", fontSize = 12.sp, color = Hz.text, modifier = Modifier.weight(1f)); Text(clean ?: "–", fontSize = 12.sp, color = if ((r.cleanWater ?: 100) <= 10 || r.cleanLevel == 0) Hz.warnText else Hz.muted) }
    if (r.dirtyLevel != null) Row { Text("Schmutzwasser", fontSize = 12.sp, color = Hz.text, modifier = Modifier.weight(1f)); Text(levelText(r.dirtyLevel), fontSize = 12.sp, color = if ((r.dirtyLevel ?: 0) >= 4) Hz.warnText else Hz.muted) }
    Spacer(Modifier.height(8.dp))
    BoxTitle("Saugstärke")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ch.rolfwalker.hauszentrale.home.ROBOT_SPEEDS.forEachIndexed { i, s ->
            ActionButton(s, { HouseMonitor.robotCommand(RobotCommand.SPEED, i) }, primary = r.speed == i)
        }
    }
}

@Composable
private fun RoomsBox(r: RobotStatus, tv: Boolean, sel: List<Int>, toggle: (Int) -> Unit, clear: () -> Unit, start: (List<Int>) -> Unit) {
    Column(
        Modifier.padding(top = 10.dp).fillMaxWidth().background(Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Räume", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted, modifier = Modifier.weight(1f))
            Text(if (sel.isEmpty()) "Räume antippen, dann starten. Die Reihenfolge der Auswahl gilt." else "${sel.size} gewählt", fontSize = 10.5.sp, color = Hz.faint)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            r.rooms.forEach { room ->
                val i = sel.indexOf(room.id)
                ActionButton(if (i >= 0) "${i + 1}. ${room.name}" else room.name, { toggle(room.id) }, primary = i >= 0)
            }
        }
        if (sel.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(if (sel.size == 1) "Diesen Raum putzen" else "${sel.size} Räume putzen", { start(sel) }, primary = true)
            ActionButton("Auswahl leeren", clear)
        }
    }
}
