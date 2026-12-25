package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.HomeAssistant
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Text for the bottom chip: "Handys · 78 % · 34 %" (lowest first), or null if Home Assistant is not set up. */
fun phonesChip(st: HomeAssistant.State): Pair<String, Boolean?>? {
    if (!st.configured) return null
    if (st.updatedAt == 0L) return (if (st.error != null) "Handys: ${st.error}" else "Handys: lädt …") to (if (st.error != null) false else null)
    val list = st.shown
    if (list.isEmpty()) return "Handys: keines" to null
    val low = list.any { it.battery != null && !it.charging && it.battery <= Settings.haBatteryAt }
    return ("Handys · " + list.sortedBy { it.battery ?: 101 }.take(3).joinToString(" · ") { p -> (p.battery?.let { "$it %" } ?: "–") + if (p.charging) "⚡" else "" }) to !low
}

private fun whenText(i: Instant): String {
    val t = i.atZone(ZoneId.systemDefault()).toLocalDateTime()
    val d = t.toLocalDate()
    val day = when (d) { LocalDate.now() -> "heute"; LocalDate.now().plusDays(1) -> "morgen"; else -> Fmt.dayShort(d) + " %02d.%02d.".format(d.dayOfMonth, d.monthValue) }
    return "$day ${Fmt.time(t)}"
}

private fun agoText(i: Instant?): String {
    i ?: return "–"
    val min = java.time.Duration.between(i, Instant.now()).toMinutes()
    return when { min < 1 -> "gerade eben"; min < 60 -> "vor $min Min"; min < 24 * 60 -> "vor ${min / 60} h"; else -> whenText(i) }
}

/** One card per phone: battery, charging, next alarm, Wi-Fi, last report. */
@Composable
fun PhonesScreen(tv: Boolean, onBack: () -> Unit) {
    DisposableEffect(Unit) { HomeAssistant.acquireView(); onDispose { HomeAssistant.releaseView() } }
    val st by HomeAssistant.state.collectAsStateWithLifecycle()
    var open by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val sel = open?.let { id -> st.phones.firstOrNull { it.id == id } }
    if (sel != null) { PhoneDetail(sel, tv) { open = null }; return }
    androidx.activity.compose.BackHandler(onBack = onBack)
    val first = remember { FocusRequester() }
    var hours by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(24) }
    val list = st.shown
    // histories of all shown phones, again every 5 minutes
    var hist by remember { androidx.compose.runtime.mutableStateOf<Map<String, Map<String, HomeAssistant.Series>>>(emptyMap()) }
    var histErr by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val ids = list.map { it.id }
    LaunchedEffect(ids, hours) {
        while (true) {
            val got = ids.associateWith { id -> runCatching { HomeAssistant.history(id, hours) }.onFailure { histErr = it.message }.getOrNull() }
            hist = got.filterValues { it != null }.mapValues { it.value!! }
            if (got.values.all { it != null }) histErr = null
            kotlinx.coroutines.delay(300_000)
        }
    }
    Page("Handys", onBack, tv) {
        if (!st.configured) { Text("Noch nicht eingerichtet: Einstellungen → Home Assistant", fontSize = 13.sp, color = Hz.muted); return@Page }
        st.error?.let { Text(it, fontSize = 12.sp, color = Hz.warnText, modifier = Modifier.padding(bottom = 6.dp)) }
        if (st.updatedAt == 0L) { if (st.error == null) Text("Lade …", fontSize = 13.sp, color = Hz.muted); return@Page }
        if (list.isEmpty()) { Text("Kein Handy mit der Home-Assistant-App gefunden.", fontSize = 13.sp, color = Hz.muted); return@Page }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            ActionButton("24 Stunden", { hours = 24 }, Modifier.focusRequester(first), primary = hours == 24)
            ActionButton("7 Tage", { hours = 168 }, primary = hours == 168)
            histErr?.let { Text(it, fontSize = 11.sp, color = Hz.warnText) }
        }
        Spacer(Modifier.height(6.dp))
        val many = list.size > 2 || !tv // three rows would squeeze the lowest line (alarm, heart rate)
        Column(
            Modifier.fillMaxWidth().weight(1f).then(if (many) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier).padding(horizontal = 6.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            list.forEach { p ->
                Focusable({ open = p.id }, if (many) Modifier.fillMaxWidth().height(if (tv) 176.dp else 300.dp) else Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(14.dp), focusScale = 1.01f) {
                    PhoneRow(p, hist[p.id], hours, tv)
                }
            }
        }
        Text("Grün hinterlegt: am Laden" + (if (hist.values.any { m -> m.keys.any { it.endsWith("_interactive") } }) " · blauer Streifen: Bildschirm an" else "") + " · OK auf einem Handy: Einzelheiten und Temperatur", fontSize = 10.sp, color = Hz.faint)
    }
    LaunchedEffect(st.updatedAt > 0) { runCatching { first.requestFocus() } }
}

/** One phone as a row: the facts on the left, its battery curve on the right (on phones: one above the other). */
@Composable
private fun PhoneRow(p: HomeAssistant.Phone, h: Map<String, HomeAssistant.Series>?, hours: Int, tv: Boolean) {
    val info: @Composable (Modifier) -> Unit = { m -> PhoneCard(p, m) }
    val chart: @Composable (Modifier) -> Unit = { m ->
        if (h == null) Box(m.background(Color(0x0FFFFFFF), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { Text("Lade Verlauf …", fontSize = 12.sp, color = Hz.muted) }
        else BatteryChart(h, p.id, hours, m)
    }
    if (tv) Row(Modifier.fillMaxSize().background(Hz.glass, RoundedCornerShape(14.dp)).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        info(Modifier.width(250.dp).fillMaxHeight()); chart(Modifier.weight(1f).fillMaxHeight())
    } else Column(Modifier.fillMaxSize().background(Hz.glass, RoundedCornerShape(14.dp)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        info(Modifier.fillMaxWidth()); chart(Modifier.fillMaxWidth().weight(1f))
    }
}

@Composable
private fun PhoneCard(p: HomeAssistant.Phone, modifier: Modifier = Modifier) {
    val low = p.battery != null && !p.charging && p.battery <= Settings.haBatteryAt
    val color = when { p.charging -> Hz.ok; low -> Hz.warn; else -> Hz.accent }
    Column(
        modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(p.name, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(agoText(p.updated), fontSize = 10.5.sp, color = Hz.faint, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Ring((p.battery ?: 0).toDouble(), color, p.battery?.let { "$it %" } ?: "–", size = 54.dp, stroke = 5.dp, labelSize = 13)
            Spacer(Modifier.width(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(when (p.batteryState) {
                    "charging" -> listOfNotNull("lädt", p.watts?.let(::wattText), chargerText(p.chargerType)).joinToString(" · ")
                    "full" -> "voll, am Ladegerät"; "not_charging" -> "am Ladegerät, lädt nicht"
                    "discharging" -> listOfNotNull("Akku", p.watts?.let(::wattText)).joinToString(" · "); else -> p.batteryState ?: "–"
                }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (low) Hz.warnText else Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                fullText(p)?.let { Text(it, fontSize = 12.sp, color = Hz.okText, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                val where = when {
                    p.wifi != null -> "im WLAN" + (if (p.wifi.isNotEmpty()) " ${p.wifi}" else "") + (p.accessPoint?.let { " über $it" } ?: "")
                    p.wifiKnown -> "nicht im WLAN"
                    else -> null
                }
                val line = listOfNotNull(p.place, where).joinToString(" · ").ifBlank { "Ort unbekannt" }
                Text(line, fontSize = 12.sp, color = if (p.wifi != null || p.place == "Zuhause") Hz.okText else Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (p.watch) Row(Modifier.fillMaxWidth().background(Color(0x0FFFFFFF), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("♥ ", fontSize = 13.sp, color = HeartColor)
            Text("Puls" + (p.heartAt?.let { " · " + agoText(it) } ?: ""), fontSize = 12.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(p.heartRate?.let { "$it bpm" } ?: "kein Wert", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
        }
        if (!p.watch || p.nextAlarm != null) Row(Modifier.fillMaxWidth().background(Color(0x0FFFFFFF), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(if (p.nextAlarm == null || p.alarmIsClock) "Wecker" else "Alarm · " + alarmSource(p.alarmApp.orEmpty()), fontSize = 12.sp, color = Hz.muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(p.nextAlarm?.let { whenText(it) } ?: "keiner", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
        }
        if (p.extras.isNotEmpty() && !(p.watch && p.nextAlarm != null)) Text(p.extras.take(3).joinToString(" · ") { it.second }, fontSize = 11.5.sp, color = Hz.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private val HeartColor = Color(0xFFF0647A)

/** Readable origin of an alarm that no clock app set. */
private fun alarmSource(pkg: String): String = pkg.lowercase().let { p -> when {
    "calendar" in p -> "Kalender"; "reminder" in p || "tasks" in p -> "Erinnerung"; "routine" in p || "bixby" in p -> "Routine"
    else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
} }

private fun wattText(w: Double) = if (w >= 9.95) "${Math.round(w)} W" else "%.1f W".format(w)

/** "voll um 00:08 (56 Min)" while charging, null once that time has passed. */
private fun fullText(p: HomeAssistant.Phone): String? {
    val at = p.fullAt?.takeIf { p.batteryState == "charging" } ?: return null
    val min = java.time.Duration.between(Instant.now(), at).toMinutes()
    if (min < 1) return null
    return "voll um " + Fmt.time(at.atZone(ZoneId.systemDefault()).toLocalDateTime()) + " (" + (if (min < 60) "$min Min" else "${min / 60} h ${min % 60} Min") + ")"
}

private fun chargerText(t: String?) = when (t) { "ac" -> "Netzteil"; "wireless" -> "kabellos"; "usb" -> "USB"; "dock" -> "Dock"; null -> null; else -> t }

/** One phone: battery curve over 24 hours or 7 days with charging shaded, screen-on stripe and temperature if reported. */
@Composable
private fun PhoneDetail(p: HomeAssistant.Phone, tv: Boolean, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    var hours by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(24) }
    var data by remember { androidx.compose.runtime.mutableStateOf<Map<String, HomeAssistant.Series>?>(null) }
    var err by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(p.id, hours) {
        err = null
        runCatching { HomeAssistant.history(p.id, hours) }.fold({ data = it }, { err = it.message ?: "Fehler" })
    }
    Page(p.name, onBack, tv) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            ActionButton("24 Stunden", { hours = 24 }, Modifier.focusRequester(first), primary = hours == 24)
            ActionButton("7 Tage", { hours = 168 }, primary = hours == 168)
            Spacer(Modifier.width(10.dp))
            val facts = listOfNotNull(
                p.heartRate?.let { "♥ $it bpm" + (p.heartAt?.let { t -> " (${agoText(t)})" } ?: "") },
                p.battery?.let { "Akku $it %" },
                when { p.batteryState == "charging" -> "lädt" + (chargerText(p.chargerType)?.let { " ($it)" } ?: ""); p.batteryState == "full" -> "voll"; else -> null },
                fullText(p),
                p.watts?.let { (if (p.charging) "Ladeleistung " else "Verbrauch ") + wattText(it) },
                p.temperature?.let { "%.1f °C".format(it) },
                p.health?.let { "Zustand $it" },
                p.cycles?.let { "$it Ladezyklen" },
            )
            Text(facts.joinToString(" · "), fontSize = 13.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val more = listOfNotNull(p.place?.let { "Ort" to it }, p.accessPoint?.let { "Zugangspunkt" to it }) + p.extras
        if (more.isNotEmpty()) Text(more.joinToString(" · ") { "${it.first}: ${it.second}" }, fontSize = 12.sp, color = Hz.muted, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp))
        Spacer(Modifier.height(8.dp))
        val d = data
        when {
            err != null -> Text(err!!, fontSize = 12.sp, color = Hz.warnText)
            d == null -> Text("Lade Verlauf …", fontSize = 13.sp, color = Hz.muted)
            else -> {
                val temp = d["sensor.${p.id}_battery_temperature"]
                BatteryChart(d, p.id, hours, Modifier.fillMaxWidth().weight(if (temp != null) 2f else 1f))
                if (temp != null) {
                    Spacer(Modifier.height(10.dp))
                    Text("Akkutemperatur", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted)
                    LineChart(temp, hours, Modifier.fillMaxWidth().weight(1f), unit = "°C", color = Color(0xFFE8A05A))
                }
                val heart = d["sensor.${p.id}_heart_rate"]?.takeIf { s -> s.points.count { it.second.toDoubleOrNull() != null } >= 2 }
                if (heart != null) {
                    Spacer(Modifier.height(10.dp))
                    Text("Puls (Schläge pro Minute)", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted)
                    LineChart(heart, hours, Modifier.fillMaxWidth().weight(1f), unit = "", color = HeartColor)
                }
                val screen = d["binary_sensor.${p.id}_interactive"] != null
                Text(
                    "Grün hinterlegt: am Laden" + (if (screen) " · Streifen unten: Bildschirm an" else if (p.watch) "" else " · Bildschirmzeit: Sensor «Interactive» in der Home-Assistant-App einschalten") +
                        (if (temp == null && !p.watch) " · Temperatur: Sensor «Battery temperature» einschalten" else ""),
                    fontSize = 10.sp, color = Hz.faint, modifier = Modifier.padding(top = 6.dp),
                )
                if (p.missing.isNotEmpty()) Text(
                    "Mehr Infos: in der Home-Assistant-App auf dem Handy unter Einstellungen › Companion App › Sensoren verwalten einschalten: " + p.missing.joinToString(", "),
                    fontSize = 10.sp, color = Hz.faint, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/** Battery level 0–100 % over time, charging periods shaded green, screen-on as a stripe at the bottom. */
@Composable
private fun BatteryChart(d: Map<String, HomeAssistant.Series>, id: String, hours: Int, modifier: Modifier) {
    val level = d["sensor.${id}_battery_level"]?.points.orEmpty().mapNotNull { (t, v) -> v.toDoubleOrNull()?.let { t to it } }
    val charging = intervals(d["sensor.${id}_battery_state"]) { it == "charging" || it == "full" }
    val screen = intervals(d["binary_sensor.${id}_interactive"]) { it == "on" }
    val end = Instant.now(); val start = end.minusSeconds(hours * 3600L)
    val labelColor = Hz.faint
    androidx.compose.foundation.Canvas(modifier.background(Color(0x0FFFFFFF), RoundedCornerShape(12.dp)).padding(start = 34.dp, end = 12.dp, top = 12.dp, bottom = 22.dp)) {
        val w = size.width; val h = size.height
        fun x(t: Instant) = ((t.epochSecond - start.epochSecond).toFloat() / (end.epochSecond - start.epochSecond)) * w
        fun y(v: Double) = h - (v / 100.0 * h).toFloat()
        charging.forEach { (a, b) -> drawRect(Color(0x334AD28C), androidx.compose.ui.geometry.Offset(x(maxOf(a, start)), 0f), androidx.compose.ui.geometry.Size(x(b) - x(maxOf(a, start)), h)) }
        listOf(0, 25, 50, 75, 100).forEach { v ->
            drawLine(Color(0x1FFFFFFF), androidx.compose.ui.geometry.Offset(0f, y(v.toDouble())), androidx.compose.ui.geometry.Offset(w, y(v.toDouble())), 1f)
            drawText("$v %", -30.dp.toPx(), y(v.toDouble()) + 4.dp.toPx(), labelColor)
        }
        timeTicks(start, end, hours).forEach { (t, label) ->
            drawLine(Color(0x14FFFFFF), androidx.compose.ui.geometry.Offset(x(t), 0f), androidx.compose.ui.geometry.Offset(x(t), h), 1f)
            drawText(label, x(t) - 14.dp.toPx(), h + 15.dp.toPx(), labelColor)
        }
        screen.forEach { (a, b) -> drawRect(Color(0xCC5AA0FF), androidx.compose.ui.geometry.Offset(x(maxOf(a, start)), h - 4.dp.toPx()), androidx.compose.ui.geometry.Size(maxOf(1f, x(b) - x(maxOf(a, start))), 4.dp.toPx())) }
        if (level.size >= 2) {
            val path = androidx.compose.ui.graphics.Path()
            // stepwise: the value holds until the next report
            level.forEachIndexed { i, (t, v) ->
                val px = x(maxOf(t, start)); val py = y(v)
                if (i == 0) path.moveTo(px, py) else { path.lineTo(px, y(level[i - 1].second)); path.lineTo(px, py) }
            }
            path.lineTo(w, y(level.last().second))
            drawPath(path, Hz.accent, style = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx()))
        }
    }
}

/** A numeric sensor over time, axis from its own min to max. */
@Composable
private fun LineChart(s: HomeAssistant.Series, hours: Int, modifier: Modifier, unit: String, color: Color) {
    val pts = s.points.mapNotNull { (t, v) -> v.toDoubleOrNull()?.let { t to it } }
    val end = Instant.now(); val start = end.minusSeconds(hours * 3600L)
    val labelColor = Hz.faint
    androidx.compose.foundation.Canvas(modifier.background(Color(0x0FFFFFFF), RoundedCornerShape(12.dp)).padding(start = 34.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)) {
        if (pts.size < 2) return@Canvas
        val lo = kotlin.math.floor(pts.minOf { it.second } - 1); val hi = kotlin.math.ceil(pts.maxOf { it.second } + 1)
        val w = size.width; val h = size.height
        fun x(t: Instant) = ((t.epochSecond - start.epochSecond).toFloat() / (end.epochSecond - start.epochSecond)) * w
        fun y(v: Double) = h - ((v - lo) / (hi - lo) * h).toFloat()
        drawText("${hi.toInt()} $unit", -30.dp.toPx(), 8.dp.toPx(), labelColor); drawText("${lo.toInt()} $unit", -30.dp.toPx(), h, labelColor)
        val path = androidx.compose.ui.graphics.Path()
        pts.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(x(maxOf(t, start)), y(v)) else path.lineTo(x(t), y(v)) }
        path.lineTo(w, y(pts.last().second))
        drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
    }
}

/** Periods in which [on] holds, from a state series (the last one runs until now). */
private fun intervals(s: HomeAssistant.Series?, on: (String) -> Boolean): List<Pair<Instant, Instant>> {
    val pts = s?.points ?: return emptyList()
    val out = mutableListOf<Pair<Instant, Instant>>()
    pts.forEachIndexed { i, (t, v) -> if (on(v)) out += t to (pts.getOrNull(i + 1)?.first ?: Instant.now()) }
    return out
}

/** Tick marks: every 4 hours (24 h view) or every day at midnight (7 days). */
private fun timeTicks(start: Instant, end: Instant, hours: Int): List<Pair<Instant, String>> {
    val z = ZoneId.systemDefault()
    val out = mutableListOf<Pair<Instant, String>>()
    if (hours <= 24) {
        var t = start.atZone(z).withMinute(0).withSecond(0).withNano(0).plusHours(1)
        while (t.hour % 4 != 0) t = t.plusHours(1)
        while (t.toInstant().isBefore(end)) { out += t.toInstant() to "%02d:00".format(t.hour); t = t.plusHours(4) }
    } else {
        var d = start.atZone(z).toLocalDate().plusDays(1)
        while (d.atStartOfDay(z).toInstant().isBefore(end)) { out += d.atStartOfDay(z).toInstant() to Fmt.dayShort(d); d = d.plusDays(1) }
    }
    return out
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawText(text: String, x: Float, y: Float, color: Color) {
    drawContext.canvas.nativeCanvas.drawText(text, x, y, android.graphics.Paint().apply {
        this.color = android.graphics.Color.argb((color.alpha * 255).toInt(), (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt())
        textSize = 10.dp.toPx(); isAntiAlias = true
    })
}
