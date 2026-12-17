package ch.rolfwalker.hauszentrale.ui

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
        CardHeader(Icons.Outlined.CleaningServices, p.data?.name ?: "Wischroboter")
        val r = p.data
        when {
            !p.configured -> {
                Text("Noch nicht eingerichtet", fontSize = 12.sp, color = Hz.text)
                Text("OK drücken, um das Eufy-Konto einzutragen.", fontSize = 10.sp, color = Hz.muted)
            }
            r == null -> Text(p.error ?: "Wird geladen …", fontSize = 11.sp, color = Hz.warnText, maxLines = 3)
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
    Page(r?.name ?: "Wischroboter", onBack, tv) {
        if (r == null) { Text(p.error ?: "Wird geladen …", color = Hz.warnText, fontSize = 13.sp); return@Page }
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
                    Text(robotLine(r), fontSize = 12.sp, color = Hz.muted)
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
                ActionButton(c.label, { if (c == RobotCommand.START) confirm = c else HouseMonitor.robotCommand(c) }, primary = i == 0)
            }
            ActionButton("Aktualisieren", { HouseMonitor.refreshRobot() })
        }
        Text("Steuerung über die Eufy-Cloud (inoffiziell). Räume, Karte und Saugstärke stellst du weiter in der Eufy-App ein.", fontSize = 10.sp, color = Hz.faint, modifier = Modifier.padding(top = 6.dp))
    }
    confirm?.let { c ->
        Choice("Ganze Wohnung putzen?", listOf("Starten", "Abbrechen"), onPick = { i ->
            if (i == 0) HouseMonitor.robotCommand(c)
            confirm = null
        }, onDismiss = { confirm = null })
    }
}
