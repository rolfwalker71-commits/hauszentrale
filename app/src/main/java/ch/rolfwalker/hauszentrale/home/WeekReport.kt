package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.data.Settings
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.IsoFields

/**
 * Homelab week report: on Sunday evening (18:00–21:30, once, only while the TV is on) a card over the picture with
 * backups, storage over the week, the highest temperatures and the warnings that came up during the week.
 */
object WeekReport {
    private fun week(d: LocalDate = LocalDate.now()) = "${d.get(IsoFields.WEEK_BASED_YEAR)}-${d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}"

    /** Remembers the warnings of the running week (titles), for the report. */
    fun noteAlerts(ctx: Context, alerts: List<Alert>) {
        if (alerts.isEmpty()) return
        val p = ctx.getSharedPreferences("weekreport", Context.MODE_PRIVATE)
        val key = "alerts_" + week()
        val old = p.getStringSet(key, emptySet()).orEmpty()
        val all = old + alerts.map { it.title }
        if (all.size != old.size) p.edit().putStringSet(key, all.take(40).toSet()).apply()
    }

    /** Title and lines of the report for [h] (also used by a test button in the settings). */
    fun build(ctx: Context, h: House): Pair<String, List<String>> {
        val lines = mutableListOf<String>()
        var issues = 0
        val weekAgo = System.currentTimeMillis() - 7 * 86_400_000L
        h.synology.data?.let { s ->
            s.backups.forEach { b ->
                val bad = b.failed || b.stale
                if (bad) issues++
                lines += "Backup ${b.name}: " + (if (b.failed) "fehlgeschlagen" else if (b.ok) "erfolgreich" else b.result) +
                    (b.at?.let { " (" + it.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM. HH:mm")) + ")" } ?: "")
            }
        }
        h.proxmox.data?.extra?.lastBackupTask?.let { t ->
            val ok = t.status.equals("OK", true)
            if (!ok) issues++
            lines += "Proxmox-Backup: " + (if (ok) "erfolgreich" else (t.status ?: "unbekannt")) + " (" +
                java.time.Instant.ofEpochSecond(t.start).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM. HH:mm")) + ")"
        }
        (History.keys("syn.vol.") + History.keys("pve.vol.")).forEach { k ->
            val s = History.series(k)
            val now = s.lastOrNull() ?: return@forEach
            val then = s.firstOrNull { it.first >= weekAgo } ?: return@forEach
            val d = now.second - then.second
            val name = k.removePrefix("syn.vol.").removePrefix("pve.vol.")
            if (now.second >= Settings.storageWarnPercent) issues++
            lines += "$name: " + "%.0f %%".format(now.second) + (if (Math.abs(d) >= 0.5) " (" + (if (d > 0) "+" else "−") + "%.1f".format(java.util.Locale.forLanguageTag("de-CH"), Math.abs(d)) + " Punkte)" else "") +
                (History.daysToFull(s)?.let { " · voll in ca. $it Tagen" } ?: "")
        }
        History.keys("syn.temp.").mapNotNull { k -> History.series(k).filter { it.first >= weekAgo }.maxByOrNull { it.second }?.let { k.removePrefix("syn.temp.") to it.second } }
            .maxByOrNull { it.second }?.let { (n, t) -> lines += "Höchste Temperatur: ${Math.round(t)} °C (${Math.round(t * 9 / 5 + 32)} °F), $n" }
        val alerts = ctx.getSharedPreferences("weekreport", Context.MODE_PRIVATE).getStringSet("alerts_" + week(), emptySet()).orEmpty()
        lines += if (alerts.isEmpty()) "Keine Warnungen in dieser Woche" else "Warnungen in dieser Woche: ${alerts.size} (" + alerts.take(3).joinToString(", ") + ")"
        val updates = h.proxmox.data?.extra?.updateCount ?: 0
        if (updates > 0) lines += "Proxmox: $updates Updates verfügbar"
        h.synology.data?.dsmUpdate?.let { lines += "Synology: DSM $it verfügbar" }
        val title = if (issues == 0) "Alles in Ordnung" else if (issues == 1) "1 Punkt prüfen" else "$issues Punkte prüfen"
        return title to lines
    }

    /** Called with the monitor: Sunday 18:00–21:30, once a week, only while the screen is on. */
    fun tick(ctx: Context, h: House) {
        if (!Settings.weekReport || !Settings.overlay) return
        val now = LocalTime.now()
        if (LocalDate.now().dayOfWeek != DayOfWeek.SUNDAY || now.isBefore(LocalTime.of(18, 0)) || now.isAfter(LocalTime.of(21, 30))) return
        if (!ch.rolfwalker.hauszentrale.system.Device.isTv(ctx) || !ch.rolfwalker.hauszentrale.system.Device.canDrawOverlays(ctx)) return
        if (ctx.getSystemService(android.os.PowerManager::class.java)?.isInteractive != true) return
        if (!h.synology.configured && !h.proxmox.configured) return
        if (h.synology.configured && h.synology.data == null && h.proxmox.data == null) return
        val p = ctx.getSharedPreferences("weekreport", Context.MODE_PRIVATE)
        if (p.getString("shown", "") == week()) return
        p.edit().putString("shown", week()).apply()
        show(ctx, h)
    }

    fun show(ctx: Context, h: House) {
        val (title, lines) = build(ctx, h)
        ch.rolfwalker.hauszentrale.system.WarningOverlay.weekReport(ctx, title, lines, issues = !title.startsWith("Alles"))
    }
}
