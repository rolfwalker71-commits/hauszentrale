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

    fun uptime(s: Long): String = when {
        s <= 0 -> "–"
        s < 3600 -> "${s / 60} min"
        s < 86400 -> "${s / 3600} h"
        else -> "${s / 86400} Tage"
    }
}
