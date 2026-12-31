package ch.rolfwalker.hauszentrale.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.home.FlightState
import ch.rolfwalker.hauszentrale.home.Flights
import ch.rolfwalker.hauszentrale.home.Plane
import ch.rolfwalker.hauszentrale.home.nextPass
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Geometry shared by the sky over the landscape and the radar. */
object SkyGeo {
    // the landscape pictures: 1920 × 1080, 32 px per degree both ways, centre 168,5°, horizon (0°) on row 669,
    // seen from 900 m above Altdorf (ground 462 m)
    const val IMG_W = 1920f
    const val IMG_H = 1080f
    const val PX_PER_DEG = 32f
    const val AZ_LEFT = 138.5
    const val HORIZON = 669f
    const val EYE_LAT = 46.874
    const val EYE_LON = 8.64
    const val EYE_ALT = 1362.0
    private const val R = 6_371_000.0

    @Volatile private var skyline: ShortArray? = null

    /** Topmost mountain row per picture column (from the same terrain the pictures were made of). */
    fun skyline(ctx: Context): ShortArray? = skyline ?: runCatching {
        ctx.assets.open("backgrounds/skyline.bin").use { s ->
            val b = s.readBytes()
            ShortArray(b.size / 2) { i -> ((b[2 * i].toInt() shl 8) or (b[2 * i + 1].toInt() and 0xFF)).toShort() }
        }
    }.getOrNull()?.also { skyline = it }

    /** Where the aircraft is now: its last position moved on along its track (at most 90 s). */
    fun now(p: Plane, seconds: Double): Pair<Double, Double> {
        val v = p.speedKmh; val t = p.track
        if (p.onGround || v == null || t == null || seconds <= 0) return p.lat to p.lon
        val m = v / 3.6 * seconds.coerceAtMost(90.0)
        val r = Math.toRadians(t)
        return (p.lat + m * cos(r) / 111_320.0) to (p.lon + m * sin(r) / (111_320.0 * cos(Math.toRadians(p.lat))))
    }

    /** Distance (m) and bearing (degrees) from a point. */
    fun from(lat0: Double, lon0: Double, lat: Double, lon: Double): Pair<Double, Double> {
        val dy = (lat - lat0) * 111_320.0
        val dx = (lon - lon0) * 111_320.0 * cos(Math.toRadians(lat0))
        return sqrt(dx * dx + dy * dy) to ((Math.toDegrees(atan2(dx, dy)) + 360) % 360)
    }

    /** Position in the landscape picture (pixels), or null when outside the view. */
    fun inPicture(lat: Double, lon: Double, altM: Double): Offset? {
        val (d, az) = from(EYE_LAT, EYE_LON, lat, lon)
        if (d < 400) return null
        val elev = Math.toDegrees(atan((altM - EYE_ALT - d * d / (2 * R) * 0.87) / d))
        val x = ((az - AZ_LEFT) * PX_PER_DEG).toFloat()
        // exact near the mountains (so they hide what is behind them), above 8° squeezed into the ~20° of sky the picture shows
        val shown = if (elev <= 8) elev else 8 + 11.5 * (1 - kotlin.math.exp(-(elev - 8) / 25))
        val y = (HORIZON - shown * PX_PER_DEG).toFloat()
        return if (x in 0f..IMG_W && y in 0f..IMG_H) Offset(x, y) else null
    }
}

/** Ticks once a second while shown, for the moving aircraft. */
@Composable
private fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    return now
}

/** Text layouts kept between frames: measuring text is the expensive part of a drawing on the box. */
class CachedMeasurer(private val m: androidx.compose.ui.text.TextMeasurer) {
    private val cache = HashMap<Triple<String, TextStyle, Int>, androidx.compose.ui.text.TextLayoutResult>()
    fun measure(text: String, style: TextStyle, maxWidth: Int = Int.MAX_VALUE): androidx.compose.ui.text.TextLayoutResult {
        val k = Triple(text, style, maxWidth)
        cache[k]?.let { return it }
        if (cache.size > 400) cache.clear()
        return m.measure(text, style, constraints = androidx.compose.ui.unit.Constraints(maxWidth = if (maxWidth == Int.MAX_VALUE) maxWidth else maxWidth.coerceAtLeast(1))).also { cache[k] = it }
    }
}

@Composable
fun rememberCachedMeasurer(): CachedMeasurer { val m = rememberTextMeasurer(); return remember(m) { CachedMeasurer(m) } }

/** Time for drawing, about 30 times a second; read it only inside a draw block, so only the drawing repeats. */
@Composable
fun rememberFrameClock(): androidx.compose.runtime.State<Long> {
    val t = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            androidx.compose.runtime.withFrameMillis { }
            val n = System.currentTimeMillis()
            if (n - t.longValue >= 33) t.longValue = n
        }
    }
    return t
}

/**
 * Smooth motion between snapshots: each aircraft flies on along its track, and when a new position arrives the
 * difference to where it was drawn melts away over 2,5 s instead of jumping.
 */
class PlaneMotion {
    private class Seen(val plane: Plane, val at: Long)
    private class Fix(val dLat: Double, val dLon: Double, val dTrack: Double, val start: Long)
    private var lastAt = -1L
    private var seen = HashMap<String, Seen>()
    private val fixes = HashMap<String, Fix>()
    private var at = 0L

    fun update(st: FlightState) {
        if (st.at == lastAt) return
        val now = System.currentTimeMillis()
        val next = HashMap<String, Seen>()
        st.planes.forEach { p ->
            val old = seen[p.hex]
            if (old != null) {
                val (oa, oo) = drawn(old.plane, old.at, now)
                val (na, no) = SkyGeo.now(p, (now - st.at) / 1000.0)
                val (dist, _) = SkyGeo.from(na, no, oa, oo)
                val dt = ((track(old.plane, now) - (p.track ?: 0.0) + 540) % 360) - 180
                if (dist < 4000) fixes[p.hex] = Fix(oa - na, oo - no, dt, now) else fixes.remove(p.hex)
            }
            next[p.hex] = Seen(p, st.at)
        }
        fixes.keys.retainAll(next.keys)
        seen = next; lastAt = st.at; at = st.at
    }

    private fun weight(hex: String, now: Long): Double {
        val f = fixes[hex] ?: return 0.0
        val x = ((now - f.start) / 2500.0).coerceIn(0.0, 1.0)
        return 1 - x * x * (3 - 2 * x)
    }

    private fun drawn(p: Plane, snapAt: Long, now: Long): Pair<Double, Double> {
        val (a, o) = SkyGeo.now(p, (now - snapAt) / 1000.0)
        val f = fixes[p.hex] ?: return a to o
        val w = weight(p.hex, now)
        return (a + f.dLat * w) to (o + f.dLon * w)
    }

    /** Where to draw the aircraft at [now]. */
    fun pos(p: Plane, now: Long): Pair<Double, Double> = drawn(p, seen[p.hex]?.at ?: at, now)

    /** Its heading at [now] (degrees). */
    fun track(p: Plane, now: Long): Double {
        val t = p.track ?: 0.0
        val f = fixes[p.hex] ?: return t
        return (t + f.dTrack * weight(p.hex, now) + 360) % 360
    }
}

fun planeColor(p: Plane): Color = when {
    p.alarm -> Color(0xFFFF5A50)
    p.rega -> Color(0xFFFF4D4D)
    p.military -> Color(0xFFB7C97A)
    p.rare -> Hz.accent
    else -> Color.White
}

/** Simple aircraft silhouette pointing up (north), about 2 × [s] wide. */
internal fun DrawScope.drawPlane(c: Offset, angleDeg: Float, s: Float, color: Color, heli: Boolean = false) {
    // unit shapes pointing north, nose at -1, tail at +1; scaled by s (half the length)
    fun pts(vararg v: Float) = Path().apply { moveTo(v[0] * s, v[1] * s); var i = 2; while (i < v.size) { lineTo(v[i] * s, v[i + 1] * s); i += 2 }; close() }
    val outline = Color.Black.copy(alpha = 0.55f)
    translate(c.x, c.y) {
        rotate(angleDeg, Offset.Zero) {
            if (!heli) {
                // airliner: slim fuselage with rounded nose, swept wings, tailplane
                val body = Path().apply {
                    moveTo(0f, -s); quadraticTo(0.12f * s, -0.97f * s, 0.12f * s, -0.72f * s)
                    lineTo(0.12f * s, -0.22f * s); lineTo(1.0f * s, 0.2f * s); lineTo(1.0f * s, 0.33f * s); lineTo(0.12f * s, 0.12f * s)
                    lineTo(0.09f * s, 0.7f * s); lineTo(0.44f * s, 0.9f * s); lineTo(0.44f * s, 1.0f * s); lineTo(0f, 0.92f * s)
                    lineTo(-0.44f * s, 1.0f * s); lineTo(-0.44f * s, 0.9f * s); lineTo(-0.09f * s, 0.7f * s)
                    lineTo(-0.12f * s, 0.12f * s); lineTo(-1.0f * s, 0.33f * s); lineTo(-1.0f * s, 0.2f * s); lineTo(-0.12f * s, -0.22f * s)
                    lineTo(-0.12f * s, -0.72f * s); quadraticTo(-0.12f * s, -0.97f * s, 0f, -s); close()
                }
                drawPath(body, outline, style = Stroke(s * 0.16f))
                drawPath(body, color)
            } else {
                // helicopter: cabin, tail boom with tail rotor, main rotor disc with two blades
                val cabin = Path().apply { addOval(androidx.compose.ui.geometry.Rect(-0.3f * s, -0.62f * s, 0.3f * s, 0.18f * s)) }
                val boom = pts(-0.06f, 0.1f, 0.06f, 0.1f, 0.05f, 0.95f, -0.05f, 0.95f)
                val tail = pts(-0.26f, 0.86f, 0.26f, 0.86f, 0.26f, 0.96f, -0.26f, 0.96f)
                listOf(cabin, boom, tail).forEach { drawPath(it, outline, style = Stroke(s * 0.16f)) }
                listOf(cabin, boom, tail).forEach { drawPath(it, color) }
                drawCircle(color.copy(alpha = 0.35f), 0.95f * s, Offset(0f, -0.22f * s), style = Stroke(s * 0.08f))
                val r = 0.95f * s; val k = 0.7071f * r; val m = Offset(0f, -0.22f * s)
                drawLine(color, Offset(m.x - k, m.y - k), Offset(m.x + k, m.y + k), s * 0.1f, androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(color, Offset(m.x - k, m.y + k), Offset(m.x + k, m.y - k), s * 0.1f, androidx.compose.ui.graphics.StrokeCap.Round)
            }
        }
    }
}

private fun shortAlt(m: Double) = "${Math.round(m / 100.0) * 100}".let { if (it.length > 3) it.dropLast(3) + "’" + it.takeLast(3) else it } + " m"

/**
 * Aircraft drawn into the mountain landscape where you would see them (picture scaled like ContentScale.Crop);
 * the ones behind the mountains are left out.
 */
@Composable
fun SkyPlanes(state: FlightState, modifier: Modifier = Modifier) {
    if (state.planes.isEmpty()) return
    val ctx = LocalContext.current
    val skyline = remember { SkyGeo.skyline(ctx) }
    val now = rememberNow()
    val tm = rememberCachedMeasurer()
    val style = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.88f))
    val sub = TextStyle(fontSize = 8.sp, color = Color.White.copy(alpha = 0.62f))
    Canvas(modifier.fillMaxSize()) {
        val scale = maxOf(size.width / SkyGeo.IMG_W, size.height / SkyGeo.IMG_H)
        val ox = (size.width - SkyGeo.IMG_W * scale) / 2; val oy = (size.height - SkyGeo.IMG_H * scale) / 2
        val secs = (now - state.at) / 1000.0
        state.planes.filter { !it.onGround && it.altM != null }.take(30).forEach { p ->
            val (lat, lon) = SkyGeo.now(p, secs)
            val img = SkyGeo.inPicture(lat, lon, p.altM!!) ?: return@forEach
            val ridge = skyline?.getOrNull(img.x.toInt().coerceIn(0, 1919))?.toFloat() ?: SkyGeo.HORIZON
            if (img.y >= ridge - 4) return@forEach
            val at = Offset(ox + img.x * scale, oy + img.y * scale)
            // direction on screen: where it will be in 20 s
            val (la2, lo2) = SkyGeo.now(p, secs + 20)
            val next = SkyGeo.inPicture(la2, lo2, p.altM + (p.vrateMs ?: 0.0) * 20)
            val ang = next?.let { Math.toDegrees(atan2((it.x - img.x).toDouble(), -(it.y - img.y).toDouble())).toFloat() } ?: 90f
            val col = planeColor(p)
            drawCircle(col.copy(alpha = 0.18f), 10.dp.toPx(), at)
            drawPlane(at, if (p.helicopter) 0f else ang, (if (p.helicopter) 8f else 9f).dp.toPx(), col, p.helicopter)
            val t1 = tm.measure(p.label, style)
            val t2 = tm.measure(listOfNotNull(shortAlt(p.altM), p.special ?: p.to?.let { "→ $it" }).joinToString(" · "), sub)
            val tx = (at.x + 10.dp.toPx()).coerceAtMost(size.width - t1.size.width - 4)
            drawText(t1, topLeft = Offset(tx, at.y - t1.size.height + 2))
            drawText(t2, topLeft = Offset(tx, at.y + 1))
        }
    }
}

/** Live while the flight screen is open. */
@Composable
fun FlightScreen(tv: Boolean, onBack: () -> Unit) {
    DisposableEffect(Unit) { Flights.acquireLive(); onDispose { Flights.releaseLive() } }
    val atcUrl = ch.rolfwalker.hauszentrale.data.Settings.atcUrl
    DisposableEffect(atcUrl) {
        if (atcUrl.isNotBlank() && ch.rolfwalker.hauszentrale.data.Settings.atcAuto) ch.rolfwalker.hauszentrale.home.AtcRadio.start(atcUrl)
        onDispose { ch.rolfwalker.hauszentrale.home.AtcRadio.stop() }
    }
    val radio by ch.rolfwalker.hauszentrale.home.AtcRadio.state.collectAsStateWithLifecycle()
    val st by Flights.state.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<String?>(null) }
    var mapMode by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
    /** The dark relief map instead of Swisstopo (only around the house). */
    var relief by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var zoom by remember { mutableStateOf(1f) }
    /** Arrivals and departures board instead of the map, for [boardIcao]. */
    var board by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var boardIcao by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("LSZH") }
    val now = rememberNow()
    val clock = rememberFrameClock()
    val motion = remember { PlaneMotion() }
    var follow by remember { mutableStateOf<Plane?>(null) }
    var panel by remember { mutableStateOf<String?>(null) } // "search" or "place"
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Plane>>(emptyList()) }
    var findMsg by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    follow?.let { f -> FlightFollow(f, tv) { selected = f.hex; follow = null }; return }
    Page(st.area?.let { "Flüge um ${it.name}" } ?: "Flüge über dem Haus", onBack, tv) {
        if (!st.configured) { Text("Noch nicht eingerichtet: Einstellungen → Flüge (Adresse und Schlüssel des Überflug-Servers).", fontSize = 13.sp, color = Hz.muted); return@Page }
        val head = when {
            st.error != null && st.planes.isEmpty() -> st.error!!
            st.at == 0L -> "Verbinde …"
            else -> (if (st.planes.size == 1) "1 Flugzeug" else "${st.planes.size} Flugzeuge") + " im Umkreis von ${st.radiusKm.toInt()} km" + (st.area?.let { " um ${it.name}" } ?: "") + " · " + if (st.live) "live" else "Stand ${java.time.Instant.ofEpochMilli(st.at).atZone(java.time.ZoneId.systemDefault()).toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))}"
        }
        val buttons: @Composable () -> Unit = {
            if (atcUrl.isNotBlank()) {
                val ph = radio.phase
                if (ph == ch.rolfwalker.hauszentrale.home.AtcRadio.Phase.ERROR) Text(radio.error ?: "", fontSize = 11.sp, color = Hz.warnText)
                else if (ph != ch.rolfwalker.hauszentrale.home.AtcRadio.Phase.OFF) Text(radio.station ?: "Frequenz nicht angegeben", fontSize = 11.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp))
                ActionButton(
                    when (ph) { ch.rolfwalker.hauszentrale.home.AtcRadio.Phase.PLAYING -> "Funk aus"; ch.rolfwalker.hauszentrale.home.AtcRadio.Phase.LOADING -> "Funk lädt …"; else -> "Funk an" },
                    { if (ph == ch.rolfwalker.hauszentrale.home.AtcRadio.Phase.OFF || ph == ch.rolfwalker.hauszentrale.home.AtcRadio.Phase.ERROR) ch.rolfwalker.hauszentrale.home.AtcRadio.start(atcUrl) else ch.rolfwalker.hauszentrale.home.AtcRadio.stop() },
                    primary = ph == ch.rolfwalker.hauszentrale.home.AtcRadio.Phase.PLAYING,
                )
            }
            ActionButton("Suchen", { panel = if (panel == "search") null else "search" }, primary = panel == "search")
            ActionButton("Ort: " + (st.area?.name?.substringBefore(' ') ?: "Zuhause"), { panel = if (panel == "place") null else "place" }, primary = panel == "place")
            val useRelief = relief && st.area == null
            ActionButton("Karte", { board = false; mapMode = true; if (relief) { relief = false; zoom = 1f } }, primary = !board && mapMode && !useRelief)
            if (st.area == null) ActionButton("Relief", { board = false; mapMode = true; if (!relief) { relief = true; zoom = zoom.coerceIn(0.63f, 4f) } }, primary = !board && mapMode && useRelief)
            ActionButton("Radar", { board = false; mapMode = false }, primary = !board && !mapMode)
            ActionButton("Tafel", { if (!board) { board = true; st.area?.let { boardIcao = it.name.take(4) } } }, primary = board)
            if (mapMode && !board) {
                // the relief map is sharp up to about 4×; the tile maps go much closer
                val maxZ = if (useRelief) 4f else ZOOMS.last()
                val minZ = if (useRelief) 0.63f else ZOOMS.first()
                ActionButton("−", { zoom = zoomStep(zoom, false, maxZ, minZ) })
                ActionButton("+", { zoom = zoomStep(zoom, true, maxZ, minZ) })
                if (zoom != 1f) ActionButton("Ganzes Gebiet", { zoom = 1f })
            }
        }
        if (tv) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(head, fontSize = 12.sp, color = if (st.error != null && st.planes.isEmpty()) Hz.warnText else Hz.muted, modifier = Modifier.weight(1f))
            buttons()
        } else {
            // the phone is too narrow for text and buttons in one line
            Text(head, fontSize = 12.sp, color = if (st.error != null && st.planes.isEmpty()) Hz.warnText else Hz.muted)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
        }
        if (panel == "place") Row(if (tv) Modifier.padding(top = 6.dp) else Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Zuhause", { Flights.setArea(null); selected = null; zoom = 1f; panel = null }, primary = st.area == null)
            Flights.AREAS.forEach { a -> ActionButton(a.name, { Flights.setArea(a); selected = null; zoom = 1f; panel = null }, primary = st.area == a) }
        }
        if (panel == "search") {
            fun run() {
                scope.launch {
                    findMsg = "Suche …"; found = emptyList()
                    runCatching { Flights.find(query) }.onSuccess { list ->
                        found = list
                        findMsg = when (list.size) { 0 -> "Gerade nicht in der Luft oder nicht empfangen"; 1 -> null; else -> "${list.size} Flugzeuge gefunden" }
                        if (list.size == 1) { follow = list[0]; panel = null }
                    }.onFailure { findMsg = it.message ?: "Fehler" }
                }
            }
            Row(Modifier.padding(top = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HzField("Flugnummer, Rufzeichen oder Kennzeichen", query, { query = it }, Modifier.width(if (tv) 380.dp else 220.dp), placeholder = "LX 38, SWR38, HB-JNA")
                ActionButton("Finden", { run() }, primary = true)
                findMsg?.let { Text(it, fontSize = 11.sp, color = Hz.muted) }
                found.takeIf { it.size > 1 }?.take(4)?.forEach { f -> ActionButton(f.label + (f.to?.let { " → $it" } ?: ""), { follow = f; panel = null }) }
            }
        }
        if (board) {
            Row(Modifier.padding(top = 6.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Flights.AREAS.forEach { a -> ActionButton(a.name.substringAfter(' '), { boardIcao = a.name.take(4); findMsg = null }, primary = boardIcao == a.name.take(4)) }
            }
            findMsg?.takeIf { panel == null }?.let { Text(it, fontSize = 12.sp, color = Hz.warnText, modifier = Modifier.padding(bottom = 6.dp)) }
            FlightBoard(boardIcao, tv, { r ->
                scope.launch {
                    runCatching { Flights.track(r.hex).plane }.getOrNull()?.let { follow = it }
                        ?: run { findMsg = "${r.flight} wird gerade nicht empfangen"; panel = null }
                }
            }, Modifier.fillMaxSize())
            return@Page
        }
        val favs = ch.rolfwalker.hauszentrale.data.Settings.flightFavorites.ifEmpty { st.favorites.keys.toList() }
        if (favs.isNotEmpty()) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            favs.forEach { cs ->
                val fp = st.favorites[cs]
                val text = when {
                    cs !in st.favorites -> "$cs · wird geprüft"
                    fp == null -> "$cs · nicht in der Luft"
                    else -> "$cs · unterwegs, ${Fmt.km(fp.distKm).substringBefore(" (")} ${compass(fp.bearing)}" +
                        (ch.rolfwalker.hauszentrale.home.Flights.timesLine(st.favTimes[cs])?.let { " · $it" } ?: "")
                }
                Row(
                    Modifier.background(if (fp != null) Hz.accent.copy(alpha = 0.18f) else Color(0x14FFFFFF), RoundedCornerShape(50)).border(1.dp, if (fp != null) Hz.accent.copy(alpha = 0.6f) else Color(0x30FFFFFF), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(androidx.compose.material.icons.Icons.Filled.Star, null, tint = if (fp != null) Hz.accent else Hz.faint, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(text, fontSize = 11.sp, color = if (fp != null) Hz.text else Hz.muted)
                }
            }
        }
        // the next aircraft that will pass near the house, if it keeps its course
        st.nextPass(now)?.let { ps ->
            val min = ((ps.at - now) / 60_000).toInt()
            Focusable({ selected = ps.plane.hex; follow = ps.plane }, Modifier.padding(top = 6.dp), shape = RoundedCornerShape(50)) { f ->
                Row(
                    Modifier.background(Hz.accent.copy(alpha = if (f) 0.32f else 0.16f), RoundedCornerShape(50)).border(1.dp, Hz.accent.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (min < 1) "Jetzt über dem Haus" else "In $min Min über dem Haus", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Hz.accent)
                    Spacer(Modifier.width(8.dp))
                    Text(passText(ps), fontSize = 12.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        // favourites in the air far away join the list (and the map, when they are on it)
        val shown = remember(st.planes, st.favorites) {
            val extra = st.favorites.values.filterNotNull().filter { f -> st.planes.none { it.hex == f.hex } }
            (st.planes + extra).sortedBy { it.distKm }
        }
        val view = st.copy(planes = shown)
        motion.update(view)
        val list: @Composable (Modifier) -> Unit = { m ->
            // room around the rows, so the orange focus ring is not cut off at the edges
            LazyColumn(m, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(shown, key = { it.hex }) { p ->
                    Focusable(
                        { if (mapMode) { selected = p.hex; follow = p } else selected = if (selected == p.hex) null else p.hex }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), focusScale = 1.01f,
                        onLongClick = { Flights.toggleFavorite(p) },
                        onFocus = { if (it && tv) selected = p.hex },
                    ) { f ->
                        PlaneRow(p, f || selected == p.hex, p.callsign?.trim() in favs)
                    }
                }
            }
        }
        val map: @Composable (Modifier) -> Unit = { m -> if (mapMode) { if (relief && st.area == null) FlightMap(view, selected, { clock.value }, motion, zoom, m) else AreaMap(view, selected, { clock.value }, motion, zoom, m) } else Radar(view, selected, { clock.value }, motion, m) }
        if (tv) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            map(if (mapMode) Modifier.weight(1.25f).fillMaxHeight() else Modifier.fillMaxHeight().aspectRatio(1f))
            list(Modifier.weight(1f).fillMaxHeight())
        } else BoxWithConstraints(Modifier.fillMaxSize()) {
            val viewH = if (mapMode) maxHeight * 0.55f else minOf(maxWidth, maxHeight * 0.5f)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                map(Modifier.fillMaxWidth().height(viewH))
                list(Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

@Composable
private fun PlaneRow(p: Plane, focused: Boolean, favorite: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().background(if (focused) Color(0xE62C3542) else Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AirlineBadge(p, 34.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (favorite) { Icon(androidx.compose.material.icons.Icons.Filled.Star, "Favorit", tint = Hz.accent, modifier = Modifier.size(13.dp)); Spacer(Modifier.width(4.dp)) }
                Text(p.label, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Hz.text, maxLines = 1)
                p.airline?.takeIf { it != p.label }?.let { Text("  $it", fontSize = 11.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)) }
                p.special?.let {
                    Spacer(Modifier.width(6.dp))
                    Text(it, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = planeColor(p), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.border(1.dp, planeColor(p).copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
                }
            }
            val route = listOfNotNull(p.fromName, p.toName).takeIf { it.size == 2 }?.joinToString(" → ") ?: p.route
                ?: p.routeDoubt?.let { "Strecke unklar (Datenbank: $it passt nicht)" }
            Text(listOfNotNull(route, p.typeName ?: p.type).joinToString(" · ").ifBlank { p.reg ?: "" }, fontSize = 11.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(if (p.onGround) "am Boden" else p.altM?.let { Fmt.altitude(it) } ?: "–", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
            if (!p.onGround) listOfNotNull(p.track?.let { "Kurs ${Math.round(it) % 360}°" }, p.speedKmh?.let { Fmt.speed(it) }).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                Text(it, fontSize = 10.sp, color = Hz.muted)
            }
            Text(Fmt.km(p.distKm) + " " + compass(p.bearing) + (p.vrateMs?.let { if (it > 2) " ↑" else if (it < -2) " ↓" else "" } ?: ""), fontSize = 10.sp, color = Hz.muted)
        }
    }
}

/**
 * Official airline logo on a white disc (most are drawn for a light background); while it loads or when there is
 * none, the airline's initials in its colour; for flights without an airline (private, military, Rega) a plane.
 */
@Composable
fun AirlineBadge(p: Plane, size: androidx.compose.ui.unit.Dp) {
    val version by ch.rolfwalker.hauszentrale.net.Logos.version.collectAsStateWithLifecycle()
    val logo = remember(p.airlineLogo, version) { ch.rolfwalker.hauszentrale.net.Logos.get(p.airlineLogo) }
    val brand = p.airlineColor?.let { Color(it) }
    Box(
        Modifier.size(size).background(
            when { logo != null -> Color.White; brand != null -> brand; else -> Color(0x26FFFFFF) },
            androidx.compose.foundation.shape.CircleShape,
        ),
        contentAlignment = Alignment.Center,
    ) {
        when {
            logo != null -> androidx.compose.foundation.Image(logo, p.airline, Modifier.size(size * 0.72f), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            p.airlineIcao != null -> Text(p.airlineIcao.take(2), fontSize = (size.value * 0.36f).sp, fontWeight = FontWeight.Bold, color = Color.White)
            else -> Icon(Icons.Outlined.Flight, null, tint = planeColor(p), modifier = Modifier.size(size * 0.6f))
        }
    }
}

fun compassName(b: Double) = compass(b)

/** "nördlich" etc.: where something is, seen from home. */
fun sideName(b: Double) = listOf("nördlich", "nordöstlich", "östlich", "südöstlich", "südlich", "südwestlich", "westlich", "nordwestlich")[(((b + 22.5) % 360) / 45).toInt()]

/** "EZY18KL · Genf → Hamburg · 1,2 km nördlich, um 14:09" */
internal fun passText(ps: ch.rolfwalker.hauszentrale.home.Pass): String {
    val p = ps.plane
    val route = if (p.fromName != null || p.toName != null) "${p.fromName ?: p.from ?: "?"} → ${p.toName ?: p.to ?: "?"}" else p.typeName ?: p.type
    val where = if (ps.closestKm < 0.4) "genau darüber" else Fmt.km(ps.closestKm).substringBefore(" (") + " " + sideName(ps.side)
    return listOfNotNull(p.label, route, "$where, um ${Fmt.clock(ps.at)}").joinToString(" · ")
}

private fun compass(b: Double) = listOf("N", "NO", "O", "SO", "S", "SW", "W", "NW")[(((b + 22.5) % 360) / 45).toInt()]

/** Top-down view: house in the middle, north up, rings, the direction the landscape looks to, short trails. */
@Composable
private fun Radar(st: FlightState, selected: String?, now: () -> Long, motion: PlaneMotion, modifier: Modifier) {
    val tm = rememberCachedMeasurer()
    val label = TextStyle(fontSize = 9.sp, color = Hz.faint)
    val plane = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
    Canvas(modifier.background(Hz.glass, RoundedCornerShape(16.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp))) {
        val c = Offset(size.width / 2, size.height / 2)
        val r = minOf(size.width, size.height) / 2 - 18.dp.toPx()
        val km = st.radiusKm.coerceAtLeast(5.0)
        val homeLat = if (st.homeLat != 0.0) st.homeLat else SkyGeo.EYE_LAT
        val homeLon = if (st.homeLon != 0.0) st.homeLon else SkyGeo.EYE_LON
        fun pos(lat: Double, lon: Double): Offset {
            val (d, b) = SkyGeo.from(homeLat, homeLon, lat, lon)
            val k = (d / 1000 / km * r).toFloat(); val a = Math.toRadians(b)
            return Offset(c.x + k * sin(a).toFloat(), c.y - k * cos(a).toFloat())
        }
        // the view of the landscape (Bristen)
        if (st.area == null) drawArc(Hz.teal.copy(alpha = 0.10f), (SkyGeo.AZ_LEFT - 90).toFloat(), 60f, true, Offset(c.x - r, c.y - r), Size(2 * r, 2 * r))
        listOf(10.0, 25.0, km).distinct().filter { it <= km }.forEach { ring ->
            val rr = (ring / km * r).toFloat()
            drawCircle(Color.White.copy(alpha = 0.12f), rr, c, style = Stroke(1.dp.toPx(), pathEffect = if (ring == km) null else PathEffect.dashPathEffect(floatArrayOf(6f, 6f))))
            val t = tm.measure("${ring.toInt()} km", label)
            drawText(t, topLeft = Offset(c.x + 4, c.y - rr + 2))
        }
        listOf("N" to 0.0, "O" to 90.0, "S" to 180.0, "W" to 270.0).forEach { (n, b) ->
            val t = tm.measure(n, label.copy(fontWeight = FontWeight.SemiBold))
            val a = Math.toRadians(b); val rr = r + 9.dp.toPx()
            drawText(t, topLeft = Offset(c.x + rr * sin(a).toFloat() - t.size.width / 2, c.y - rr * cos(a).toFloat() - t.size.height / 2))
        }
        drawCircle(Hz.accent, 4.dp.toPx(), c)
        drawCircle(Hz.accent.copy(alpha = 0.3f), 9.dp.toPx(), c, style = Stroke(1.dp.toPx()))

        val t = now()
        st.planes.forEach { p ->
            val trail = st.trails[p.hex].orEmpty()
            val col = planeColor(p)
            val (la, lo) = motion.pos(p, t)
            val o = pos(la, lo)
            if (trail.size > 1) {
                val path = Path()
                trail.forEachIndexed { i, (a, b) -> val q = pos(a, b); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
                path.lineTo(o.x, o.y)
                drawPath(path, col.copy(alpha = 0.35f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
            }
            if ((o - c).getDistance() > r + 6) return@forEach
            val sel = p.hex == selected
            if (sel) drawCircle(Hz.accent, 12.dp.toPx(), o, style = Stroke(2.dp.toPx()))
            drawPlane(o, motion.track(p, t).toFloat(), (if (sel) 10f else 8.5f).dp.toPx(), if (p.onGround) col.copy(alpha = 0.45f) else col, p.helicopter)
            if (sel || p.special != null || p.distKm < km * 0.35) {
                val t = tm.measure(p.label, plane)
                drawText(t, topLeft = Offset(o.x + 9.dp.toPx(), o.y - t.size.height / 2))
            }
        }
    }
}

/** Header pill on the TV: number of aircraft, the nearest one; opens the flight screen. */
@Composable
fun FlightPill(st: FlightState) {
    val near = st.planes.firstOrNull { !it.onGround }
    val sp = st.planes.firstOrNull { it.special != null }
    Row(
        Modifier.background(Color(0x14FFFFFF), RoundedCornerShape(50)).border(1.dp, Color(0x30FFFFFF), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Flight, null, tint = Hz.teal, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(6.dp))
        // the start page only links to the flights; the aircraft themselves are shown in the flight view
        val text = when {
            true -> "Flüge"
            st.at == 0L -> "Flüge"
            st.planes.isEmpty() -> "Keine Flüge"
            sp != null -> "${st.planes.size} Flüge · ${sp.special} ${sp.label}"
            near != null -> "${st.planes.size} Flüge · ${near.label} ${Fmt.km(near.distKm).substringBefore(" (")}"
            else -> "${st.planes.size} Flüge"
        }
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text, maxLines = 1)
    }
}

/** Phone and tablet: card with the nearest aircraft. */
@Composable
fun FlightCard(st: FlightState, focused: Boolean, modifier: Modifier = Modifier) {
    GlassCard(modifier, focused) {
        CardHeader(Icons.Outlined.Flight, "Über dem Haus", tag = if (st.at > 0) "${st.planes.size}" else null)
        val list = st.planes.filter { !it.onGround }.take(3)
        val now = System.currentTimeMillis()
        st.nextPass(now)?.let { ps ->
            val min = ((ps.at - now) / 60_000).toInt()
            Text((if (min < 1) "Jetzt: " else "In $min Min: ") + passText(ps), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        when {
            st.error != null && st.planes.isEmpty() -> Text(st.error ?: "", fontSize = 11.sp, color = Hz.warnText, maxLines = 2)
            st.at == 0L -> Text("Wird geladen …", fontSize = 11.sp, color = Hz.muted)
            list.isEmpty() -> Text("Gerade kein Flugzeug in der Nähe", fontSize = 11.sp, color = Hz.muted)
            else -> list.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AirlineBadge(p, 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(p.label, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = planeColor(p).takeIf { p.special != null } ?: Hz.text, modifier = Modifier.width(76.dp), maxLines = 1)
                    Text(p.route ?: p.typeName ?: p.type ?: "", fontSize = 11.sp, color = Hz.muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Fmt.km(p.distKm).substringBefore(" ("), fontSize = 11.sp, color = Hz.text)
                }
            }
        }
    }
}
