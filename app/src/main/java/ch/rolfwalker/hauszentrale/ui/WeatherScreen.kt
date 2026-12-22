package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Foehn
import ch.rolfwalker.hauszentrale.home.House
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.home.Weather
import ch.rolfwalker.hauszentrale.home.Travel
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ch = Locale.forLanguageTag("de-CH")
private fun n(v: Double, digits: Int = 0) = NumberFormat.getNumberInstance(ch).apply { maximumFractionDigits = digits; minimumFractionDigits = digits }.format(v)
private fun hpa(v: Double) = (if (v > 0) "+" else if (v < 0) "−" else "") + n(kotlin.math.abs(v), 1) + " hPa"
fun foehnColor(level: Int) = when (level) { 3 -> Hz.warn; 2 -> Hz.accent; 1 -> Color(0xFFE8C16A); else -> Hz.muted }

@Composable
fun WeatherScreen(house: House, tv: Boolean, onBack: () -> Unit) {
    val w = house.weather
    LaunchedEffect(Unit) { HouseMonitor.refreshNow(weatherToo = true) }
    Page("Wetter " + Settings.weatherName, onBack, tv) {
        if (w == null) { Text("Wird geladen …", fontSize = 13.sp, color = Hz.muted); return@Page }
        // room around the blocks, so the orange focus ring is never cut off
        Column(Modifier.verticalScroll(rememberScrollState()).padding(6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val box = Modifier.background(Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(14.dp)
            val travel by Travel.state.collectAsStateWithLifecycle()
            // on the TV every block is a focus stop, so ▼ walks through the page in order and the next 24 hours are not skipped
            val stop = @Composable { content: @Composable () -> Unit ->
                if (tv) Focusable({}, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), focusScale = 1.01f) { content() } else content()
            }
            stop {
                if (tv) Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NowBox(w, Modifier.weight(1f).fillMaxHeight().then(box)); FoehnBox(w.foehn, Modifier.weight(1f).fillMaxHeight().then(box))
                }
                else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { NowBox(w, box.fillMaxWidth()); FoehnBox(w.foehn, box.fillMaxWidth()) }
            }
            w.snow?.let { s -> stop { SnowBox(s, box.fillMaxWidth()) } }
            stop { HoursBox(w, box.fillMaxWidth(), if (tv) 12 else 8) }
            stop { MoonBox(box.fillMaxWidth()) }
            stop { RadarBox(tv, box.fillMaxWidth()) }
            Text("Nächste Tage", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted)
            TileRows(tv, w.days.map { d ->
                1 to @Composable {
                    Tile(tv) {
                        Text(Fmt.dayShort(d.date) + " " + d.date.format(DateTimeFormatter.ofPattern("dd.MM.")), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(skyIcon(d.sky), null, tint = skyTint(d.sky), modifier = Modifier.size(30.dp))
                            Spacer(Modifier.width(9.dp))
                            BigNumber(Fmt.deg(d.max), size = 22)
                            Text(" / " + Fmt.deg(d.min), fontSize = 13.sp, color = Hz.muted)
                        }
                        TileLine(d.text, Hz.text)
                        TileLine(listOfNotNull(
                            d.rainChance?.let { "Regen $it %" + (d.rainSum?.takeIf { s -> s >= 0.1 }?.let { s -> " · ${n(s, 1)} mm" } ?: "") },
                            d.gustMax?.let { "Böen ${Math.round(it)} km/h" },
                        ).joinToString(" · "), lines = 2)
                        d.uvMax?.let { TileLine("UV ${n(it)}", Hz.faint) }
                    }
                }
            })
            MountainSection(tv)
            // warnings (storm, avalanches …) at the end of the page, not on top
            if (travel.warnings.any { it.level >= 2 }) stop { WarningsBox(travel, box.fillMaxWidth()) }
            Text("Daten: Open-Meteo. Föhn aus dem Druckunterschied Lugano–Zürich (ab 4 hPa möglich, ab 6 hPa Föhn, ab 10 hPa stark). Mond auf der Box berechnet.", fontSize = 10.sp, color = Hz.faint)
        }
    }
}

@Composable
private fun NowBox(w: Weather, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(skyIcon(w.sky), null, tint = skyTint(w.sky), modifier = Modifier.size(40.dp))
        Spacer(Modifier.width(10.dp))
        Text(Fmt.deg(w.temp), fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 40.sp, color = Hz.text)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(w.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
            Text("gefühlt ${Fmt.deg(w.feels)}", fontSize = 11.sp, color = Hz.muted)
        }
    }
    val today = w.days.firstOrNull()
    Text(
        listOfNotNull(
            "Wind ${Math.round(w.wind)} km/h ${w.windDir}" + (w.gust?.let { " · Böen ${Math.round(it)} km/h" } ?: ""),
            w.humidity?.let { "Feuchte $it %" },
        ).joinToString(" · "), fontSize = 12.sp, color = Hz.text,
    )
    Text(
        listOfNotNull(
            w.pressure?.let { "Luftdruck ${n(it)} hPa" },
            w.hours.firstOrNull()?.snowLine?.let { "Schneefallgrenze ca. ${n(Math.round(it / 100.0) * 100.0)} m" },
        ).joinToString(" · "), fontSize = 12.sp, color = Hz.text,
    )
    Text(
        listOfNotNull("Sonne ${Fmt.time(w.sunrise)} – ${Fmt.time(w.sunset)}", today?.uvMax?.let { "UV-Index ${n(it)}" }).joinToString(" · "),
        fontSize = 12.sp, color = Hz.muted,
    )
}

/** Snow line for today and the next two days, new snow at Eggberge and on the Bristen. */
@Composable
private fun SnowBox(s: ch.rolfwalker.hauszentrale.home.Snow, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
    Text("Schnee in den Bergen", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted)
    fun m(v: Double) = n(Math.round(v / 100.0) * 100.0) + " m"
    fun cm(v: Double) = if (v < 0.5) "–" else "${Math.round(v)} cm (${Math.round(v / 2.54)} in)"
    if (s.lineDays.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        s.lineDays.forEach { (d, l, wet) ->
            Column {
                Text(Fmt.dayShort(d), fontSize = 11.sp, color = Hz.muted)
                Text(m(l), fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = if (wet) Color(0xFFCFE3FF) else Hz.text)
                Text(if (wet) "bei Niederschlag" else "trocken", fontSize = 10.sp, color = Hz.faint)
            }
        }
    }
    s.spots.forEach { p ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${p.name} ${n(p.elev.toDouble())} m", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.width(150.dp))
            Text("letzte 24 h ${cm(p.past24)} · nächste 24 h ${cm(p.next24)} · 48 h ${cm(p.next48)}", fontSize = 12.sp, color = if (p.next24 >= 10) Color(0xFFCFE3FF) else Hz.muted)
        }
    }
    Text("Schneefallgrenze etwa 300 m unter der Nullgradgrenze. Neuschnee aus der Vorhersage von Open-Meteo für die Höhe des Orts.", fontSize = 10.sp, color = Hz.faint)
}

@Composable
private fun FoehnBox(f: Foehn?, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text("Föhn", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted)
    if (f == null) { Text("Keine Daten.", fontSize = 12.sp, color = Hz.faint); return@Column }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(foehnColor(f.level), 9.dp); Spacer(Modifier.width(8.dp))
        Text(Foehn.text(f.level), fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Hz.text)
        Spacer(Modifier.weight(1f))
        Text(hpa(f.now), fontSize = 13.sp, color = foehnColor(f.level))
    }
    val peak = f.peak
    val next = f.hours.firstOrNull { Foehn.level(it.second) >= 1 }
    Text(
        when {
            f.level >= 1 && peak != null -> "Höhepunkt ${Fmt.dayShort(peak.first.toLocalDate())} ${Fmt.time(peak.first)} mit ${hpa(peak.second)}"
            next != null -> "Föhn ab ${Fmt.dayShort(next.first.toLocalDate())} ${Fmt.time(next.first)} erwartet"
            else -> "In den nächsten 48 Stunden kein Föhn erwartet"
        }, fontSize = 11.sp, color = Hz.muted,
    )
    // pressure difference from 24 h ago to 48 h ahead, dashed line at 4 hPa; thin white line: gusts at home
    val series = f.past + f.hours
    val vals = series.map { it.second }
    if (vals.size > 2) {
        val t0 = series.first().first; val t1 = series.last().first
        val span = java.time.Duration.between(t0, t1).toMinutes().toFloat().coerceAtLeast(1f)
        fun xFrac(t: java.time.LocalDateTime) = java.time.Duration.between(t0, t).toMinutes() / span
        val nowX = xFrac(java.time.LocalDateTime.now()).coerceIn(0f, 1f)
        val gusts = f.gusts.filter { !it.first.isBefore(t0) && !it.first.isAfter(t1) }
        val gMax = maxOf(60.0, gusts.maxOfOrNull { it.second } ?: 0.0)
        Canvas(Modifier.fillMaxWidth().height(64.dp).padding(top = 4.dp)) {
            val lo = minOf(vals.min(), -2.0); val hi = maxOf(vals.max(), 8.0)
            fun y(v: Double) = (size.height * (1 - (v - lo) / (hi - lo))).toFloat()
            fun x(t: java.time.LocalDateTime) = xFrac(t) * size.width
            // the past slightly shaded
            drawRect(Color(0x10FFFFFF), Offset.Zero, androidx.compose.ui.geometry.Size(nowX * size.width, size.height))
            drawLine(Color(0x33FFFFFF), Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1f)
            drawLine(Color(0x88E8C16A), Offset(0f, y(4.0)), Offset(size.width, y(4.0)), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            for (i in 1 until gusts.size) {
                fun gy(v: Double) = (size.height * (1 - v / gMax)).toFloat()
                drawLine(Color(0x99FFFFFF), Offset(x(gusts[i - 1].first), gy(gusts[i - 1].second)), Offset(x(gusts[i].first), gy(gusts[i].second)), 1.5f)
            }
            for (i in 1 until series.size) {
                val v = vals[i]
                drawLine(foehnColor(Foehn.level(v)).takeIf { Foehn.level(v) > 0 } ?: Color(0xFF7FA7D9), Offset(x(series[i - 1].first), y(vals[i - 1])), Offset(x(series[i].first), y(v)), 3f)
            }
            drawLine(Hz.text.copy(alpha = 0.7f), Offset(nowX * size.width, 0f), Offset(nowX * size.width, size.height), 1.5f)
        }
        Row {
            Text("−24 h", fontSize = 9.sp, color = Hz.faint, modifier = Modifier.weight(1f))
            Text("jetzt", fontSize = 9.sp, color = Hz.faint, modifier = Modifier.weight(1f))
            Text("+24 h", fontSize = 9.sp, color = Hz.faint, modifier = Modifier.weight(1f))
            Text("+48 h", fontSize = 9.sp, color = Hz.faint)
        }
        val gNow = f.gusts.lastOrNull { !it.first.isAfter(java.time.LocalDateTime.now()) }?.second
        Text(
            "Farbig: Druckunterschied Lugano − Zürich · weiss: Böen ${Settings.weatherName}" + (gNow?.let { " (jetzt ${Math.round(it)} km/h, ${Math.round(it / 1.609)} mph)" } ?: ""),
            fontSize = 9.sp, color = Hz.faint,
        )
    }
}

@Composable
private fun HoursBox(w: Weather, modifier: Modifier, count: Int) = Column(modifier) {
    Text("Nächste 24 Stunden", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted, modifier = Modifier.padding(bottom = 6.dp))
    val all = w.hours.take(24)
    if (all.size < 2) return@Column
    val step = (24 / count).coerceAtLeast(1)
    val hrs = all.filterIndexed { i, _ -> i % step == 0 }.take(count)
    val cols = hrs.size
    Row {
        hrs.forEach { h ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(Fmt.time(h.time), fontSize = 10.sp, color = Hz.muted)
                Icon(skyIcon(h.sky), null, tint = skyTint(h.sky), modifier = Modifier.size(18.dp))
            }
        }
    }
    // hour j sits where its column would be, so the curve lines up with the times above
    fun xOf(j: Float, width: Float) = (j / step + 0.5f) / cols * width
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val lo = all.minOf { it.temp }; val hi = all.maxOf { it.temp }
    val span = (hi - lo).coerceAtLeast(4.0)
    Canvas(Modifier.fillMaxWidth().height(84.dp).padding(top = 4.dp)) {
        val top = 20.dp.toPx(); val bottom = size.height - 6.dp.toPx()
        fun y(t: Double) = (bottom - (t - lo) / span * (bottom - top)).toFloat()
        val pts = all.mapIndexed { j, h -> Offset(xOf(j.toFloat(), size.width), y(h.temp)) }
        val line = androidx.compose.ui.graphics.Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (k in 1 until pts.size) {
                val p0 = pts[k - 1]; val p1 = pts[k]; val mx = (p0.x + p1.x) / 2
                cubicTo(mx, p0.y, mx, p1.y, p1.x, p1.y)
            }
        }
        val fill = androidx.compose.ui.graphics.Path().apply { addPath(line); lineTo(pts.last().x, size.height); lineTo(pts[0].x, size.height); close() }
        drawPath(fill, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Hz.accent.copy(alpha = 0.35f), Color.Transparent), startY = top, endY = size.height))
        // zero line when it freezes in the next day
        if (lo < 0 && hi > 0) drawLine(Color(0x667FA7D9), Offset(pts[0].x, y(0.0)), Offset(pts.last().x, y(0.0)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        drawPath(line, Hz.accent, style = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
        all.forEachIndexed { j, h ->
            if (j % step != 0 || j / step >= cols) return@forEachIndexed
            val p = pts[j]
            drawCircle(Color(0xFF12161D), 4.dp.toPx(), p); drawCircle(Hz.accent, 3.dp.toPx(), p)
            val tl = measurer.measure(Fmt.deg(h.temp), androidx.compose.ui.text.TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text))
            drawText(tl, topLeft = Offset(p.x - tl.size.width / 2f, p.y - tl.size.height - 4.dp.toPx()))
        }
    }
    // rain: bar height = risk, strong blue = much rain (mm per hour)
    Canvas(Modifier.fillMaxWidth().height(34.dp).padding(top = 4.dp)) {
        val bw = size.width / cols / step * 0.7f
        drawLine(Color(0x22FFFFFF), Offset(0f, size.height), Offset(size.width, size.height), 1f)
        all.forEachIndexed { j, h ->
            if (j / step >= cols) return@forEachIndexed
            val c = (h.rainChance ?: 0) / 100f
            if (c <= 0f) return@forEachIndexed
            val mm = (h.rain ?: 0.0).toFloat()
            val hgt = (c * size.height).coerceAtLeast(2f)
            val x = xOf(j.toFloat(), size.width)
            drawRoundRect(Hz.blue.copy(alpha = (0.3f + (mm / 3f).coerceAtMost(1f) * 0.7f)), Offset(x - bw / 2, size.height - hgt),
                androidx.compose.ui.geometry.Size(bw, hgt), androidx.compose.ui.geometry.CornerRadius(2f, 2f))
        }
    }
    Row(Modifier.padding(top = 2.dp)) {
        hrs.forEachIndexed { i, h ->
            val mm = all.drop(i * step).take(step).sumOf { it.rain ?: 0.0 }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${h.rainChance ?: 0} %" + (if (mm >= 0.1) " · ${n(mm, 1)}" else ""), fontSize = 9.5.sp, color = if ((h.rainChance ?: 0) >= 50) Hz.blue else Hz.muted, maxLines = 1)
                Text("${Math.round(h.gust ?: h.wind ?: 0.0)} ${h.windDir ?: ""}", fontSize = 9.5.sp, color = if ((h.gust ?: 0.0) >= 60) Hz.warnText else Hz.faint, maxLines = 1)
            }
        }
    }
    Text("Kurve: Temperatur · Balken: Regenrisiko (je dunkler, desto mehr Regen; Zahl = mm in ${step} h) · unten: Böen in km/h und Richtung",
        fontSize = 9.sp, color = Hz.faint, modifier = Modifier.padding(top = 6.dp))
}
