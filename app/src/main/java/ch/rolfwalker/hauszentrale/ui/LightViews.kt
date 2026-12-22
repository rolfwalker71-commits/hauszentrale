package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.home.Lamps
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.launch

/** Colour shown for a lamp: its RGB colour, or an approximation of its white tone. */
internal fun lampColor(l: Lamps.LampState): Color = when {
    !l.reachable || !l.on -> Color(0xFF3A414C)
    l.colorMode == 1 -> Color(0xFF000000 or (l.rgb.toLong() and 0xFFFFFF))
    else -> {
        val t = ((l.ct.coerceIn(1700, 6500) - 1700) / 4800f)
        Color(1f, 0.72f + 0.26f * t, 0.38f + 0.6f * t)
    }
}

private data class Preset(val label: String, val kelvin: Int? = null, val rgb: Int? = null)
private val whites = listOf(Preset("Warm", kelvin = 2700), Preset("Neutral", kelvin = 4000), Preset("Kalt", kelvin = 6000))
private val colours = listOf(Preset("Rot", rgb = 0xFF2A10), Preset("Orange", rgb = 0xFF8A00), Preset("Grün", rgb = 0x20D040), Preset("Blau", rgb = 0x2050FF), Preset("Violett", rgb = 0xA030FF))

@Composable
fun LightScreen(tv: Boolean, onBack: () -> Unit) {
    val st by Lamps.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { Lamps.acquireView(); onDispose { Lamps.releaseView() } }
    val first = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { if (tv) runCatching { first.requestFocus() } }
    fun run(block: suspend () -> String?) = scope.launch { msg = block() }

    Page("Licht", onBack, tv) {
        // room inside the scroll area, so the focus ring and zoom of the outer buttons are not clipped
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(if (tv) 10.dp else 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ActionButton("Alle ein", { run { Lamps.all(true) } }, Modifier.focusRequester(first), primary = true)
                ActionButton("Alle aus", { run { Lamps.all(false) } })
                Spacer(Modifier.width(8.dp))
                msg?.let { Text(it, fontSize = 12.sp, color = Hz.warnText) }
            }
            if (st.lamps.isEmpty()) Text("Noch keine Lampe eingerichtet: Einstellungen → Licht.", fontSize = 13.sp, color = Hz.muted)
            st.lamps.forEach { l -> LampRow(l, tv) { run(it) } }
            Text("Steuerung direkt im Heimnetz (Xiaomi miIO), ohne Cloud. Jedes Gerät fragt die Lampen selbst ab" +
                (if (st.reading && System.currentTimeMillis() - st.updatedAt > 15_000) " · wird gelesen …" else "") +
                (st.updatedAt.takeIf { it > 0 }?.let { " · Stand " + java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalTime().let { z -> "%02d:%02d:%02d".format(z.hour, z.minute, z.second) } } ?: "") + ".",
                fontSize = 10.5.sp, color = Hz.faint)
        }
    }
}

@Composable
private fun LampRow(l: Lamps.LampState, tv: Boolean, run: (suspend () -> String?) -> Unit) {
    if (tv) { LampRowTv(l, run); return }
    Column(
        Modifier.fillMaxWidth().background(Hz.glass, RoundedCornerShape(14.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(14.dp).background(lampColor(l), CircleShape))
            Spacer(Modifier.width(9.dp))
            Text(l.name, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Hz.text)
            Spacer(Modifier.width(10.dp))
            Text(
                when {
                    l.error != null -> l.error
                    !l.reachable -> "…"
                    !l.on -> "aus"
                    else -> "ein · ${l.bright} %" + if (l.colorMode == 2 && l.ct > 0) " · ${l.ct} K" else ""
                },
                fontSize = 12.sp, color = if (l.error != null) Hz.warnText else Hz.muted, modifier = Modifier.weight(1f),
            )
        }
        val row = Modifier.then(if (tv) Modifier else Modifier.horizontalScroll(rememberScrollState())).padding(vertical = 3.dp, horizontal = 3.dp)
        Row(row, horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionButton(if (l.on) "Aus" else "Ein", { run { Lamps.power(l.did, !l.on) } }, primary = !l.on)
            Spacer(Modifier.width(6.dp))
            listOf(10, 40, 70, 100).forEach { p -> ActionButton("$p %", { run { Lamps.bright(l.did, p) } }) }
        }
        Row(row, horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            whites.forEach { p -> ActionButton(p.label, { run { Lamps.colorTemp(l.did, p.kelvin!!) } }) }
            Spacer(Modifier.width(6.dp))
            colours.forEach { p -> ColourButton(p) { run { Lamps.color(l.did, p.rgb!!) } } }
        }
    }
}

/** TV: name and state on the left, all buttons in two lines to the right; three lamps fit on one screen. */
@Composable
private fun LampRowTv(l: Lamps.LampState, run: (suspend () -> String?) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Hz.glass, RoundedCornerShape(14.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(170.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(lampColor(l), CircleShape))
                Spacer(Modifier.width(8.dp))
                Text(l.name, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                when {
                    l.error != null -> l.error
                    !l.reachable -> "…"
                    !l.on -> "aus"
                    else -> "ein · ${l.bright} %" + if (l.colorMode == 2 && l.ct > 0) " · ${l.ct} K" else ""
                },
                fontSize = 11.sp, color = if (l.error != null) Hz.warnText else Hz.muted, maxLines = 2, modifier = Modifier.padding(start = 20.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                ActionButton(if (l.on) "Aus" else "Ein", { run { Lamps.power(l.did, !l.on) } }, primary = !l.on)
                Spacer(Modifier.width(6.dp))
                listOf(10, 40, 70, 100).forEach { p -> ActionButton("$p %", { run { Lamps.bright(l.did, p) } }) }
            }
            Row(Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                whites.forEach { p -> ActionButton(p.label, { run { Lamps.colorTemp(l.did, p.kelvin!!) } }) }
                Spacer(Modifier.width(6.dp))
                colours.forEach { p -> ColourButton(p) { run { Lamps.color(l.did, p.rgb!!) } } }
            }
        }
    }
}

@Composable
private fun ColourButton(p: Preset, onClick: () -> Unit) {
    Focusable(onClick, shape = CircleShape, focusScale = 1.15f) { f ->
        Box(
            Modifier.size(30.dp).background(Color(0xFF000000 or p.rgb!!.toLong()), CircleShape)
                .border(if (f) 3.dp else 1.dp, if (f) Hz.accent else Color(0x55FFFFFF), CircleShape),
        )
    }
}

/** Card for the TV home row and the phone home screen. */
@Composable
fun LightCard(st: Lamps.State, focused: Boolean, modifier: Modifier) {
    Column(
        modifier.background(if (focused) Color(0xE62C3542) else Hz.glass, RoundedCornerShape(14.dp))
            .border(1.dp, Hz.glassBorder, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        CardHeader(Icons.Outlined.Lightbulb, "Licht")
        val on = st.lamps.filter { it.reachable && it.on }
        when {
            st.updatedAt == 0L -> Text("Wird geladen …", fontSize = 11.sp, color = Hz.muted)
            on.isEmpty() -> Text("Alle aus", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
            else -> Row(verticalAlignment = Alignment.Bottom) {
                BigNumber("${on.size}", size = 24)
                Text(" von ${st.lamps.size} ein", fontSize = 11.sp, color = Hz.muted, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { st.lamps.forEach { l -> Box(Modifier.size(10.dp).background(lampColor(l), CircleShape)) } }
        Text(
            (on.ifEmpty { st.lamps }).joinToString(", ") { it.name }, fontSize = 11.sp,
            color = Hz.text.copy(alpha = 0.8f), maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Header chip on the TV home: how many lamps are on; OK opens the light page. */
@Composable
fun LightPill(st: Lamps.State) {
    val on = st.lamps.filter { it.reachable && it.on }
    Row(
        Modifier.background(if (on.isNotEmpty()) Color(0x33FFC860) else Color(0x14FFFFFF), RoundedCornerShape(50))
            .border(1.dp, if (on.isNotEmpty()) Color(0x80FFC860) else Color(0x30FFFFFF), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Lightbulb, null, tint = if (on.isNotEmpty()) Color(0xFFFFC860) else Hz.text.copy(alpha = 0.8f), modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            when { st.updatedAt == 0L -> "Licht"; on.isEmpty() -> "Licht aus"; on.size == st.lamps.size -> "Licht: alle an"; else -> "Licht: ${on.size} an" },
            fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text,
        )
    }
}
