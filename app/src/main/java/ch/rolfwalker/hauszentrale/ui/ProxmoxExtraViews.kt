package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.runtime.Composable
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.home.ProxmoxStatus
import ch.rolfwalker.hauszentrale.home.PveTask
import ch.rolfwalker.hauszentrale.ui.theme.Hz

/** Backups, updates, disks and failed tasks below the Proxmox tiles. */
internal fun LazyGridScope.proxmoxExtra(px: ProxmoxStatus, tv: Boolean) {
    val x = px.extra
    if (x == null) { header("Backups, Updates, Disks"); wide("xload") { Text("Wird geladen …", fontSize = 11.sp, color = Hz.muted) }; return }
    val now = System.currentTimeMillis() / 1000

    header("Backups")
    x.jobs.forEach { j ->
        item(key = "j" + j.id) {
            Tile(tv) {
                TileTitle("Plan", if (j.enabled) Hz.ok else Hz.faint, if (!j.enabled) "aus" else null)
                TileLine(Fmt.schedule(j.schedule), Hz.text, 2)
                TileLine((if (j.all) "alle Gäste" else "${j.vmids.size} Gäste") + " → ${j.target}")
            }
        }
    }
    if (x.jobs.isEmpty() && "Backup-Jobs" !in x.missing) wide("nojob") {
        Text("Kein automatischer Backup-Plan eingerichtet (Proxmox: Rechenzentrum → Backup). Backups entstehen nur von Hand.", fontSize = 11.sp, color = Hz.warnText)
    }
    x.backupTasks.take(3).forEach { tk -> item(key = "bt" + tk.node + tk.start) { TaskTile(tk, tv, "Backup") } }
    if (x.lastBackup.isNotEmpty() || x.jobs.isNotEmpty()) px.guests.forEach { g ->
        item(key = "lb" + g.id) {
            val last = x.lastBackup[g.vmid]
            val inJob = x.inJob(g.vmid)
            val age = last?.let { (now - it) / 86_400 }
            val c = when { last == null && inJob -> Hz.warn; last == null -> Hz.faint; age!! >= 3 && inJob -> Hz.warn; age >= 7 -> Hz.accent; else -> Hz.ok }
            Tile(tv, accent = if (c == Hz.warn) Hz.warn else null, minHeight = 64.dp) {
                TileTitle(g.name, c, "${g.vmid}")
                TileLine(last?.let { "Backup " + Fmt.ago(it * 1000) + (age!!.takeIf { a -> a >= 2 }?.let { a -> " ($a Tage)" } ?: "") } ?: "kein Backup gefunden", if (c == Hz.warn) Hz.warnText else Hz.muted)
                if (!inJob && x.jobs.isNotEmpty()) TileLine("in keinem Plan", Hz.faint)
            }
        }
    }

    header("Updates")
    if (x.updates.isEmpty()) wide("noupd") { Text(if ("Updates" in x.missing) "Kein Zugriff auf die Paketliste." else "Keine Angaben.", fontSize = 11.sp, color = Hz.muted) }
    x.updates.forEach { (node, list) ->
        val tile: @Composable () -> Unit = {
            Tile(tv, accent = if (list.isEmpty()) null else Hz.accent) {
                TileTitle(node, if (list.isEmpty()) Hz.ok else Hz.accent)
                BigNumber(if (list.isEmpty()) "aktuell" else "${list.size} Updates", if (list.isEmpty()) Hz.okText else Hz.accent, 18)
                if (list.isNotEmpty()) {
                    val pve = list.filter { it.pkg.startsWith("pve-") || it.pkg.startsWith("proxmox-") || it.pkg.startsWith("qemu-server") }
                    TileLine((pve + (list - pve.toSet())).take(8).joinToString(" · ") { it.pkg + (it.to?.let { v -> " $v" } ?: "") } + if (list.size > 8) " · …" else "", lines = 3)
                }
            }
        }
        if (list.isEmpty()) item(key = "u$node") { tile() } else double("u$node") { tile() }
    }

    if (x.disks.isNotEmpty() || x.pools.isNotEmpty()) header("Disks")
    x.pools.forEach { z ->
        item(key = "z" + z.node + z.name) {
            val pct = if (z.total > 0) z.used * 100.0 / z.total else 0.0
            Tile(tv, accent = if (z.healthy) null else Hz.warn) {
                TileTitle("ZFS ${z.name}", if (z.healthy) Hz.ok else Hz.warn, Fmt.pct(pct))
                TileBar(pct, if (z.healthy) Hz.teal else Hz.warn)
                TileLine("${z.health} · ${Fmt.bytes(z.used)} / ${Fmt.bytes(z.total)}")
                TileLine(z.node, Hz.faint)
            }
        }
    }
    x.disks.forEach { d ->
        item(key = "k" + d.node + d.dev) {
            Tile(tv, accent = if (d.healthy) null else Hz.warn) {
                TileTitle(d.model ?: d.dev, if (d.healthy) Hz.ok else Hz.warn)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BigNumber(d.wearout?.let { "$it %" } ?: (d.health ?: "–"), if (d.healthy) Hz.text else Hz.warnText, 20)
                    if (d.wearout != null) Text("  Restlebensdauer", fontSize = 10.sp, color = Hz.muted)
                }
                TileLine("SMART " + (d.health ?: "–") + " · " + Fmt.bytes(d.size), if (d.healthy) Hz.muted else Hz.warnText)
                TileLine("${d.dev} · ${d.node}" + (d.type?.let { " · " + it.uppercase() } ?: ""), Hz.faint)
            }
        }
    }

    header("Fehlgeschlagene Aufgaben (24 h)")
    if (x.failedTasks.isEmpty()) wide("nofail") { Text(if ("Aufgabenprotokoll" in x.missing) "Kein Zugriff auf das Aufgabenprotokoll." else "Keine.", fontSize = 11.sp, color = Hz.muted) }
    x.failedTasks.take(10).forEach { tk -> item(key = "f" + tk.node + tk.start + tk.type) { TaskTile(tk, tv, taskName(tk.type)) } }
    if (x.missing.isNotEmpty()) wide("xmiss") { Text("Nicht lesbar: " + x.missing.joinToString(", ") + ". Dem Token in Proxmox die Rolle PVEAuditor (Sys.Audit, Datastore.Audit) geben.", fontSize = 10.5.sp, color = Hz.warnText) }
    wide("xat") { Text("Stand ${Fmt.ago(x.at)}, wird alle 10 Minuten gelesen.", fontSize = 10.sp, color = Hz.faint) }
}

@Composable
private fun TaskTile(tk: PveTask, tv: Boolean, label: String) {
    val c = when { tk.running -> Hz.accent; tk.ok -> Hz.ok; tk.warnings -> Hz.accent; else -> Hz.warn }
    Tile(tv, accent = if (tk.failed) Hz.warn else null, minHeight = 64.dp) {
        TileTitle(label + (tk.id.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""), c, tk.node)
        TileLine(when { tk.running -> "läuft"; tk.ok -> "OK"; tk.warnings -> "mit Warnungen"; else -> tk.status.orEmpty() }, if (tk.failed) Hz.warnText else Hz.text)
        TileLine(Fmt.ago(tk.start * 1000).orEmpty() + (tk.end?.let { " · " + Fmt.duration(it - tk.start) } ?: " · läuft"))
    }
}

private fun taskName(type: String) = when (type) {
    "vzdump" -> "Backup"; "qmstart" -> "Start"; "qmstop" -> "Stopp"; "qmshutdown" -> "Herunterfahren"; "qmreboot" -> "Neustart"
    "vzstart" -> "Start"; "vzstop" -> "Stopp"; "vzshutdown" -> "Herunterfahren"; "aptupdate" -> "Paketliste"; "qmigrate" -> "Migration"
    "imgdel" -> "Löschen"; "zfspool" -> "ZFS"; "srvreload", "srvrestart" -> "Dienst"; else -> type
}
