package ch.rolfwalker.hauszentrale.ui

import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

object Fmt {
    private val ch = Locale.forLanguageTag("de-CH")
    private val days = listOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")
    private val short = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")

    fun date(d: LocalDate) = "${days[d.dayOfWeek.value - 1]}, ${d.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}"
    fun dayShort(d: LocalDate) = if (d == LocalDate.now()) "Heute" else short[d.dayOfWeek.value - 1]
    fun time(t: LocalDateTime?) = t?.format(DateTimeFormatter.ofPattern("HH:mm")) ?: "–"
    fun dateTime(t: LocalDateTime) = t.format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
    fun deg(v: Double) = "${Math.round(v)}°".replace("-", "−")
    fun pct(v: Double) = "${Math.round(v)} %"

    fun bytes(b: Long): String {
        val units = listOf("B", "KB", "MB", "GB", "TB", "PB")
        var v = b.toDouble(); var i = 0
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        val nf = NumberFormat.getNumberInstance(ch).apply { maximumFractionDigits = if (v < 10) 1 else 0 }
        return "${nf.format(v)} ${units[i]}"
    }

    fun ago(millis: Long?): String? {
        millis ?: return null
        val t = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), java.time.ZoneId.systemDefault())
        val today = LocalDate.now()
        return when (t.toLocalDate()) {
            today -> "heute ${time(t)}"
            today.minusDays(1) -> "gestern ${time(t)}"
            else -> "am ${t.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}"
        }
    }

    /** Bytes per second → "12,4 Mbit/s". */
    fun rate(bytesPerSecond: Long): String {
        val mbit = bytesPerSecond * 8 / 1_000_000.0
        val nf = NumberFormat.getNumberInstance(ch).apply { maximumFractionDigits = if (mbit < 10) 1 else 0 }
        return if (mbit < 0.1) "${NumberFormat.getNumberInstance(ch).apply { maximumFractionDigits = 0 }.format(bytesPerSecond * 8 / 1000.0)} kbit/s" else "${nf.format(mbit)} Mbit/s"
    }

    /** Bytes per second → Mbit/s as a bare number. */
    fun mbit(bytesPerSecond: Long): String =
        NumberFormat.getNumberInstance(ch).apply { maximumFractionDigits = 1; minimumFractionDigits = 1 }.format(bytesPerSecond * 8 / 1_000_000.0)

    fun duration(s: Long): String = when {
        s < 60 -> "$s s"
        s < 3600 -> "${s / 60} min"
        else -> "${s / 3600} h ${s % 3600 / 60} min"
    }

    /** Proxmox calendar event ("02:00", "sun 01:30", "mon..fri 21:00", "*-*-1 03:00") → German text. */
    fun schedule(s: String): String {
        if (s.isBlank()) return "–"
        val day = mapOf("mon" to "Mo", "tue" to "Di", "wed" to "Mi", "thu" to "Do", "fri" to "Fr", "sat" to "Sa", "sun" to "So")
        val parts = s.trim().split(Regex("\\s+"))
        val time = parts.lastOrNull { Regex("^\\d{1,2}:\\d{2}$").matches(it) }
        val rest = parts.filter { it != time }
        val days = rest.joinToString(" ") { p -> day.entries.fold(p.replace("..", "–")) { acc, (k, v) -> acc.replace(k, v) } }
        val t = time?.let { val (h, m) = it.split(':'); "%02d:%s".format(h.toInt(), m) }
        return when {
            rest.isEmpty() && t != null -> "täglich $t"
            t != null -> "$days $t"
            else -> s
        }
    }

    fun uptime(s: Long): String = when {
        s <= 0 -> "–"
        s < 3600 -> "${s / 60} min"
        s < 86400 -> "${s / 3600} h"
        else -> "${s / 86400} Tage"
    }

    private val chNum = java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("de-CH"))
    /** 10’970 m (36’000 ft); feet rounded to hundreds like on the radio. */
    fun altitude(m: Double) = "${chNum.format(Math.round(m / 10.0) * 10)} m (${chNum.format(Math.round(m / 0.3048 / 100.0) * 100)} ft)"
    /** 3,4 km (2,1 mi) */
    fun km(v: Double): String {
        val f = java.text.NumberFormat.getNumberInstance(java.util.Locale.forLanguageTag("de-CH")).apply { maximumFractionDigits = 1; minimumFractionDigits = if (v < 10) 1 else 0 }
        if (v >= 10) f.maximumFractionDigits = 0
        return "${f.format(v)} km (${f.format(v / 1.609344)} mi)"
    }
    /** 45 → "45 min", 75 → "1 h 15 min". */
    fun minutes(m: Int) = if (m < 60) "$m min" else "${m / 60} h" + (if (m % 60 != 0) " ${m % 60} min" else "")
    fun clock(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
    fun dayClock(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM. HH:mm"))
    fun speed(kmh: Double) = "${chNum.format(Math.round(kmh))} km/h (${chNum.format(Math.round(kmh / 1.609344))} mph)"
}
