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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.home.History
import ch.rolfwalker.hauszentrale.ui.theme.Hz

private val SERIES = listOf(Color(0xFF5AC8C8), Color(0xFFF2A541), Color(0xFF9B8CF5), Color(0xFF7FC37A), Color(0xFFE86A8A), Color(0xFF7FA7D9))

/**
 * The last 30 days of all values whose key starts with [prefix], one line each, with the newest value and the change.
 * [unit] "%" (0–100, with a «voll in» estimate) or "°C" (also in °F).
 */
@Composable
fun HistoryChart(title: String, prefix: String, unit: String, modifier: Modifier = Modifier) {
    val keys = remember(prefix) { History.keys(prefix) }
    val series = remember(prefix) { keys.map { it.removePrefix(prefix) to History.series(it) }.filter { it.second.size >= 2 } }
    Column(
        modifier.fillMaxWidth().background(Hz.glass, RoundedCornerShape(14.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted)
        if (series.isEmpty()) {
            Text("Der Verlauf wird ab jetzt stündlich aufgezeichnet; Kurven erscheinen nach ein paar Stunden.", fontSize = 11.sp, color = Hz.faint)
            return@Column
        }
        val now = System.currentTimeMillis()
        val t0 = now - History.DAYS * 86_400_000L
        val all = series.flatMap { s -> s.second.map { it.second } }
        val pct = unit == "%"
        val lo = if (pct) 0.0 else (all.min() - 3).coerceAtLeast(0.0)
        val hi = if (pct) 100.0 else all.max() + 3
        Canvas(Modifier.fillMaxWidth().height(90.dp)) {
            fun x(t: Long) = ((t - t0).toFloat() / (now - t0)) * size.width
            fun y(v: Double) = (size.height * (1 - (v - lo) / (hi - lo))).toFloat()
            // weeks
            for (d in 0..History.DAYS step 7) { val xx = x(now - d * 86_400_000L); drawLine(Color(0x14FFFFFF), Offset(xx, 0f), Offset(xx, size.height), 1f) }
            if (pct) drawLine(Color(0x55FF8A7A), Offset(0f, y(ch.rolfwalker.hauszentrale.data.Settings.storageWarnPercent.toDouble())), Offset(size.width, y(ch.rolfwalker.hauszentrale.data.Settings.storageWarnPercent.toDouble())), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            series.forEachIndexed { i, (_, pts) ->
                val c = SERIES[i % SERIES.size]
                for (j in 1 until pts.size) {
                    // a gap of more than 3 hours (box was off) is not bridged
                    if (pts[j].first - pts[j - 1].first > 3 * 3_600_000L) continue
                    drawLine(c, Offset(x(pts[j - 1].first), y(pts[j - 1].second)), Offset(x(pts[j].first), y(pts[j].second)), 2.5f)
                }
            }
        }
        Row { Text("vor ${History.DAYS} Tagen", fontSize = 9.sp, color = Hz.faint, modifier = Modifier.weight(1f)); Text("jetzt", fontSize = 9.sp, color = Hz.faint) }
        series.forEachIndexed { i, (name, pts) ->
            val last = pts.last().second
            val first = pts.first().second
            val days = ((pts.last().first - pts.first().first) / 86_400_000L).coerceAtLeast(0)
            val value = if (pct) Fmt.pct(last) else "${Math.round(last)} °C (${Math.round(last * 9 / 5 + 32)} °F)"
            val change = (last - first).let { d -> if (Math.abs(d) < 0.5) "gleich" else (if (d > 0) "+" else "−") + (if (pct) "%.1f".format(java.util.Locale.forLanguageTag("de-CH"), Math.abs(d)) + " Punkte" else "${Math.round(Math.abs(d))} °C") }
            val full = if (pct && name.contains("CPU").not() && name.contains("RAM").not()) History.daysToFull(pts)?.let { " · voll in ca. $it Tagen" } ?: "" else ""
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(SERIES[i % SERIES.size], CircleShape))
                Spacer(Modifier.width(6.dp))
                Text(name, fontSize = 11.sp, color = Hz.text, modifier = Modifier.weight(1f), maxLines = 1)
                Text("$value · $change in $days T$full", fontSize = 11.sp, color = if (full.isNotEmpty()) Hz.accent else Hz.muted, maxLines = 1)
            }
        }
    }
}
