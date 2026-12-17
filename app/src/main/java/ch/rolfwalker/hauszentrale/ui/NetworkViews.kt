package ch.rolfwalker.hauszentrale.ui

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
@Composable
fun TrafficGraph(samples: List<Pair<Long, Long>>, modifier: Modifier) {
    Canvas(modifier) {
        if (samples.size < 2) return@Canvas
        val max = samples.maxOf { maxOf(it.first, it.second) }.coerceAtLeast(125_000).toFloat() // at least 1 Mbit/s
        val stepX = size.width / (samples.size - 1)
        fun line(v: (Pair<Long, Long>) -> Long, c: Color, fill: Boolean) {
            val p = Path()
            samples.forEachIndexed { i, s ->
                val x = i * stepX; val y = size.height - v(s) / max * size.height * 0.92f
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            if (fill) {
                val f = Path().apply { addPath(p); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                drawPath(f, Brush.verticalGradient(listOf(c.copy(alpha = 0.35f), Color.Transparent)))
            }
            drawPath(p, c, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
        }
        line({ it.second }, Hz.violet, false)
        line({ it.first }, Hz.teal, true)
    }
}

@Composable
fun NetworkCard(house: House, focused: Boolean, modifier: Modifier = Modifier) {
    val p = house.network
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.Wifi, "Netzwerk")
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
                    Text("↓ ${Fmt.mbit(n.downRate)}", fontSize = 10.sp, color = Hz.teal, maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                    Text("↑ ${Fmt.mbit(n.upRate)} Mbit/s", fontSize = 10.sp, color = Hz.violet, maxLines = 1, modifier = Modifier.weight(1f))
                    Text("${n.hosts.count { it.active }} Geräte", fontSize = 10.sp, color = Hz.muted, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun NetworkScreen(house: House, tv: Boolean, onBack: () -> Unit) {
    val p = house.network
    val n = p.data
    var confirm by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showAll by remember { mutableStateOf(false) }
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
                            Text("↓ ${Fmt.rate(n.downRate)}", fontSize = 12.sp, color = Hz.teal, modifier = Modifier.weight(1f))
                            Text("↑ ${Fmt.rate(n.upRate)}", fontSize = 12.sp, color = Hz.violet)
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
            val active = n.hosts.filter { it.active }
            item {
                Text("Geräte im Netz: ${active.size} aktiv · ${n.hosts.size} bekannt" + (if (n.hostsAt > 0) " · Stand ${Fmt.ago(n.hostsAt)}" else ""), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted, modifier = Modifier.padding(top = 8.dp))
            }
            items(if (showAll) n.hosts else active, key = { it.mac + it.ip + it.name }) { h ->
                Row(Modifier.fillMaxWidth().background(Hz.glass, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dot(if (h.active) Hz.ok else Hz.faint)
                    Spacer(Modifier.width(8.dp))
                    Text(h.name, fontSize = 13.sp, color = if (h.active) Hz.text else Hz.muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOf(h.ip.ifBlank { "–" }, if (h.wifi) "WLAN" else "LAN").joinToString(" · "), fontSize = 11.sp, color = Hz.muted)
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
    confirm?.let { on ->
        Choice(if (on) "Gäste-WLAN einschalten?" else "Gäste-WLAN ausschalten?", listOf(if (on) "Einschalten" else "Ausschalten", "Abbrechen"), onPick = { i ->
            if (i == 0) HouseMonitor.setGuestWifi(on) { error = it }
            confirm = null
        }, onDismiss = { confirm = null })
    }
}
