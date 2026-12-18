package ch.rolfwalker.hauszentrale.ui

import androidx.compose.ui.graphics.drawscope.clipRect
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.home.Fritz
import ch.rolfwalker.hauszentrale.home.House
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz

/** Throughput as two lines (down teal, up violet), scaled to the highest value. */
/**
 * Live WAN curve over the last [windowSec] seconds. The samples arrive every few seconds; the curve
 * scrolls smoothly in between. Only the Canvas redraws (4 times a second), nothing recomposes.
 */
@Composable
fun TrafficGraph(@Suppress("UNUSED_PARAMETER") legacy: List<Pair<Long, Long>>, modifier: Modifier, windowSec: Int = 120) {
    val samples by HouseMonitor.rates.collectAsState()
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now.longValue = System.currentTimeMillis(); delay(250) } }
    Canvas(modifier) {
        val t1 = now.longValue - 3_000 // a little behind "now", so a new sample slides in instead of jumping
        val t0 = t1 - windowSec * 1000L
        val pts = samples.filter { it.t >= t0 - 15_000 }
        if (pts.size < 2) return@Canvas
        val max = pts.maxOf { maxOf(it.down, it.up) }.coerceAtLeast(125_000).toFloat() // at least 1 Mbit/s
        fun x(t: Long) = (t - t0).toFloat() / (t1 - t0) * size.width
        fun line(v: (HouseMonitor.RateSample) -> Long, c: Color, fill: Boolean) {
            val p = Path()
            var px = 0f; var py = 0f
            pts.forEachIndexed { i, s ->
                val xx = x(s.t); val yy = size.height - v(s) / max * size.height * 0.92f
                if (i == 0) p.moveTo(xx, yy) else { val mx = (px + xx) / 2; p.cubicTo(mx, py, mx, yy, xx, yy) }
                px = xx; py = yy
            }
            if (px < size.width) p.lineTo(size.width, py)
            clipRect {
                if (fill) {
                    val f = Path().apply { addPath(p); lineTo(size.width, size.height); lineTo(x(pts.first().t), size.height); close() }
                    drawPath(f, Brush.verticalGradient(listOf(c.copy(alpha = 0.35f), Color.Transparent)))
                }
                drawPath(p, c, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
            }
        }
        line({ it.up }, Hz.violet, false)
        line({ it.down }, Hz.teal, true)
    }
}

@Composable
fun NetworkCard(house: House, focused: Boolean, modifier: Modifier = Modifier) {
    val p = house.network
    val liveLast = HouseMonitor.rates.collectAsState().value.lastOrNull()
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.Wifi, "Netzwerk", warnings = house.alerts.count { it.source == ch.rolfwalker.hauszentrale.home.Source.NETWORK })
        val n = p.data
        when {
            !p.configured -> Text("Ausgeschaltet", fontSize = 12.sp, color = Hz.muted)
            n == null -> Text(p.error ?: "Wird geladen …", fontSize = 11.sp, color = Hz.warnText, maxLines = 2)
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(if (n.connected && p.error == null) Hz.ok else Hz.warn, 7.dp)
                    Spacer(Modifier.width(7.dp))
                    BigNumber(n.ipv4 ?: if (n.connected) "keine IPv4" else "offline", size = 19)
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    TrafficGraph(house.traffic, Modifier.fillMaxWidth().height(30.dp).align(Alignment.BottomCenter))
                }
                Row {
                    Text("↓ ${Fmt.mbit((liveLast?.down ?: n.downRate))}", fontSize = 10.sp, color = Hz.teal, maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                    Text("↑ ${Fmt.mbit((liveLast?.up ?: n.upRate))} Mbit/s", fontSize = 10.sp, color = Hz.violet, maxLines = 1, modifier = Modifier.weight(1f))
                    Text("${n.hosts.count { it.active }} Geräte", fontSize = 10.sp, color = Hz.muted, maxLines = 1)
                }
                val people by ch.rolfwalker.hauszentrale.home.Presence.state.collectAsState()
                if (people.isNotEmpty()) {
                    val home = people.filter { it.home }
                    Text(if (home.isEmpty()) "Niemand daheim" else "Daheim: " + home.joinToString(", ") { it.name }, fontSize = 10.5.sp, color = if (home.isEmpty()) Hz.muted else Hz.okText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

@Composable
fun NetworkScreen(house: House, tv: Boolean, onBack: () -> Unit) {
    val liveLast = HouseMonitor.rates.collectAsState().value.lastOrNull()
    val p = house.network
    val n = p.data
    var confirm by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showAll by remember { mutableStateOf(false) }
    var assign by remember { mutableStateOf<ch.rolfwalker.hauszentrale.home.NetHost?>(null) }
    var qr by remember { mutableStateOf(false) }
    val people by ch.rolfwalker.hauszentrale.home.Presence.state.collectAsState()
    Page("Netzwerk", onBack, tv) {
        if (n == null) { Text(p.error ?: "Wird geladen …", color = Hz.warnText, fontSize = 13.sp); return@Page }
        error?.let { Text(it, color = Hz.warnText, fontSize = 12.sp) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1.2f).background(Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Externe IP", fontSize = 11.sp, color = Hz.muted)
                        Text(n.ipv4 ?: "–", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = if (tv) 34.sp else 28.sp, color = Hz.text)
                        n.ipv6?.let { Text(it, fontSize = 11.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        StatusLine(n.connected, (if (n.connected) "Online seit " + Fmt.uptime(n.uptime) else "Internet: ${n.status}") + (n.model?.let { " · $it" } ?: ""))
                    }
                    Column(Modifier.weight(1f).background(Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Durchsatz (letzte 10 Minuten)", fontSize = 11.sp, color = Hz.muted)
                        TrafficGraph(house.traffic, Modifier.fillMaxWidth().height(56.dp))
                        Row {
                            Text("↓ ${Fmt.rate((liveLast?.down ?: n.downRate))}", fontSize = 12.sp, color = Hz.teal, modifier = Modifier.weight(1f))
                            Text("↑ ${Fmt.rate((liveLast?.up ?: n.upRate))}", fontSize = 12.sp, color = Hz.violet)
                        }
                        Text("Seit Neustart: ↓ ${Fmt.bytes(n.totalDown)} · ↑ ${Fmt.bytes(n.totalUp)}", fontSize = 10.sp, color = Hz.muted)
                    }
                }
            }
            item {
                val guest = n.guestWifi
                val sub = when {
                    !Fritz.hasLogin -> "Zum Schalten in den Einstellungen einen Fritzbox-Benutzer eintragen"
                    guest == null -> "Status nicht lesbar (Anmeldung prüfen)"
                    else -> (if (guest) "Eingeschaltet" else "Ausgeschaltet") + (n.guestSsid?.let { " · $it" } ?: "")
                }
                val row: @Composable (Boolean) -> Unit = { f ->
                    Row(
                        Modifier.fillMaxWidth().background(if (f) Color(0xE62C3542) else Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Gäste-WLAN", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
                            Text(sub, fontSize = 11.sp, color = Hz.muted)
                        }
                        if (guest != null) Switch(guest, onCheckedChange = null)
                    }
                }
                if (guest != null) Focusable({ confirm = !guest }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), focusScale = 1.01f) { row(it) } else row(false)
            }
            item { ActionButton("QR-Code fürs Gäste-WLAN zeigen", { qr = true }) }
            item {
                Column(Modifier.fillMaxWidth().background(Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Wer ist daheim", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
                    if (people.isEmpty()) Text("Unten ein Handy wählen und einer Person zuordnen. Ist eines ihrer Geräte im WLAN, gilt sie als daheim" + (if (tv) "; heimkommen wird auf dem Fernseher gemeldet." else "."), fontSize = 11.sp, color = Hz.muted)
                    people.forEach { pp ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Dot(if (pp.home) Hz.ok else Hz.faint, 8.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(pp.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (pp.home) Hz.text else Hz.muted, modifier = Modifier.weight(1f))
                            Text((if (pp.home) "daheim seit " else "weg seit ") + sinceText(pp.since), fontSize = 11.5.sp, color = if (pp.home) Hz.okText else Hz.muted)
                        }
                    }
                    if (people.isNotEmpty()) Text("Weg gilt erst nach rund 10 Minuten ohne Gerät im WLAN. Stand alle 5 Minuten.", fontSize = 10.sp, color = Hz.faint)
                }
            }
            val active = n.hosts.filter { it.active }
            item {
                Text("Geräte im Netz: ${active.size} aktiv · ${n.hosts.size} bekannt" + (if (n.hostsAt > 0) " · Stand ${Fmt.ago(n.hostsAt)}" else ""), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted, modifier = Modifier.padding(top = 8.dp))
            }
            items(if (showAll) n.hosts else active, key = { it.mac + it.ip + it.name }) { h ->
                val owner = remember(people, h.mac) { ch.rolfwalker.hauszentrale.home.Presence.owner(h.mac) }
                Focusable({ if (h.mac.isNotBlank()) assign = h }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), focusScale = 1.01f) { f ->
                    Row(Modifier.fillMaxWidth().background(if (f) Color(0xE62C3542) else Hz.glass, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Dot(if (h.active) Hz.ok else Hz.faint)
                        Spacer(Modifier.width(8.dp))
                        Text(h.name, fontSize = 13.sp, color = if (h.active) Hz.text else Hz.muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        owner?.let { Text(it, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.okText, modifier = Modifier.padding(end = 10.dp)) }
                        Text(listOf(h.ip.ifBlank { "–" }, if (h.wifi) "WLAN" else "LAN").joinToString(" · "), fontSize = 11.sp, color = Hz.muted)
                    }
                }
            }
            item {
                ActionButton(if (showAll) "Nur aktive Geräte" else "Alle bekannten Geräte zeigen", { showAll = !showAll; if (!showAll) Unit })
            }
            item {
                ActionButton("Geräteliste neu laden", { Fritz.invalidateHosts(); HouseMonitor.refreshNetwork() })
            }
        }
    }
    if (qr) GuestWifiDialog { qr = false }
    assign?.let { h -> AssignDialog(h, onDone = { assign = null; HouseMonitor.refreshNetwork() }) }
    confirm?.let { on ->
        Choice(if (on) "Gäste-WLAN einschalten?" else "Gäste-WLAN ausschalten?", listOf(if (on) "Einschalten" else "Ausschalten", "Abbrechen"), onPick = { i ->
            if (i == 0) HouseMonitor.setGuestWifi(on) { error = it }
            confirm = null
        }, onDismiss = { confirm = null })
    }
}

private fun sinceText(ms: Long): String {
    val t = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
    return if (t.toLocalDate() == java.time.LocalDate.now()) Fmt.time(t) else t.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM. HH:mm"))
}

/** Gives a device of the Fritzbox list to a person, a new one, or nobody. */
@Composable
private fun AssignDialog(h: ch.rolfwalker.hauszentrale.home.NetHost, onDone: () -> Unit) {
    val names = remember { ch.rolfwalker.hauszentrale.home.Presence.assignments().keys.sorted() }
    val owner = remember { ch.rolfwalker.hauszentrale.home.Presence.owner(h.mac) }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    if (!naming) {
        val options = names.map { if (it == owner) "✓ $it" else it } + listOf("Neue Person …") + (if (owner != null) listOf("Niemandem zuordnen") else emptyList()) + listOf("Abbrechen")
        Choice("Wem gehört «${h.name}»?", options, onPick = { i ->
            when {
                i < names.size -> { ch.rolfwalker.hauszentrale.home.Presence.assign(h.mac, names[i]); onDone() }
                options[i] == "Neue Person …" -> naming = true
                options[i] == "Niemandem zuordnen" -> { ch.rolfwalker.hauszentrale.home.Presence.assign(h.mac, null); onDone() }
                else -> onDone()
            }
        }, onDismiss = onDone)
    } else androidx.compose.ui.window.Dialog(onDismissRequest = onDone) {
        Column(
            Modifier.width(340.dp).background(Color(0xF2161B23), RoundedCornerShape(16.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Name der Person", fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Hz.text)
            HzField("Name", name, { name = it.take(30) }, keyboardType = androidx.compose.ui.text.input.KeyboardType.Text)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("Speichern", { if (name.isNotBlank()) { ch.rolfwalker.hauszentrale.home.Presence.assign(h.mac, name); onDone() } }, primary = true)
                ActionButton("Abbrechen", onDone)
            }
        }
    }
}
