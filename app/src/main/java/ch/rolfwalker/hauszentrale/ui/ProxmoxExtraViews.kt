package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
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

/** Backups, updates, disks and failed tasks below the Proxmox lists. */
internal fun LazyListScope.proxmoxExtra(px: ProxmoxStatus, tv: Boolean) {
    val x = px.extra
    if (x == null) { item { SectionTitle("Backups, Updates, Disks") }; item { Text("Wird geladen …", fontSize = 11.sp, color = Hz.muted) }; return }
    val now = System.currentTimeMillis() / 1000

    item { SectionTitle("Backups") }
    if (x.jobs.isNotEmpty()) items(x.jobs, key = { "j" + it.id }) { j ->
        InfoRow(tv) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(if (j.enabled) Hz.ok else Hz.faint); Spacer(Modifier.width(8.dp))
                Text("Plan: " + Fmt.schedule(j.schedule), fontSize = 12.sp, color = Hz.text, modifier = Modifier.weight(1f))
                Text((if (j.all) "alle Gäste" else "${j.vmids.size} Gäste") + " → ${j.target}" + if (!j.enabled) " · aus" else "", fontSize = 11.sp, color = Hz.muted)
            }
        }
    }
    if (x.jobs.isEmpty() && "Backup-Jobs" !in x.missing) item {
        Text("Kein automatischer Backup-Plan eingerichtet (Proxmox: Rechenzentrum → Backup). Backups entstehen nur von Hand.", fontSize = 11.sp, color = Hz.warnText)
    }
    x.backupTasks.take(3).forEach { tk -> item(key = "bt" + tk.node + tk.start) { TaskRow(tk, tv, "Backup") } }
    if (x.lastBackup.isNotEmpty() || x.jobs.isNotEmpty()) items(px.guests, key = { "lb" + it.id }) { g ->
        val last = x.lastBackup[g.vmid]
        val inJob = x.inJob(g.vmid)
        val age = last?.let { (now - it) / 86_400 }
        InfoRow(tv) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(when { last == null && inJob -> Hz.warn; last == null -> Hz.faint; age!! >= 3 && inJob -> Hz.warn; age >= 7 -> Hz.accent; else -> Hz.ok })
                Spacer(Modifier.width(8.dp))
                Text("${g.vmid}  ${g.name}", fontSize = 12.sp, color = Hz.text, modifier = Modifier.weight(1f))
                Text(
                    (last?.let { "letztes Backup " + Fmt.ago(it * 1000) + (age!!.takeIf { a -> a >= 2 }?.let { a -> " ($a Tage)" } ?: "") } ?: "kein Backup gefunden") + if (!inJob && x.jobs.isNotEmpty()) " · in keinem Plan" else "",
                    fontSize = 11.sp, color = Hz.muted,
                )
            }
        }
    }

    item { SectionTitle("Updates") }
    if (x.updates.isEmpty()) item { Text(if ("Updates" in x.missing) "Kein Zugriff auf die Paketliste." else "Keine Angaben.", fontSize = 11.sp, color = Hz.muted) }
    x.updates.forEach { (node, list) ->
        item(key = "u$node") {
            InfoRow(tv) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(if (list.isEmpty()) Hz.ok else Hz.accent); Spacer(Modifier.width(8.dp))
                    Text(node, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.weight(1f))
                    Text(if (list.isEmpty()) "aktuell" else "${list.size} Updates verfügbar", fontSize = 11.sp, color = if (list.isEmpty()) Hz.okText else Hz.accent)
                }
                if (list.isNotEmpty()) {
                    val pve = list.filter { it.pkg.startsWith("pve-") || it.pkg.startsWith("proxmox-") || it.pkg.startsWith("qemu-server") }
                    Text(
                        (pve + (list - pve.toSet())).take(8).joinToString(" · ") { it.pkg + (it.to?.let { v -> " $v" } ?: "") } + if (list.size > 8) " · …" else "",
                        fontSize = 10.5.sp, color = Hz.muted, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }

    if (x.disks.isNotEmpty() || x.pools.isNotEmpty()) item { SectionTitle("Disks") }
    items(x.pools, key = { "z" + it.node + it.name }) { z ->
        InfoRow(tv) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(if (z.healthy) Hz.ok else Hz.warn); Spacer(Modifier.width(8.dp))
                Text("ZFS ${z.name} · ${z.node}", fontSize = 12.sp, color = Hz.text, modifier = Modifier.weight(1f))
                Text("${z.health} · ${Fmt.bytes(z.used)} / ${Fmt.bytes(z.total)}", fontSize = 11.sp, color = Hz.muted)
            }
        }
    }
    items(x.disks, key = { "k" + it.node + it.dev }) { d ->
        InfoRow(tv) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(if (d.healthy) Hz.ok else Hz.warn); Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.model ?: d.dev, fontSize = 12.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${d.dev} · ${d.node}" + (d.type?.let { " · " + it.uppercase() } ?: ""), fontSize = 10.5.sp, color = Hz.muted)
                }
                Text(
                    listOfNotNull("SMART " + (d.health ?: "–"), d.wearout?.let { "Restlebensdauer $it %" }, Fmt.bytes(d.size)).joinToString(" · "),
                    fontSize = 11.sp, color = if (d.healthy) Hz.muted else Hz.warnText,
                )
            }
        }
    }

    item { SectionTitle("Fehlgeschlagene Aufgaben (24 h)") }
    if (x.failedTasks.isEmpty()) item { Text(if ("Aufgabenprotokoll" in x.missing) "Kein Zugriff auf das Aufgabenprotokoll." else "Keine.", fontSize = 11.sp, color = Hz.muted) }
    x.failedTasks.take(10).forEach { tk -> item(key = "f" + tk.node + tk.start + tk.type) { TaskRow(tk, tv, taskName(tk.type)) } }
    if (x.missing.isNotEmpty()) item { Text("Nicht lesbar: " + x.missing.joinToString(", ") + ". Dem Token in Proxmox die Rolle PVEAuditor (Sys.Audit, Datastore.Audit) geben.", fontSize = 10.5.sp, color = Hz.warnText) }
    item { Text("Stand ${Fmt.ago(x.at)}, wird alle 10 Minuten gelesen.", fontSize = 10.sp, color = Hz.faint) }
}

@androidx.compose.runtime.Composable
private fun TaskRow(tk: PveTask, tv: Boolean, label: String) {
    InfoRow(tv) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(when { tk.running -> Hz.accent; tk.ok -> Hz.ok; tk.warnings -> Hz.accent; else -> Hz.warn }); Spacer(Modifier.width(8.dp))
            Text("$label" + (tk.id.takeIf { it.isNotBlank() }?.let { " $it" } ?: "") + " · ${tk.node}", fontSize = 12.sp, color = Hz.text, modifier = Modifier.weight(1f))
            Text(
                Fmt.ago(tk.start * 1000).orEmpty() + (tk.end?.let { " · " + Fmt.duration(it - tk.start) } ?: " · läuft") +
                    " · " + when { tk.running -> "…"; tk.ok -> "OK"; tk.warnings -> "mit Warnungen"; else -> tk.status.orEmpty() },
                fontSize = 11.sp, color = if (tk.failed) Hz.warnText else Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}


private fun taskName(type: String) = when (type) {
    "vzdump" -> "Backup"; "qmstart" -> "Start"; "qmstop" -> "Stopp"; "qmshutdown" -> "Herunterfahren"; "qmreboot" -> "Neustart"
    "vzstart" -> "Start"; "vzstop" -> "Stopp"; "vzshutdown" -> "Herunterfahren"; "aptupdate" -> "Paketliste"; "qmigrate" -> "Migration"
    "imgdel" -> "Löschen"; "zfspool" -> "ZFS"; "srvreload", "srvrestart" -> "Dienst"; else -> type
}
