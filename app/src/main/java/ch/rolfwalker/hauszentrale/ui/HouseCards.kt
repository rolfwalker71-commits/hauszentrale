package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.home.House
import ch.rolfwalker.hauszentrale.home.Source
import ch.rolfwalker.hauszentrale.ui.theme.Hz

@Composable
fun ProxmoxCard(house: House, focused: Boolean, modifier: Modifier = Modifier) {
    val p = house.proxmox
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.Dns, "Proxmox", warnings = house.alerts.count { it.source == ch.rolfwalker.hauszentrale.home.Source.PROXMOX })
        val px = p.data
        when {
            !p.configured -> NotSetUp()
            px == null -> Problem(p.error ?: "Wird geladen …")
            else -> {
                val warns = house.alerts.filter { it.source == Source.PROXMOX }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Ring(px.cpu * 100, Hz.blue, Fmt.pct(px.cpu * 100), size = 40.dp, stroke = 4.dp, caption = "CPU", labelSize = 10)
                    Ring(px.memPercent, Hz.violet, Fmt.pct(px.memPercent), size = 40.dp, stroke = 4.dp, caption = "RAM", labelSize = 10)
                    val total = px.guests.size.coerceAtLeast(1)
                    Ring(px.runningCount * 100.0 / total, if (warns.any { it.guestKey != null }) Hz.warn else Hz.ok, "${px.runningCount}/${px.guests.size}", size = 40.dp, stroke = 4.dp, caption = "VMs", labelSize = 10)
                }
                when {
                    p.error != null -> Text("Letzter Stand ${Fmt.time(p.at)} · ${p.error}", fontSize = 10.sp, color = Hz.warnText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    warns.isNotEmpty() -> Text(warns.first().title + if (warns.size > 1) " · +${warns.size - 1}" else "", fontSize = 10.5.sp, color = Hz.warnText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    else -> {
                        val x = px.extra
                        val days = x?.oldestBackupDays(px.guests.map { it.vmid })
                        val stale = days != null && days >= 7
                        val bk = when {
                            stale -> "Backup vor $days Tagen"
                            x?.lastBackupTask != null -> "Backup " + Fmt.ago(x.lastBackupTask!!.start * 1000).orEmpty()
                            days != null -> if (days == 0L) "Backup heute" else "Backup vor $days Tagen"
                            else -> null
                        }
                        val up = x?.updateCount?.takeIf { it > 0 && !stale }?.let { "$it Updates" }
                        Text(listOfNotNull(bk, up).joinToString(" · ").ifBlank { "Alle Dienste laufen" }, fontSize = 10.5.sp, color = if (stale) Hz.warnText else Hz.okText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
fun SynologyCard(house: House, focused: Boolean, modifier: Modifier = Modifier) {
    val p = house.synology
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.Storage, "Synology", warnings = house.alerts.count { it.source == ch.rolfwalker.hauszentrale.home.Source.SYNOLOGY })
        val syn = p.data
        when {
            !p.configured -> NotSetUp()
            syn == null -> Problem(p.error ?: "Wird geladen …")
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                val vol = syn.volumes.maxByOrNull { it.percent }
                if (vol != null) {
                    Ring(vol.percent, if (vol.percent >= 90) Hz.warn else Hz.teal, Fmt.pct(vol.percent), size = 56.dp, stroke = 5.dp, caption = vol.name, labelSize = 14)
                    Spacer(Modifier.width(12.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    val bk = syn.backups
                    when {
                        bk.isEmpty() -> StatusLine(null, if ("Hyper Backup" in syn.missing) "Backup: kein Zugriff" else "Keine Backups")
                        bk.any { it.stale } -> StatusLine(false, bk.mapNotNull { it.ageDays }.min().let { d -> if (d >= 100) "Backup veraltet" else "Backup vor $d Tagen" })
                        bk.any { it.failed } -> StatusLine(false, "Backup fehlgeschlagen")
                        else -> StatusLine(true, "Backup " + (bk.mapNotNull { it.time }.maxOrNull()?.let { shortTime(it) } ?: "ok"))
                    }
                    if (syn.disks.isEmpty()) StatusLine(null, "Disks: kein Zugriff")
                    else StatusLine(syn.disks.all { it.healthy }, "${syn.disks.size} Disks " + if (syn.disks.all { it.healthy }) "gesund" else "prüfen")
                    val cs = syn.containers
                    when {
                        syn.dsmUpdate != null -> StatusLine(null, "DSM-Update da")
                        cs != null && cs.isNotEmpty() -> StatusLine(true, "${cs.count { it.running }}/${cs.size} Container")
                        else -> StatusLine(p.error == null, syn.dsm?.substringBefore("-")?.ifBlank { null } ?: syn.model ?: "DSM")
                    }
                }
            }
        }
    }
}

/** "2026-12-17 03:00:12" → "03:00"; other formats are shown as they come. */
private fun shortTime(s: String) = Regex("(\\d{2}:\\d{2})").find(s)?.value ?: s

@Composable
fun ComingCard(title: String, version: String, text: String, robot: Boolean, modifier: Modifier = Modifier) {
    GlassCard(modifier) {
        CardHeader(if (robot) Icons.Outlined.CleaningServices else Icons.Outlined.Wifi, title, "ab $version")
        Spacer(Modifier.height(2.dp))
        Text(text, fontSize = 10.5.sp, color = Hz.muted)
    }
}

@Composable
private fun NotSetUp() {
    Text("Noch nicht eingerichtet", fontSize = 12.sp, color = Hz.text)
    Text("OK drücken, um die Verbindung in den Einstellungen einzutragen.", fontSize = 10.sp, color = Hz.muted)
}

@Composable
private fun Problem(text: String) = Text(text, fontSize = 11.sp, color = Hz.warnText, maxLines = 3)
