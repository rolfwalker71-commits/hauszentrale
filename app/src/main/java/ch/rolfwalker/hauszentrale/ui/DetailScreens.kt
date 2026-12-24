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
    var picked by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val st = house.servers.firstOrNull { it.server.id == picked } ?: house.servers.firstOrNull()
    val px = st?.pve?.data
    var actionsFor by remember { mutableStateOf<PveGuest?>(null) }
    var confirm by remember { mutableStateOf<Pair<PveGuest, PowerAction>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    Page("Proxmox", onBack, tv) {
        if (house.servers.size > 1) ServerTabs(house, st?.server?.id.orEmpty()) { picked = it; error = null }
        if (st == null || !st.loaded) { Text(st?.error ?: "Wird geladen …", color = Hz.warnText, fontSize = 13.sp); return@Page }
        if (st.error != null && house.servers.size > 1) Text("Letzter Stand ${Fmt.time(st.at)} · ${st.error}", color = Hz.warnText, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp))
        error?.let { Text(it, color = Hz.warnText, fontSize = 12.sp) }
        androidx.compose.runtime.key(st.server.id) {
        if (px == null) PbsGrid(st, tv) else TileGrid(tv) {
            val running = px.guests.count { it.running }
            header("Übersicht")
            px.nodes.forEach { n ->
                item(key = "n" + n.name) {
                    Tile(tv, accent = if (n.online) null else Hz.warn) {
                        TileTitle(n.name, if (n.online) Hz.ok else Hz.warn, if (n.online) "online" else "offline")
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Ring(n.cpu * 100, Hz.blue, Fmt.pct(n.cpu * 100), size = 40.dp, stroke = 4.dp, caption = "CPU", labelSize = 10)
                            val memPct = if (n.maxMem > 0) n.mem * 100.0 / n.maxMem else 0.0
                            Ring(memPct, Hz.violet, Fmt.pct(memPct), size = 40.dp, stroke = 4.dp, caption = "RAM", labelSize = 10)
                        }
                        TileLine("RAM ${Fmt.bytes(n.mem)} / ${Fmt.bytes(n.maxMem)}")
                    }
                }
            }
            item(key = "kpiGuests") { KpiTile(tv, "VMs und Container", "$running / ${px.guests.size}", "laufen", color = if (running == px.guests.size) Hz.okText else Hz.text) }
            px.extra?.let { x ->
                val upd = x.updates.values.sumOf { it.size }
                item(key = "kpiUpd") { KpiTile(tv, "Updates", if (upd == 0) "aktuell" else "$upd", if (upd == 0) "alle Knoten" else "Pakete verfügbar", color = if (upd == 0) Hz.okText else Hz.accent) }
                item(key = "kpiFail") { KpiTile(tv, "Fehlgeschlagen (24 h)", "${x.failedTasks.size}", "Aufgaben", color = if (x.failedTasks.isEmpty()) Hz.okText else Hz.warnText, accent = if (x.failedTasks.isEmpty()) null else Hz.warn) }
            }
            header("VMs und Container · OK für Aktionen")
            px.guests.forEachIndexed { idx, g ->
                item(key = g.id) {
                    val busy = house.busy[g.uid]
                    Tile(tv, if (idx == 0) Modifier.focusRequester(first) else Modifier, onClick = { actionsFor = g }) {
                        TileTitle(g.name, when { busy != null -> Hz.accent; g.running -> Hz.ok; else -> Hz.faint }, "${g.vmid}")
                        TileLine(busy ?: (if (g.running) "läuft seit ${Fmt.uptime(g.uptime)}" else statusDe(g.status)), if (busy != null) Hz.accent else Hz.muted)
                        if (g.running) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("CPU", fontSize = 9.5.sp, color = Hz.muted, modifier = Modifier.width(30.dp)); Box(Modifier.weight(1f)) { TileBar(g.cpu * 100, Hz.blue) }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("RAM", fontSize = 9.5.sp, color = Hz.muted, modifier = Modifier.width(30.dp)); Box(Modifier.weight(1f)) { TileBar(if (g.maxMem > 0) g.mem * 100.0 / g.maxMem else 0.0, Hz.violet) }
                            }
                        }
                        TileLine("${g.kind} · ${g.node}" + if (g.running) " · ${Fmt.bytes(g.mem)}" else "", Hz.faint)
                    }
                }
            }
            if (px.storages.isNotEmpty()) {
                header("Speicher")
                px.storages.forEach { st ->
                    item(key = "s" + st.node + st.name) {
                        val warn = st.percent >= ch.rolfwalker.hauszentrale.data.Settings.storageWarnPercent
                        Tile(tv, accent = if (warn) Hz.warn else null) {
                            TileTitle(st.name, null, Fmt.pct(st.percent))
                            TileBar(st.percent, if (warn) Hz.warn else Hz.blue)
                            TileLine("${Fmt.bytes(st.used)} / ${Fmt.bytes(st.total)}")
                            TileLine(if (st.shared) "gemeinsam" else st.node, Hz.faint)
                        }
                    }
                }
            }
            proxmoxExtra(px, tv)
            header("Verlauf ${ch.rolfwalker.hauszentrale.home.History.DAYS} Tage")
            wide("histVol") { HistoryChart("Belegung der Speicher", ch.rolfwalker.hauszentrale.home.History.prefix(st.server) + "vol.", "%") }
            wide("histLoad") { HistoryChart("Auslastung CPU und RAM", ch.rolfwalker.hauszentrale.home.History.prefix(st.server) + "load.", "%") }
        }
        }
    }
    LaunchedEffect(Unit) { HouseMonitor.refreshNow(all = true) }
    // only when the page opens: after a change of the server the focus stays on its button
    LaunchedEffect(px != null) { if (tv && picked.isEmpty() && px != null && px.guests.isNotEmpty()) runCatching { first.requestFocus() } }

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
        TileGrid(tv) {
            wide("top") { Text(listOfNotNull(syn.model, syn.dsm, syn.uptime?.let { "läuft seit " + upDe(it) }).joinToString(" · "), fontSize = 12.sp, color = Hz.muted) }
            syn.cpu?.let { c -> item(key = "cpu") { KpiTile(tv, "CPU", "$c %", "Auslastung", ring = c.toDouble(), ringColor = Hz.blue) } }
            syn.mem?.let { m -> item(key = "mem") { KpiTile(tv, "RAM", "$m %", syn.memTotal?.let { "von " + Fmt.bytes(it) }, ring = m.toDouble(), ringColor = Hz.violet) } }
            if (syn.rx != null) item(key = "net") {
                Tile(tv) {
                    Text("Netzwerk", fontSize = 10.5.sp, color = Hz.muted)
                    BigNumber("↓ ${Fmt.rate(syn.rx)}", Hz.teal, 17)
                    BigNumber("↑ ${Fmt.rate(syn.tx ?: 0)}", Hz.violet, 17)
                }
            }
            syn.sysTemp?.let { t -> item(key = "temp") { KpiTile(tv, "Temperatur", "$t °C", "System", color = if (syn.tempWarn) Hz.warnText else Hz.text, accent = if (syn.tempWarn) Hz.warn else null) } }
            item(key = "dsm") { KpiTile(tv, "DSM", if (syn.dsmUpdate == null) "aktuell" else "Update", syn.dsmUpdate ?: syn.dsm, color = if (syn.dsmUpdate == null) Hz.okText else Hz.accent) }
            syn.containers?.let { cs -> item(key = "cnt") { KpiTile(tv, "Container", "${cs.count { it.running }} / ${cs.size}", "laufen", color = if (cs.all { it.running }) Hz.okText else Hz.text) } }
            if (syn.missing.isNotEmpty()) wide("miss") { Text("Nicht lesbar: " + syn.missing.joinToString(", ") + ". Dem Benutzer in DSM Administratorrechte geben, um das zu sehen.", fontSize = 11.sp, color = Hz.warnText) }
            if (syn.volumes.isNotEmpty()) header("Volumes")
            syn.volumes.forEach { v ->
                item(key = "v" + v.name) {
                    val warn = v.percent >= ch.rolfwalker.hauszentrale.data.Settings.storageWarnPercent
                    Tile(tv, accent = if (!v.healthy || warn) Hz.warn else null) {
                        TileTitle(v.name, if (v.healthy) Hz.ok else Hz.warn, Fmt.pct(v.percent))
                        TileBar(v.percent, if (warn) Hz.warn else Hz.teal)
                        TileLine("${Fmt.bytes(v.used)} / ${Fmt.bytes(v.total)}")
                        if (!v.healthy) TileLine(v.status, Hz.warnText)
                    }
                }
            }
            if (syn.disks.isNotEmpty()) header("Disks")
            syn.disks.forEach { d ->
                item(key = "d" + d.name) {
                    Tile(tv, accent = if (d.healthy) null else Hz.warn) {
                        TileTitle(d.name, if (d.healthy) Hz.ok else Hz.warn)
                        d.temp?.let { BigNumber("$it °C", size = 20) }
                        TileLine(d.status.ifBlank { "normal" }, if (d.healthy) Hz.muted else Hz.warnText)
                    }
                }
            }
            if (syn.backups.isNotEmpty()) header("Hyper Backup")
            syn.backups.forEach { b ->
                item(key = "b" + b.name) {
                    val bad = b.failed || b.stale
                    Tile(tv, accent = if (bad) Hz.warn else null) {
                        TileTitle(b.name, if (bad) Hz.warn else if (b.ok) Hz.ok else Hz.faint)
                        resultDe(b.result)?.let { TileLine(it, if (bad) Hz.warnText else Hz.text) }
                        TileLine((b.at?.let { "zuletzt " + Fmt.dateTime(it) + (b.ageDays?.takeIf { d -> d >= 2 }?.let { d -> " ($d Tage)" } ?: "") } ?: b.time ?: "noch nie"), if (bad) Hz.warnText else Hz.muted)
                        b.nextAt?.let { TileLine("nächstes " + Fmt.dateTime(it), Hz.faint) }
                        b.error?.let { TileLine(it, Hz.warnText, 2) }
                    }
                }
            }
            syn.containers?.let { cs ->
                header("Container (${cs.count { it.running }} von ${cs.size} laufen)")
                if (cs.isEmpty()) wide("nocnt") { Text("Keine Container.", fontSize = 11.sp, color = Hz.muted) }
                cs.forEach { c ->
                    item(key = "c" + c.name) {
                        Tile(tv, minHeight = 52.dp) {
                            TileTitle(c.name, if (c.running) Hz.ok else Hz.faint)
                            TileLine(if (c.running) "läuft" else containerDe(c.status))
                        }
                    }
                }
            }
            header("Verlauf ${ch.rolfwalker.hauszentrale.home.History.DAYS} Tage")
            wide("histVol") { HistoryChart("Belegung der Volumes", "syn.vol.", "%") }
            wide("histTemp") { HistoryChart("Temperaturen", "syn.temp.", "°C") }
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
        val guest = house.guests.firstOrNull { it.key == a.guestKey }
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
