package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.drawText
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Moon
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.cos
import kotlin.math.sin

private val moonLight = Color(0xFFF1EBD6)

/** The moon as seen: lit part on the right while waxing (northern hemisphere), on the left while waning. */
fun DrawScope.drawMoon(c: Offset, r: Float, illum: Double, waxing: Boolean, dark: Color = Color(0xFF2A2F3A)) {
    drawCircle(dark, r, c)
    val side = if (waxing) 1f else -1f
    val e = (r * (2 * illum - 1)).toFloat()
    val p = Path()
    for (i in 0..36) {
        val t = Math.toRadians(i * 5.0)
        val x = c.x + side * r * sin(t).toFloat(); val y = c.y - r * cos(t).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    for (i in 36 downTo 0) {
        val t = Math.toRadians(i * 5.0)
        p.lineTo(c.x - side * e * sin(t).toFloat(), c.y - r * cos(t).toFloat())
    }
    p.close()
    drawPath(p, moonLight)
}

private fun dirName(az: Double) = listOf("N", "NO", "O", "SO", "S", "SW", "W", "NW")[(((az + 22.5) % 360) / 45).toInt()]
private val chNum = java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("de-CH"))
private fun at(i: Instant, f: String) = i.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(f))
private fun eventText(e: Moon.Event): String {
    val d = e.at.atZone(ZoneId.systemDefault()).toLocalDate()
    return Fmt.dayShort(d) + " " + at(e.at, "dd.MM.yyyy HH:mm") + if (e.superMoon) " · Supermond" else ""
}

/** Ticks every minute while shown. */
@Composable
private fun rememberMoonMinute(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = System.currentTimeMillis() } }
    return now
}

/** Moon block on the weather page. */
@Composable
fun MoonBox(modifier: Modifier) {
    val now = rememberMoonMinute()
    val lat = Settings.weatherLat; val lon = Settings.weatherLon
    val t = Instant.ofEpochMilli(now)
    val m = remember(now / 60_000) { Moon.now(t, lat, lon) }
    val today = LocalDate.now()
    val rs = remember(today, lat, lon) { Moon.riseSet(today, lat, lon) }
    val full = remember(now / 3_600_000) { Moon.next(t, true) }
    val new = remember(now / 3_600_000) { Moon.next(t, false) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(84.dp)) {
            drawCircle(Brush.radialGradient(listOf(moonLight.copy(alpha = 0.16f), Color.Transparent)), size.minDimension / 2)
            drawMoon(center, size.minDimension * 0.36f, m.illum, m.waxing)
        }
        Spacer(Modifier.width(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("Mond · " + m.name, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Hz.text)
                Spacer(Modifier.width(10.dp))
                Text("${Math.round(m.illum * 100)} % beleuchtet · ${String.format(java.util.Locale.forLanguageTag("de-CH"), "%.1f", m.age)} Tage alt", fontSize = 12.sp, color = Hz.muted, modifier = Modifier.padding(bottom = 2.dp))
            }
            Text(
                listOf(
                    "Aufgang " + (rs.first?.let { at(it, "HH:mm") } ?: "–"),
                    "Untergang " + (rs.second?.let { at(it, "HH:mm") } ?: "–"),
                    if (m.alt > 0) "jetzt ${Math.round(m.alt)}° hoch im ${dirName(m.az)}" else "jetzt unter dem Horizont",
                ).joinToString(" · "), fontSize = 12.sp, color = Hz.text,
            )
            Text("Vollmond: " + eventText(full), fontSize = 12.sp, color = if (full.superMoon) Hz.accent else Hz.text)
            Text("Neumond: " + eventText(new), fontSize = 12.sp, color = Hz.text)
            Text(
                "Entfernung ${chNum.format(Math.round(m.distanceKm / 100.0) * 100)} km (${chNum.format(Math.round(m.distanceKm / 1.609344 / 100.0) * 100)} mi)",
                fontSize = 11.sp, color = Hz.muted,
            )
        }
    }
}

/** Full or new moon today, for the header; null on other days. */
fun moonToday(): Moon.Event? = Moon.eventOn(LocalDate.now())

/** Start page: the moon as a chip, e.g. "Zunehmend 85 % · Vollmond Sa". */
@Composable
fun MoonLinePill(illum: Double, waxing: Boolean, line: String) {
    Row(
        Modifier.background(Hz.glass, RoundedCornerShape(50)).border(1.dp, moonLight.copy(alpha = 0.35f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(13.dp)) { drawMoon(center, size.minDimension / 2, illum, waxing, Color(0xFF4A5060)) }
        Spacer(Modifier.width(6.dp))
        Text(line, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text, maxLines = 1)
    }
}

@Composable
fun MoonPill(e: Moon.Event) {
    Row(
        Modifier.background(Hz.glass, RoundedCornerShape(50)).border(1.dp, moonLight.copy(alpha = 0.5f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(13.dp)) { drawMoon(center, size.minDimension / 2, if (e.full) 1.0 else 0.0, true, Color(0xFF4A5060)) }
        Spacer(Modifier.width(6.dp))
        Text(
            (if (e.full) "Vollmond" else "Neumond") + " " + at(e.at, "HH:mm") + if (e.superMoon) " · Supermond" else "",
            fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text, maxLines = 1,
        )
    }
}

/**
 * The real moon in the night landscape: phase from the calculation, place from its azimuth and height
 * (the picture shows south-south-east to south, 138,5° to 198,5°); hidden behind the mountains and outside the view.
 */
@Composable
fun SkyMoon(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val skyline = remember { SkyGeo.skyline(ctx) }
    val now = rememberMoonMinute()
    val m = remember(now / 60_000) { Moon.now(Instant.ofEpochMilli(now), Settings.weatherLat, Settings.weatherLon) }
    if (m.alt < -1) return
    // squeezed into at most 15°, so the moon stays well below the header chips
    val shown = if (m.alt <= 8) m.alt else 8 + 7 * (1 - kotlin.math.exp(-(m.alt - 8) / 25))
    val x = ((m.az - SkyGeo.AZ_LEFT) * SkyGeo.PX_PER_DEG).toFloat()
    val y = (SkyGeo.HORIZON - shown * SkyGeo.PX_PER_DEG).toFloat()
    val r = 22f
    if (x < r * 3 || x > SkyGeo.IMG_W - r * 3) return // only when the whole moon (and its glow) is in the picture
    val ridge = skyline?.getOrNull(x.toInt().coerceIn(0, 1919))?.toFloat() ?: SkyGeo.HORIZON
    if (y + r * 0.3f > ridge) return
    // info box below the moon, joined to it by a thin line
    val t = Instant.ofEpochMilli(now)
    val lines = remember(now / 600_000) {
        val today = LocalDate.now()
        val lat = Settings.weatherLat; val lon = Settings.weatherLon
        val nextSet = listOf(today, today.plusDays(1)).firstNotNullOfOrNull { d -> Moon.riseSet(d, lat, lon).second?.takeIf { it > t } }
        val full = Moon.next(t, true)
        listOfNotNull(
            "${m.name} · ${Math.round(m.illum * 100)} %",
            nextSet?.let { "Untergang " + at(it, "HH:mm") },
            "Vollmond " + Fmt.dayShort(full.at.atZone(ZoneId.systemDefault()).toLocalDate()) + " " + at(full.at, "dd.MM.") + if (full.superMoon) " · Supermond" else "",
        )
    }
    val tm = rememberCachedMeasurer()
    val head = androidx.compose.ui.text.TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.92f))
    val sub = androidx.compose.ui.text.TextStyle(fontSize = 9.sp, color = Color.White.copy(alpha = 0.7f))
    Canvas(modifier.fillMaxSize()) {
        val scale = maxOf(size.width / SkyGeo.IMG_W, size.height / SkyGeo.IMG_H)
        val ox = (size.width - SkyGeo.IMG_W * scale) / 2; val oy = (size.height - SkyGeo.IMG_H * scale) / 2
        val c = Offset(ox + x * scale, oy + y * scale)
        val rr = r * scale
        drawCircle(Brush.radialGradient(listOf(moonLight.copy(alpha = (0.05 + 0.18 * m.illum).toFloat()), Color.Transparent), c, rr * 4.5f), rr * 4.5f, c)
        drawMoon(c, rr, m.illum, m.waxing, Color(0xFF1C2230))
        val texts = lines.mapIndexed { i, l -> tm.measure(l, if (i == 0) head else sub) }
        val pad = 8.dp.toPx()
        val bw = texts.maxOf { it.size.width } + 2 * pad
        val bh = texts.sumOf { it.size.height } + 2 * pad
        val top = c.y + rr + 34.dp.toPx()
        val left = (c.x - bw / 2).coerceIn(8.dp.toPx(), size.width - bw - 8.dp.toPx())
        val line = Color.White.copy(alpha = 0.45f)
        drawLine(line, Offset(c.x, c.y + rr + 5.dp.toPx()), Offset(c.x, top), 1.dp.toPx())
        drawCircle(line, 2.dp.toPx(), Offset(c.x, top))
        drawRoundRect(Color(0xCC161B24), Offset(left, top), androidx.compose.ui.geometry.Size(bw, bh), androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()))
        drawRoundRect(line.copy(alpha = 0.3f), Offset(left, top), androidx.compose.ui.geometry.Size(bw, bh), androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        var ty = top + pad
        texts.forEach { drawText(it, topLeft = Offset(left + pad, ty)); ty += it.size.height }
    }
}

/** True while the landscape shows the night picture (for [SkyMoon]). */
fun nightNow(w: ch.rolfwalker.hauszentrale.home.Weather?) = pickMood(w, LocalDateTime.now()) == Mood.NIGHT
