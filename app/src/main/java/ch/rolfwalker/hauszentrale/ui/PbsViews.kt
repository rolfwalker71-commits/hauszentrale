package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.History
import ch.rolfwalker.hauszentrale.home.House
import ch.rolfwalker.hauszentrale.home.Pbs
import ch.rolfwalker.hauszentrale.home.PveTask
import ch.rolfwalker.hauszentrale.home.ServerState
import ch.rolfwalker.hauszentrale.ui.theme.Hz

/** One button per server above the tiles, only with more than one; a warning sign on those that cannot be reached. */
@Composable
internal fun ServerTabs(house: House, selected: String, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        house.servers.forEach { st ->
            ActionButton(st.server.name, { onPick(st.server.id) }, primary = st.server.id == selected, icon = if (st.error != null) Icons.Outlined.WarningAmber else null)
        }
    }
}

/** Everything of one Backup Server: datastores, last jobs, backups per guest, updates. */
@Composable
internal fun PbsGrid(st: ServerState, tv: Boolean) {
    val b = st.pbs.data ?: return
    val now = System.currentTimeMillis() / 1000
    val pre = History.prefix(st.server)
    TileGrid(tv) {
        header("Datenspeicher")
        if (b.stores.isEmpty()) wide("nostore") { Text("Keine sichtbar. Dem Token im Backup Server die Rolle «Audit» auf dem Pfad «/» geben.", fontSize = 11.sp, color = Hz.warnText) }
        b.stores.forEach { d ->
            item(key = "d" + d.name) {
                val warn = d.error != null || d.percent >= Settings.storageWarnPercent
                Tile(tv, accent = if (warn) Hz.warn else null) {
                    TileTitle(d.name, if (warn) Hz.warn else if (d.mounted) Hz.ok else Hz.faint, if (d.total > 0) Fmt.pct(d.percent) else null)
                    if (d.total > 0) { TileBar(d.percent, if (warn) Hz.warn else Hz.teal); TileLine("${Fmt.bytes(d.used)} / ${Fmt.bytes(d.total)}") }
                    val days = d.fullAt?.let { (it - now) / 86_400 }?.takeIf { it <= 3650 }
                    TileLine(d.error ?: if (!d.mounted) "nicht eingehängt" else days?.let { "voll in ca. $it Tagen" } ?: "", if (d.error != null) Hz.warnText else Hz.faint, 2)
                }
            }
        }
        header("Übersicht")
        b.node?.let { n ->
            item(key = "node") {
                Tile(tv) {
                    TileTitle(st.server.name, Hz.ok, b.version)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Ring(n.cpu * 100, Hz.blue, Fmt.pct(n.cpu * 100), size = 40.dp, stroke = 4.dp, caption = "CPU", labelSize = 10)
                        val m = if (n.maxMem > 0) n.mem * 100.0 / n.maxMem else 0.0
                        Ring(m, Hz.violet, Fmt.pct(m), size = 40.dp, stroke = 4.dp, caption = "RAM", labelSize = 10)
                    }
                    TileLine("läuft seit ${Fmt.uptime(n.uptime)}")
                }
            }
        }
        val x = b.extra
        if (x == null) { wide("xload") { Text("Backups und Aufgaben werden geladen …", fontSize = 11.sp, color = Hz.muted) }; return@TileGrid }
        item(key = "kpiGroups") { KpiTile(tv, "Gesichert", "${x.groups.size}", "VMs, Container und Geräte") }
        item(key = "kpiFail") { KpiTile(tv, "Fehlgeschlagen", "${x.broken.size}", "Aufgaben", color = if (x.broken.isEmpty()) Hz.okText else Hz.warnText, accent = if (x.broken.isEmpty()) null else Hz.warn) }
        x.updates?.let { u -> item(key = "kpiUpd") { KpiTile(tv, "Updates", if (u.isEmpty()) "aktuell" else "${u.size}", if (u.isEmpty()) null else "Pakete verfügbar", color = if (u.isEmpty()) Hz.okText else Hz.accent) } }

        val jobs = (x.broken + listOfNotNull(x.lastOf("backup"), x.lastOf("verificationjob") ?: x.lastOf("verify"), x.lastOf("garbage_collection"), x.lastOf("prunejob") ?: x.lastOf("prune"), x.lastOf("syncjob") ?: x.lastOf("sync"))).distinct()
        header("Letzte Aufgaben")
        if (jobs.isEmpty()) wide("nojobs") { Text("Keine in den letzten ${Pbs.TASK_DAYS} Tagen.", fontSize = 11.sp, color = Hz.muted) }
        jobs.forEachIndexed { i, t -> item(key = "t$i${t.type}${t.start}") { JobTile(t, tv) } }

        header("Backups")
        if (x.groups.isEmpty()) wide("nogroups") { Text("Noch keine Backups gefunden.", fontSize = 11.sp, color = Hz.muted) }
        x.groups.forEach { g ->
            item(key = "g${g.store}/${g.ns}/${g.type}/${g.id}") {
                val age = (now - g.last) / 86_400
                Tile(tv, minHeight = 64.dp) {
                    val kind = when (g.type) { "vm" -> "VM"; "ct" -> "Container"; else -> "Gerät" }
                    TileTitle(g.comment ?: "$kind ${g.id}", if (age >= 7) Hz.accent else Hz.ok, if (g.comment != null) g.id else null)
                    TileLine("Backup " + Fmt.ago(g.last * 1000).orEmpty() + if (age >= 2) " ($age Tage)" else "", if (age >= 7) Hz.accent else Hz.muted)
                    TileLine("${g.count} Stände · ${g.store}" + if (g.ns.isEmpty()) "" else "/${g.ns}", Hz.faint)
                }
            }
        }
        if (x.missing.isNotEmpty()) wide("miss") { Text("Nicht lesbar: " + x.missing.joinToString(", ") + ". Dem Token im Backup Server die Rolle «Audit» auf dem Pfad «/» geben.", fontSize = 10.5.sp, color = Hz.warnText) }
        header("Verlauf ${History.DAYS} Tage")
        wide("histVol") { HistoryChart("Belegung der Datenspeicher", pre + "vol.", "%") }
        wide("histLoad") { HistoryChart("Auslastung CPU und RAM", pre + "load.", "%") }
        wide("xat") { Text("Backups und Aufgaben: Stand ${Fmt.ago(x.at)}, werden alle 10 Minuten gelesen.", fontSize = 10.sp, color = Hz.faint) }
    }
}

@Composable
private fun JobTile(t: PveTask, tv: Boolean) {
    Tile(tv, accent = if (t.failed) Hz.warn else null, minHeight = 64.dp) {
        TileTitle(Pbs.taskName(t.type), when { t.failed -> Hz.warn; t.warnings -> Hz.accent; else -> Hz.ok })
        TileLine(when { t.ok -> "OK"; t.warnings -> "mit Warnungen"; else -> t.status.orEmpty() }, if (t.failed) Hz.warnText else Hz.text, 2)
        TileLine(Fmt.ago(t.start * 1000).orEmpty() + (t.end?.let { " · " + Fmt.duration(it - t.start) } ?: ""))
        if (t.id.isNotBlank()) TileLine(t.id, Hz.faint)
    }
}
