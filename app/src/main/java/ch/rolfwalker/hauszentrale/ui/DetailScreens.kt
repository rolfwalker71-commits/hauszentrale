package ch.rolfwalker.hauszentrale.ui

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import ch.rolfwalker.hauszentrale.home.Alert
import ch.rolfwalker.hauszentrale.home.House
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.home.PowerAction
import ch.rolfwalker.hauszentrale.home.PveGuest
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz

@Composable
private fun Section(title: String) = Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))

@Composable
private fun Bar(percent: Double, color: Color) {
    Box(Modifier.fillMaxWidth().height(5.dp).background(Hz.track, RoundedCornerShape(3.dp))) {
        Box(Modifier.fillMaxWidth((percent / 100).coerceIn(0.0, 1.0).toFloat()).height(5.dp).background(color, RoundedCornerShape(3.dp)))
    }
}

/** Info row; on TV focusable so the list scrolls to it with the remote. */
@Composable
internal fun InfoRow(tv: Boolean, content: @Composable () -> Unit) = RowCard(if (tv) ({}) else null, content)

@Composable
internal fun SectionTitle(title: String) = Section(title)

@Composable
private fun RowCard(onClick: (() -> Unit)?, content: @Composable () -> Unit) {
    val inner: @Composable (Boolean) -> Unit = { f ->
        Column(Modifier.fillMaxWidth().background(if (f) Color(0xE62C3542) else Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(12.dp)) { content() }
    }
    if (onClick != null) Focusable(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), focusScale = 1.01f) { inner(it) } else inner(false)
}

@Composable
fun ProxmoxScreen(house: House, tv: Boolean, onBack: () -> Unit) {
    val px = house.proxmox.data
    var actionsFor by remember { mutableStateOf<PveGuest?>(null) }
    var confirm by remember { mutableStateOf<Pair<PveGuest, PowerAction>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    Page("Proxmox", onBack, tv) {
        if (px == null) { Text(house.proxmox.error ?: "Wird geladen …", color = Hz.warnText, fontSize = 13.sp); return@Page }
        error?.let { Text(it, color = Hz.warnText, fontSize = 12.sp) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Section("Knoten") }
            items(px.nodes, key = { "n" + it.name }) { n ->
                RowCard(null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(if (n.online) Hz.ok else Hz.warn)
                        Spacer(Modifier.width(8.dp))
                        Text(n.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.weight(1f))
                        Text("CPU ${Fmt.pct(n.cpu * 100)} · RAM ${Fmt.bytes(n.mem)} / ${Fmt.bytes(n.maxMem)}", fontSize = 11.sp, color = Hz.muted)
                    }
                }
            }
            item { Section("VMs und Container · OK für Aktionen") }
            items(px.guests, key = { it.id }) { g ->
                val busy = house.busy[g.id]
                val idx = px.guests.indexOf(g)
                Box(if (idx == 0) Modifier.focusRequester(first) else Modifier) {
                    RowCard({ actionsFor = g }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Dot(when { busy != null -> Hz.accent; g.running -> Hz.ok; else -> Hz.faint })
                            Spacer(Modifier.width(8.dp))
                            Text("${g.vmid}", fontSize = 11.sp, color = Hz.muted, modifier = Modifier.width(34.dp))
                            Column(Modifier.weight(1f)) {
                                Text(g.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
                                Text(
                                    busy ?: (if (g.running) "läuft seit ${Fmt.uptime(g.uptime)}" else statusDe(g.status)) + " · ${g.kind} · ${g.node}",
                                    fontSize = 10.5.sp, color = if (busy != null) Hz.accent else Hz.muted,
                                )
                            }
                            if (g.running) Text("CPU ${Fmt.pct(g.cpu * 100)} · ${Fmt.bytes(g.mem)} / ${Fmt.bytes(g.maxMem)}", fontSize = 11.sp, color = Hz.muted)
                        }
                    }
                }
            }
            if (px.storages.isNotEmpty()) {
                item { Section("Speicher") }
                items(px.storages, key = { "s" + it.node + it.name }) { s ->
                    RowCard(null) {
                        Row { Text(s.name + if (s.shared) "" else " · ${s.node}", fontSize = 12.sp, color = Hz.text, modifier = Modifier.weight(1f)); Text("${Fmt.bytes(s.used)} / ${Fmt.bytes(s.total)}", fontSize = 11.sp, color = Hz.muted) }
                        Spacer(Modifier.height(6.dp))
                        Bar(s.percent, if (s.percent >= ch.rolfwalker.hauszentrale.data.Settings.storageWarnPercent) Hz.warn else Hz.blue)
                    }
                }
            }
            proxmoxExtra(px, tv)
        }
    }
    LaunchedEffect(Unit) { HouseMonitor.refreshNow(all = true) }
    LaunchedEffect(px != null) { if (tv && px != null && px.guests.isNotEmpty()) runCatching { first.requestFocus() } }

    actionsFor?.let { g ->
        val acts = if (g.running) listOf(PowerAction.SHUTDOWN, PowerAction.REBOOT, PowerAction.STOP) else listOf(PowerAction.START)
        Choice(g.name, acts.map { it.label }, onPick = { i -> confirm = g to acts[i]; actionsFor = null }, onDismiss = { actionsFor = null })
    }
    confirm?.let { (g, a) ->
        Choice(a.question.format(g.name), listOf(a.label, "Abbrechen"), onPick = { i ->
            if (i == 0) HouseMonitor.power(g, a) { error = it }
            confirm = null
        }, onDismiss = { confirm = null }, startOnSecond = a == PowerAction.STOP)
    }
}

private fun statusDe(s: String) = when (s) { "stopped" -> "gestoppt"; "paused" -> "pausiert"; "suspended" -> "angehalten"; else -> s }

/** Small focusable choice dialog. */
@Composable
fun Choice(title: String, options: List<String>, onPick: (Int) -> Unit, onDismiss: () -> Unit, startOnSecond: Boolean = false) {
    val fr = remember { List(options.size) { FocusRequester() } }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(320.dp).background(Color(0xF2161B23), RoundedCornerShape(16.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Hz.text)
            options.forEachIndexed { i, o ->
                Focusable({ onPick(i) }, Modifier.fillMaxWidth().focusRequester(fr[i]), shape = RoundedCornerShape(10.dp), focusScale = 1.02f) { f ->
                    Text(o, fontSize = 13.sp, color = Hz.text, modifier = Modifier.fillMaxWidth().background(if (f) Hz.accent.copy(alpha = 0.35f) else Color(0x0FFFFFFF)).padding(horizontal = 14.dp, vertical = 10.dp))
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { fr[if (startOnSecond && options.size > 1) 1 else 0].requestFocus() } }
}

@Composable
fun SynologyScreen(house: House, tv: Boolean, onBack: () -> Unit) {
    val syn = house.synology.data
    LaunchedEffect(Unit) { HouseMonitor.refreshNow() }
    Page("Synology", onBack, tv) {
        if (syn == null) { Text(house.synology.error ?: "Wird geladen …", color = Hz.warnText, fontSize = 13.sp); return@Page }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text(listOfNotNull(syn.model, syn.dsm, syn.uptime?.let { "läuft seit " + upDe(it) }).joinToString(" · "), fontSize = 12.sp, color = Hz.muted) }
            item {
                InfoRow(tv) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        syn.cpu?.let { Ring(it.toDouble(), Hz.blue, "$it %", size = 44.dp, stroke = 4.dp, caption = "CPU", labelSize = 11) }
                        syn.mem?.let { Ring(it.toDouble(), Hz.violet, "$it %", size = 44.dp, stroke = 4.dp, caption = "RAM" + (syn.memTotal?.let { m -> " · " + Fmt.bytes(m) } ?: ""), labelSize = 11) }
                        if (syn.rx != null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("↓ ${Fmt.rate(syn.rx)}", fontSize = 13.sp, color = Hz.teal); Text("↑ ${Fmt.rate(syn.tx ?: 0)}", fontSize = 13.sp, color = Hz.violet)
                            Text("Netzwerk", fontSize = 10.sp, color = Hz.muted)
                        }
                        syn.sysTemp?.let { Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            BigNumber("$it °C", if (syn.tempWarn) Hz.warnText else Hz.text, 18); Text("System", fontSize = 10.sp, color = Hz.muted)
                        } }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            StatusLine(syn.dsmUpdate == null, syn.dsmUpdate?.let { "DSM-Update: $it" } ?: "DSM aktuell")
                        }
                    }
                }
            }
            if (syn.missing.isNotEmpty()) item { Text("Nicht lesbar: " + syn.missing.joinToString(", ") + ". Dem Benutzer in DSM Administratorrechte geben, um das zu sehen.", fontSize = 11.sp, color = Hz.warnText) }
            if (syn.volumes.isNotEmpty()) item { Section("Volumes") }
            items(syn.volumes, key = { "v" + it.name }) { v ->
                RowCard(null) {
                    Row { StatusLine(v.healthy, v.name); Spacer(Modifier.weight(1f)); Text("${Fmt.bytes(v.used)} / ${Fmt.bytes(v.total)} · ${Fmt.pct(v.percent)}", fontSize = 11.sp, color = Hz.muted) }
                    Spacer(Modifier.height(6.dp))
                    Bar(v.percent, if (v.percent >= ch.rolfwalker.hauszentrale.data.Settings.storageWarnPercent) Hz.warn else Hz.teal)
                }
            }
            if (syn.disks.isNotEmpty()) item { Section("Disks") }
            items(syn.disks, key = { "d" + it.name }) { d ->
                InfoRow(tv) { Row { StatusLine(d.healthy, d.name); Spacer(Modifier.weight(1f)); Text((d.temp?.let { "$it °C · " } ?: "") + d.status, fontSize = 11.sp, color = Hz.muted) } }
            }
            if (syn.backups.isNotEmpty()) item { Section("Hyper Backup") }
            items(syn.backups, key = { "b" + it.name }) { b ->
                InfoRow(tv) { Row { StatusLine(if (b.failed || b.stale) false else if (b.ok) true else null, b.name); Spacer(Modifier.weight(1f)); Text(listOfNotNull(resultDe(b.result), b.at?.let { "zuletzt " + Fmt.dateTime(it) + (b.ageDays?.takeIf { d -> d >= 2 }?.let { d -> " ($d Tage)" } ?: "") } ?: b.time, b.nextAt?.let { "nächstes " + Fmt.dateTime(it) }).joinToString(" · "), fontSize = 11.sp, color = if (b.failed || b.stale) Hz.warnText else Hz.muted) }
                    b.error?.let { Text(it, fontSize = 10.5.sp, color = Hz.warnText) } }
            }
            syn.containers?.let { cs ->
                item { Section("Container (${cs.count { it.running }} von ${cs.size} laufen)") }
                if (cs.isEmpty()) item { Text("Keine Container.", fontSize = 11.sp, color = Hz.muted) }
                items(cs, key = { "c" + it.name }) { c ->
                    InfoRow(tv) { Row { StatusLine(if (c.running) true else null, c.name); Spacer(Modifier.weight(1f)); Text(if (c.running) "läuft" else containerDe(c.status), fontSize = 11.sp, color = Hz.muted) } }
                }
            }
        }
    }
}

private fun upDe(s: String) = Regex("^(\\d+):(\\d+):(\\d+)$").find(s)?.destructured?.let { (h, _, _) -> h.toLong().let { if (it >= 48) "${it / 24} Tagen" else "$it h" } } ?: s
private fun resultDe(s: String) = when (s.lowercase()) { "done", "success" -> "erfolgreich"; "backingup", "running" -> "läuft"; "fail", "failed", "error" -> "fehlgeschlagen"; "partial" -> "nur teilweise"; "none", "" -> null; else -> s }
private fun containerDe(s: String) = when (s.lowercase()) { "stopped", "exited" -> "gestoppt"; "paused" -> "pausiert"; "restarting" -> "startet neu"; else -> s }

@Composable
fun AlertsScreen(house: House, tv: Boolean, onBack: () -> Unit) {
    val first = remember { FocusRequester() }
    var ask by remember { mutableStateOf<Alert?>(null) }
    Page("Warnungen", onBack, tv) {
        if (house.alerts.isEmpty()) {
            Text("Alles in Ordnung.", fontSize = 15.sp, color = Hz.okText)
            Text("Aktualisiert ${Fmt.time(house.updatedAt)}", fontSize = 11.sp, color = Hz.muted)
            return@Page
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(house.alerts, key = { it.key }) { a ->
                Box(if (a == house.alerts.first()) Modifier.focusRequester(first) else Modifier) {
                    RowCard(if (a.guestKey != null) ({ ask = a }) else null) {
                        Text(a.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.warnText)
                        Text("${a.detail} · seit ${Fmt.time(a.since)}" + if (a.guestKey != null) " · OK: Optionen" else "", fontSize = 11.sp, color = Hz.muted)
                    }
                }
            }
        }
    }
    LaunchedEffect(house.alerts.isNotEmpty()) { if (tv && house.alerts.isNotEmpty() && house.alerts.first().guestKey != null) runCatching { first.requestFocus() } }
    ask?.let { a ->
        val guest = house.proxmox.data?.guests?.firstOrNull { it.key == a.guestKey }
        val opts = listOfNotNull(if (guest != null) "Starten" else null, "Absichtlich gestoppt (nicht mehr warnen)", "Abbrechen")
        Choice(a.title, opts, onPick = { i ->
            when (opts[i]) {
                "Starten" -> guest?.let { HouseMonitor.power(it, PowerAction.START) {} }
                "Abbrechen" -> {}
                else -> HouseMonitor.acknowledge(a)
            }
            ask = null
        }, onDismiss = { ask = null })
    }
}
