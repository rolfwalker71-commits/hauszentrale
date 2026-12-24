package ch.rolfwalker.hauszentrale.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.home.Flights
import ch.rolfwalker.hauszentrale.home.Plane
import ch.rolfwalker.hauszentrale.net.Http
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Colourful map tiles, worldwide and without a key: Esri World Street Map (warm sand colour, relief, red roads),
 * Rolf's choice of 20.12.2026. A few kept in memory.
 */
object MapTiles {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 128 kB each (RGB 565); at most 20 MB, a full TV screen of the finest tiles. */
    private val cache = object : LruCache<String, ImageBitmap>(20 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 2
    }
    private val loading = HashSet<String>()
    private val failed = HashMap<String, Long>()
    /** Changes when a tile arrived, so the map draws again. */
    val version = MutableStateFlow(0)

    fun get(z: Int, x: Int, y: Int): ImageBitmap? {
        val n = 1 shl z
        if (y !in 0 until n) return null
        val xx = ((x % n) + n) % n
        val key = "$z/$xx/$y"
        cache.get(key)?.let { return it }
        synchronized(loading) {
            if (key in loading || (failed[key]?.let { System.currentTimeMillis() - it < 60_000 } == true)) return null
            loading += key
        }
        scope.launch {
            fun load(url: String): Pair<Int, ImageBitmap?> = runCatching {
                Http.client.newCall(Request.Builder().url(url).header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
                    r.code to if (!r.isSuccessful) null
                    else BitmapFactory.decodeStream(r.body.byteStream(), null, BitmapFactory.Options().apply { inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 })?.asImageBitmap()
                }
            }.getOrElse { 0 to null }
            val layer = "World_Street_Map"
            val img = load("https://server.arcgisonline.com/ArcGIS/rest/services/$layer/MapServer/tile/$z/$y/$xx").second
            synchronized(loading) { loading -= key; if (img == null) failed[key] = System.currentTimeMillis() }
            if (img != null) { cache.put(key, img); version.value++ }
        }
        return null
    }

    /** A lower-zoom tile already in memory that covers this one, with the part of it to use. */
    fun fallback(z: Int, x: Int, y: Int): Pair<ImageBitmap, IntArray>? {
        for (up in 1..3) {
            val zz = z - up; if (zz < 0) return null
            val n = 1 shl z
            val xx = ((x % n) + n) % n
            val img = cache.get("$zz/${xx shr up}/${y shr up}") ?: continue
            val part = img.width shr up
            return img to intArrayOf((xx and ((1 shl up) - 1)) * part, (y and ((1 shl up) - 1)) * part, part)
        }
        return null
    }
}

/** Map tiles so that zoom-0 world pixel ([cx], [cy]) lies at (centre, [centreY]); [world]: screen px per world px. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTiles(cx: Double, cy: Double, world: Double, zf: Double, tile: Float, centreY: Float) {
    // the next finer tiles unless barely needed: shown at 0,6 to 1,2 times their size, map text stays readable and sharp
    val z = kotlin.math.ceil(zf - 0.25).toInt().coerceAtLeast(0)
    val tz = tile * 2.0.pow(zf - z) // on-screen size of one tile at zoom z
    val worldZ = 256.0 / (1 shl z) // zoom-0 px per tile
    val x0 = floor((cx - (size.width / 2) / world) / worldZ).toInt(); val x1 = floor((cx + (size.width / 2) / world) / worldZ).toInt()
    val y0 = floor((cy - centreY / world) / worldZ).toInt(); val y1 = floor((cy + (size.height - centreY) / world) / worldZ).toInt()
    val dst = IntSize(kotlin.math.ceil(tz).toInt() + 1, kotlin.math.ceil(tz).toInt() + 1)
    for (ty in y0..y1) for (tx in x0..x1) {
        val at = IntOffset((size.width / 2 + (tx * worldZ - cx) * world).toInt(), (centreY + (ty * worldZ - cy) * world).toInt())
        val img = MapTiles.get(z, tx, ty)
        if (img != null) drawImage(img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height), dstOffset = at, dstSize = dst)
        else MapTiles.fallback(z, tx, ty)?.let { (im, part) ->
            drawImage(im, srcOffset = IntOffset(part[0], part[1]), srcSize = IntSize(part[2], part[2]), dstOffset = at, dstSize = dst)
        }
    }
}

/** On the bright maps: ordinary aircraft dark instead of white. */
internal fun mapColor(p: Plane): Color = planeColor(p).let { if (it == Color.White) Color(0xFF0B1016) else it }

/** Text with a light halo, readable on the bright map. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.chip(t: androidx.compose.ui.text.TextLayoutResult, at: Offset, bg: Color = Color(0xE6FFFFFF)) {
    val pad = 3.dp.toPx()
    drawRoundRect(bg, Offset(at.x - pad, at.y - pad / 2), androidx.compose.ui.geometry.Size(t.size.width + 2 * pad, t.size.height + pad), androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
    drawText(t, topLeft = at)
}

/** Zoom steps of the maps: three steps double the scale (1 exactly included). */
internal val ZOOMS: List<Float> = (-5..12).map { 2.0.pow(it / 3.0).toFloat() }.map { if (kotlin.math.abs(it - 1f) < 0.001f) 1f else it }
internal fun zoomStep(z: Float, up: Boolean, max: Float = ZOOMS.last(), min: Float = ZOOMS.first()): Float {
    val i = ZOOMS.indices.minBy { kotlin.math.abs(ZOOMS[it] - z) }
    return ZOOMS[(i + if (up) 1 else -1).coerceIn(0, ZOOMS.size - 1)].coerceIn(min, max)
}

internal object Merc {
    /** World pixel at zoom 0 (256 wide). */
    fun x(lon: Double) = (lon + 180) / 360 * 256
    fun y(lat: Double): Double {
        val l = Math.toRadians(lat.coerceIn(-85.0, 85.0))
        return (1 - ln(tan(l) + 1 / cos(l)) / PI) / 2 * 256
    }
}

/** Great-circle distance in km. */
private fun gcKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
    val dp = p2 - p1; val dl = Math.toRadians(lon2 - lon1)
    val a = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
    return 2 * 6371.0 * asin(sqrt(a.coerceIn(0.0, 1.0)))
}

/** Points along the great circle, for the rest of the route. */
private fun gcPath(lat1: Double, lon1: Double, lat2: Double, lon2: Double, n: Int = 32): List<Pair<Double, Double>> {
    val p1 = Math.toRadians(lat1); val l1 = Math.toRadians(lon1); val p2 = Math.toRadians(lat2); val l2 = Math.toRadians(lon2)
    val d = gcKm(lat1, lon1, lat2, lon2) / 6371.0
    if (d < 1e-6) return listOf(lat1 to lon1)
    return (0..n).map { i ->
        val f = i.toDouble() / n
        val a = sin((1 - f) * d) / sin(d); val b = sin(f * d) / sin(d)
        val x = a * cos(p1) * cos(l1) + b * cos(p2) * cos(l2)
        val y = a * cos(p1) * sin(l1) + b * cos(p2) * sin(l2)
        val z = a * sin(p1) + b * sin(p2)
        Math.toDegrees(atan2(z, sqrt(x * x + y * y))) to Math.toDegrees(atan2(y, x))
    }
}

/**
 * One flight on a large map, followed until it lands: live from the home data while it is near, then from the
 * server's worldwide lookup every 10 s. The details have their own column on the left (upright phone: below the map),
 * so nothing lies over the map while zooming.
 */
@Composable
fun FlightFollow(start: Plane, tv: Boolean, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    val hex = start.hex
    var plane by remember { mutableStateOf(start) }
    var seenAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var trail by remember { mutableStateOf(listOf(start.lat to start.lon)) }
    /** Height over time (ms to metres), for the profile. */
    var heights by remember { mutableStateOf(listOfNotNull(start.altM?.let { System.currentTimeMillis() to it })) }
    var error by remember { mutableStateOf<String?>(null) }
    /** 0: whole route; above: closer around the aircraft, below: further out (zoom levels). */
    var delta by remember { mutableStateOf(0) }
    val home by Flights.state.collectAsStateWithLifecycle()
    val clock = rememberFrameClock()
    val tiles by MapTiles.version.collectAsStateWithLifecycle()

    fun take(p: Plane, at: Long) {
        // keep what the live list knew about the route when the worldwide lookup has none
        plane = if (p.routeDoubt != null) p else p.copy(
            from = p.from ?: plane.from, to = p.to ?: plane.to, fromName = p.fromName ?: plane.fromName, toName = p.toName ?: plane.toName,
            fromLat = p.fromLat ?: plane.fromLat, fromLon = p.fromLon ?: plane.fromLon, toLat = p.toLat ?: plane.toLat, toLon = p.toLon ?: plane.toLon,
            airline = p.airline ?: plane.airline, airlineIcao = p.airlineIcao ?: plane.airlineIcao, airlineLogo = p.airlineLogo ?: plane.airlineLogo,
            airlineColor = p.airlineColor ?: plane.airlineColor, flight = p.flight ?: plane.flight, typeName = p.typeName ?: plane.typeName,
        )
        seenAt = at
        if (trail.lastOrNull() != (p.lat to p.lon)) trail = (trail + (p.lat to p.lon)).takeLast(3000)
        p.altM?.let { alt -> if (at > (heights.lastOrNull()?.first ?: 0L)) heights = (heights + (at to alt)).takeLast(4000) }
        error = null
    }

    // Flightradar24 times, OpenSky history and the sky at its level: only while this view is open (FR24 costs credits)
    var extra by remember { mutableStateOf<ch.rolfwalker.hauszentrale.home.FlightExtra?>(null) }
    LaunchedEffect(hex) {
        delay(1_500) // first the position, so the sky is asked for the right level
        while (true) {
            Flights.extra(plane)?.let { extra = it }
            delay(5 * 60_000)
        }
    }

    LaunchedEffect(hex) {
        runCatching { Flights.track(hex) }.onSuccess { (p, tr, h) ->
            if (tr.size > 1) trail = tr
            if (h.isNotEmpty()) heights = h.sortedBy { it.first }
            p?.let { take(it, System.currentTimeMillis()) }
        }.onFailure { error = it.message }
        while (true) {
            val st = Flights.state.value
            val live = st.planes.firstOrNull { it.hex == hex }
            if (live != null && st.live) { take(live, st.at.takeIf { it > 0 } ?: System.currentTimeMillis()); delay(5_000); continue }
            runCatching { Flights.track(hex) }
                .onSuccess { (p) -> if (p != null) take(p, System.currentTimeMillis()) }
                .onFailure { error = it.message }
            val quiet = System.currentTimeMillis() - seenAt
            delay(if (plane.onGround || quiet > 10 * 60_000) 60_000 else 10_000)
        }
    }

    val p = plane
    val dest = if (p.toLat != null && p.toLon != null) p.toLat to p.toLon else null
    val orig = if (p.fromLat != null && p.fromLon != null) p.fromLat to p.fromLon else null
    val leftKm = dest?.let { gcKm(p.lat, p.lon, it.first, it.second) }
    val quietMin = ((System.currentTimeMillis() - seenAt) / 60_000).toInt()
    val landed = (p.onGround && (leftKm ?: 0.0) < 25) || (quietMin >= 5 && leftKm != null && leftKm < 40 && (p.altM ?: 0.0) < 2_000)

    val fr24 = extra?.eta?.takeIf { extra?.landed == null && !landed }
    val eta = p.speedKmh?.let { v -> if (!landed && !p.onGround && leftKm != null && v > 150) seenAt + (leftKm / v * 3_600_000).toLong() else null }
    // the axis starts at the take-off when the server saw (nearly) the whole flight, otherwise where its data begin
    val takeoff = extra?.takeoff?.takeIf { t -> heights.firstOrNull()?.let { it.first - t in -10 * 60_000L..20 * 60_000L } == true }
    val details: @Composable () -> Unit = { FollowDetails(p, extra, orig, dest, leftKm, landed, quietMin, seenAt, error, fr24, eta, takeoff != null) }
    val profile: @Composable (Modifier) -> Unit = { m -> FlightProfile(heights, takeoff, extra?.runwayTakeoff, extra?.landed, landed, fr24 ?: eta, m) }
    val map: @Composable (Modifier) -> Unit = { m ->
        Box(m.clip(RoundedCornerShape(16.dp)).background(Color(0xFFDDE3E6)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp))) {
            FollowMap(p, seenAt, trail, orig, dest, home.homeLat, home.homeLon, delta, { clock.value }, tiles, Modifier.fillMaxSize())
        }
    }
    val zoomOut = remember { FocusRequester() }
    val panel: @Composable (Modifier, Boolean) -> Unit = { m, side ->
        Column(m.background(Color(0xFF131820), RoundedCornerShape(16.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
            // always the same buttons: none disappears under the focus
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                ActionButton("−", { delta = (delta - 1).coerceAtLeast(-12) }, Modifier.focusRequester(zoomOut))
                ActionButton("+", { delta = (delta + 1).coerceAtMost(30) })
                ActionButton("Strecke", { delta = 0 })
                if (tv) ActionButton("Zurück", onBack)
            }
            Spacer(Modifier.height(if (tv) 8.dp else 6.dp))
            if (side) BoxWithConstraints(Modifier.weight(1f)) {
                // the details keep their height, the profile gets what is left below them
                val most = maxHeight - 70.dp
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxWidth().heightIn(max = most).verticalScroll(rememberScrollState())) { details() }
                    Box(Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp), contentAlignment = Alignment.BottomCenter) { profile(Modifier.fillMaxWidth().heightIn(max = 130.dp).fillMaxHeight()) }
                }
            } else Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                details()
                Spacer(Modifier.height(10.dp))
                profile(Modifier.fillMaxWidth().height(100.dp))
            }
        }
    }
    if (tv) {
        // no page title: flight and airline head the column, the map gets the whole height
        Row(Modifier.fillMaxSize().background(Hz.ground).padding(horizontal = 24.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            panel(Modifier.width(276.dp).fillMaxHeight(), true)
            map(Modifier.weight(1f).fillMaxHeight())
        }
        LaunchedEffect(Unit) { delay(250); runCatching { zoomOut.requestFocus() } }
    } else Page(p.label, onBack, tv) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val maxPanel = maxHeight * 0.45f
            if (maxWidth > maxHeight) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                panel(Modifier.width(276.dp).fillMaxHeight(), true)
                map(Modifier.weight(1f).fillMaxHeight())
            } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                map(Modifier.fillMaxWidth().weight(1f))
                panel(Modifier.fillMaxWidth().heightIn(max = maxPanel), false)
            }
        }
    }
}

@Composable
private fun FollowMap(
    p: Plane, seenAt: Long, trail: List<Pair<Double, Double>>, orig: Pair<Double, Double>?, dest: Pair<Double, Double>?,
    homeLat: Double, homeLon: Double, delta: Int, now: () -> Long, @Suppress("UNUSED_PARAMETER") tiles: Int, modifier: Modifier,
) {
    val tm = rememberCachedMeasurer()
    val label = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
    val home = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Hz.accent)
    val credit = TextStyle(fontSize = 7.5.sp, color = Color(0xFF3A4450))
    Canvas(modifier) {
        val (la, lo) = SkyGeo.now(p, (now() - seenAt) / 1000.0)
        // one 256-pixel tile on 160 dp: nearly sharp on the TV, few enough tiles for the memory
        val tile = 160.dp.toPx()
        // what has to be seen: the aircraft and, for the whole route, the destination and the recent trail
        val pts = buildList {
            add(la to lo)
            if (delta <= 0) { dest?.let { add(it) }; addAll(trail.takeLast(60)) }
        }
        val minX = pts.minOf { Merc.x(it.second) }; val maxX = pts.maxOf { Merc.x(it.second) }
        val minY = pts.minOf { Merc.y(it.first) }; val maxY = pts.maxOf { Merc.y(it.first) }
        val availW = size.width * 0.82f; val availH = size.height * 0.8f
        val spanX = (maxX - minX).coerceAtLeast(1e-6); val spanY = (maxY - minY).coerceAtLeast(1e-6)
        val fit = if (pts.size == 1) 8.0 else minOf(log2(availW * 256 / (tile * spanX)), log2(availH * 256 / (tile * spanY))).coerceIn(2.0, 9.0)
        // a third of a zoom level per step
        val zf = (fit + delta / 3.0).coerceIn(1.0, 16.0)
        val z = floor(zf).toInt()
        val world = tile * 2.0.pow(zf) / 256 // screen px per zoom-0 world px
        // zoomed in: the aircraft in the middle
        val cx = if (delta > 0) Merc.x(lo) else (minX + maxX) / 2; val cy = if (delta > 0) Merc.y(la) else (minY + maxY) / 2
        val centreY = size.height / 2
        fun screen(lat: Double, lon: Double) = Offset((size.width / 2 + (Merc.x(lon) - cx) * world).toFloat(), (centreY + (Merc.y(lat) - cy) * world).toFloat())

        drawTiles(cx, cy, world, zf, tile, centreY)

        val col = mapColor(p)
        // the house
        val origin = orig?.let { screen(it.first, it.second) }
        if (homeLat != 0.0) {
            val h = screen(homeLat, homeLon)
            if (origin == null || (origin - h).getDistance() > 40.dp.toPx())
            { drawCircle(Hz.accent, 4.5.dp.toPx(), h); chip(tm.measure("Zuhause", home.copy(color = Color(0xFFB4530A))), Offset(h.x + 8.dp.toPx(), h.y - 6.dp.toPx())) }
        }
        // rest of the route: dashed great circle to the destination
        dest?.let { (dl, dn) ->
            val path = Path()
            gcPath(la, lo, dl, dn).forEachIndexed { i, (a, b) -> val q = screen(a, b); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
            drawPath(path, Color(0xFF1D2733).copy(alpha = 0.75f), style = Stroke(1.8.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)), cap = StrokeCap.Round))
        }
        // flown so far
        if (trail.size > 1) {
            val path = Path()
            trail.forEachIndexed { i, (a, b) -> val q = screen(a, b); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
            path.lineTo(screen(la, lo).x, screen(la, lo).y)
            // dark with a light edge: orange drowns among the orange roads of the map
            val round = androidx.compose.ui.graphics.StrokeJoin.Round
            drawPath(path, Color.White.copy(alpha = 0.85f), style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = round))
            drawPath(path, Color(0xFF101822), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = round))
        }
        // airports
        fun airport(at: Pair<Double, Double>, code: String?, filled: Boolean) {
            val o = screen(at.first, at.second)
            drawCircle(Color(0xFF0B8A80), 5.dp.toPx(), o, style = if (filled) androidx.compose.ui.graphics.drawscope.Fill else Stroke(2.dp.toPx()))
            code?.let { chip(tm.measure(it, label.copy(color = Color(0xFF0B6E66))), Offset(o.x + 9.dp.toPx(), o.y - 7.dp.toPx())) }
        }
        orig?.let { airport(it, p.from, false) }
        dest?.let { airport(it, p.to, true) }
        // the aircraft
        val o = screen(la, lo)
        drawPlane(o, (p.track ?: 0.0).toFloat(), 20.dp.toPx(), if (p.onGround) col.copy(alpha = 0.6f) else col, p.helicopter)
        tm.measure("Karte: Esri, HERE, Garmin, USGS, © OpenStreetMap-Mitwirkende · Flugdaten: eigener Überflug-Server, Zeiten Flightradar24, frühere Flüge OpenSky, Wetter Open-Meteo", credit, (size.width - 20.dp.toPx()).toInt()).let { c ->
            chip(c, Offset(10.dp.toPx(), size.height - c.size.height - 6.dp.toPx()), Color(0xB3FFFFFF))
        }
    }
}

@Composable
private fun FollowDetails(
    p: Plane, x: ch.rolfwalker.hauszentrale.home.FlightExtra?, orig: Pair<Double, Double>?, dest: Pair<Double, Double>?, leftKm: Double?, landed: Boolean, quietMin: Int, seenAt: Long,
    error: String?, fr24: Long?, eta: Long?, startInProfile: Boolean,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        AirlineBadge(p, 40.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(p.label, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 22.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            p.airline?.takeIf { it != p.label }?.let { Text(it, fontSize = 12.sp, lineHeight = 14.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
    Spacer(Modifier.height(6.dp))
    val status = when {
        x?.landed != null -> "Gelandet ${Fmt.clock(x.landed)}" + (x.runwayLanded?.let { " · Piste $it" } ?: "")
        landed -> "Gelandet" + (p.toName?.let { " in $it" } ?: "")
        p.onGround -> "Am Boden"
        quietMin >= 2 -> "Kein Signal seit ${Fmt.clock(seenAt)}"
        error != null && quietMin >= 1 -> error
        else -> "Live · ${Fmt.clock(seenAt)}"
    }
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        p.special?.let { Text(it, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, color = planeColor(p)) }
        Text(status, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, color = if (landed) Hz.teal else if (quietMin >= 2) Hz.warnText else Hz.muted)
    }
    Text(listOfNotNull(p.typeName ?: p.type, p.reg, p.callsign?.takeIf { it != p.label }).joinToString(" · "), fontSize = 11.sp, lineHeight = 13.sp, color = Hz.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)

    Spacer(Modifier.height(8.dp))
    if (p.fromName != null || p.toName != null) {
        RouteEnd(p.from, p.fromName)
        if (orig != null && dest != null) {
            val done = gcKm(orig.first, orig.second, p.lat, p.lon)
            val frac = if (landed) 1f else (done / (done + (leftKm ?: 0.0)).coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f)
            Box(Modifier.padding(vertical = 5.dp).fillMaxWidth().height(5.dp).background(Color.White.copy(alpha = 0.12f), RoundedCornerShape(3.dp))) {
                Box(Modifier.fillMaxWidth(frac).height(5.dp).background(Hz.accent, RoundedCornerShape(3.dp)))
            }
        }
        RouteEnd(p.to, p.toName)
    } else Text(
        p.routeDoubt?.let { "Strecke unklar: die Datenbank nennt $it, das passt nicht zu diesem Flug" } ?: "Strecke unbekannt",
        fontSize = 12.sp, lineHeight = 14.sp, color = Hz.text,
    )

    Spacer(Modifier.height(8.dp))
    val speed = p.speedKmh
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("Höhe", if (p.onGround) "am Boden" else p.altM?.let { Fmt.altitude(it) } ?: "–", Modifier.weight(1f))
            Stat("Tempo", speed?.let { Fmt.speed(it) } ?: "–", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("Steigen", p.vrateMs?.let { v -> if (kotlin.math.abs(v) < 1) "gleich" else (if (v > 0) "↑ " else "↓ ") + "${Math.round(kotlin.math.abs(v) * 60)} m/min" } ?: "–", Modifier.weight(1f))
            Stat("Kurs", p.track?.let { "${Math.round(it) % 360}° ${compassName(it)}" } ?: "–", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("Noch", leftKm?.let { if (landed) "–" else Fmt.km(it) } ?: "–", Modifier.weight(1f))
            Stat(if (fr24 != null) "Ankunft FR24" else "Ankunft ca.", fr24?.let { Fmt.clock(it) } ?: eta?.let { Fmt.clock(it) } ?: if (landed || x?.landed != null) "gelandet" else "–", Modifier.weight(1f), highlight = fr24 != null)
        }
    }
    if (x != null) ExtraLines(x, startInProfile)
}

@Composable
private fun RouteEnd(code: String?, name: String?) = Row(verticalAlignment = Alignment.CenterVertically) {
    code?.let { Text(it, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = Hz.accent, modifier = Modifier.width(42.dp)) }
    Text(name ?: "unbekannt", fontSize = 13.sp, lineHeight = 16.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Take-off and diversion (Flightradar24), contrails and clouds (Open-Meteo), earlier flights (OpenSky). */
@Composable
private fun ExtraLines(x: ch.rolfwalker.hauszentrale.home.FlightExtra, startInProfile: Boolean) {
    val facts = buildList {
        if (!startInProfile) x.takeoff?.let { add("Gestartet ${Fmt.clock(it)}" + (x.runwayTakeoff?.let { r -> ", Piste $r" } ?: "")) }
        x.toActual?.let { add("Umgeleitet nach $it" + (x.to?.let { t -> " statt $t" } ?: "")) }
        x.contrail?.let { c ->
            val t = x.tempC?.let { t -> " (${if (t < 0) "−" else ""}${kotlin.math.abs(t)} °C, ${Math.round(t * 9 / 5.0 + 32).toString().replace("-", "−")} °F)" } ?: ""
            add(when (c) { "persistent" -> "Kondensstreifen bleibt"; "short" -> "Kondensstreifen kurz"; else -> "Kein Kondensstreifen" } + t)
        }
        if (x.contrail != null) {
            val cover = maxOf(x.cloudsLow, x.cloudsMid)
            add("Sicht von unten: " + when { cover >= 85 -> "verdeckt"; cover >= 50 -> "teilweise"; else -> "frei" })
        }
    }
    if (facts.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        facts.forEach { Text(it, fontSize = 11.5.sp, lineHeight = 14.sp, color = Hz.text, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
    // earlier legs: the current one is already on screen
    val past = x.history.filter { it.arrived > 0 && System.currentTimeMillis() - it.arrived > 20 * 60_000 }.take(4)
    if (past.isNotEmpty()) {
        val today = java.time.LocalDate.now()
        fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate().let { if (it == today) "" else "gestern " }
        Spacer(Modifier.height(4.dp))
        Text("Vorher", fontSize = 11.sp, lineHeight = 14.sp, color = Hz.muted)
        past.chunked(2).forEach { two -> Text(two.joinToString("  ·  ") { "${day(it.departed)}${Fmt.clock(it.departed)} ${it.from ?: "?"}–${it.to ?: "?"}" }, fontSize = 11.sp, lineHeight = 14.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** One value; the US unit in brackets goes small behind it. */
@Composable
private fun Stat(title: String, value: String, modifier: Modifier, highlight: Boolean = false) {
    Column(modifier) {
        Text(title, fontSize = 10.5.sp, lineHeight = 12.sp, color = Hz.muted)
        Row {
            Text(value.substringBefore(" ("), fontFamily = Grotesk, fontSize = 17.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, color = if (highlight) Hz.accent else Hz.text, maxLines = 1, modifier = Modifier.alignByBaseline())
            if (" (" in value) Text(value.substringAfter(" (").removeSuffix(")"), fontSize = 10.sp, color = Hz.muted, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 4.dp).alignByBaseline())
        }
    }
}

/**
 * The height over the time of the flight. The axis runs from the take-off (or the first known point) to the expected
 * arrival, so the profile grows to the right while the aircraft flies; without an arrival time it ends at the aircraft.
 */
@Composable
private fun FlightProfile(heights: List<Pair<Long, Double>>, takeoff: Long?, runway: String?, landedAt: Long?, landed: Boolean, eta: Long?, modifier: Modifier) {
    val tm = rememberCachedMeasurer()
    val small = TextStyle(fontSize = 10.sp, color = Hz.muted)
    val head = TextStyle(fontSize = 10.5.sp, color = Hz.muted)
    Canvas(modifier) {
        val title = tm.measure("Flugprofil", head)
        drawText(title, topLeft = Offset.Zero)
        val first = heights.firstOrNull()
        val last = heights.lastOrNull()
        if (first == null || last == null) {
            val t = tm.measure("noch keine Höhe bekannt", small)
            drawText(t, topLeft = Offset(size.width - t.size.width, 0f)); return@Canvas
        }
        val top = heights.maxOf { it.second }
        tm.measure("höchstens " + Fmt.altitude(top), small).let { drawText(it, topLeft = Offset(size.width - it.size.width, 0f)) }
        val start = minOf(takeoff ?: first.first, first.first)
        val end = maxOf((if (landed || landedAt != null) landedAt else eta) ?: last.first, last.first, start + 60_000)
        val from = tm.measure(if (takeoff != null) "Start ${Fmt.clock(takeoff)}" + (runway?.let { ", Piste $it" } ?: "") else "ab ${Fmt.clock(start)}", small)
        val until = tm.measure(when { landed || landedAt != null -> "Gelandet ${Fmt.clock(end)}"; eta != null -> "Ankunft ${Fmt.clock(end)}"; else -> Fmt.clock(end) }, small)
        val y0 = size.height - from.size.height - 2.dp.toPx()
        val y1 = title.size.height + 5.dp.toPx()
        drawText(from, topLeft = Offset(0f, size.height - from.size.height))
        drawText(until, topLeft = Offset(size.width - until.size.width, size.height - until.size.height))
        val scale = maxOf(top, 1000.0)
        fun at(t: Long, h: Double) = Offset(((t - start).toDouble() / (end - start) * size.width).toFloat(), (y0 - (h.coerceAtLeast(0.0) / scale) * (y0 - y1)).toFloat())
        drawLine(Color.White.copy(alpha = 0.10f), Offset(0f, y1), Offset(size.width, y1), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        drawLine(Color.White.copy(alpha = 0.25f), Offset(0f, y0), Offset(size.width, y0), 1.dp.toPx())
        // at most one point per two pixels
        val step = (heights.size / (size.width / 2)).toInt().coerceAtLeast(1)
        val pts = heights.filterIndexed { i, _ -> i % step == 0 || i == heights.lastIndex }.map { at(it.first, it.second) }
        val line = Path().apply { pts.forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }
        val area = Path().apply { addPath(line); lineTo(pts.last().x, y0); lineTo(pts.first().x, y0); close() }
        drawPath(area, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Hz.accent.copy(alpha = 0.45f), Hz.accent.copy(alpha = 0.08f)), y1, y0))
        drawPath(line, Hz.accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        val o = pts.last().let { Offset(it.x.coerceIn(3.dp.toPx(), size.width - 3.dp.toPx()), it.y) }
        drawCircle(Color.White, 3.5.dp.toPx(), o)
    }
}

/**
 * All aircraft around another place (an airport) on the dark world map: the place in the middle, the server's circle,
 * short trails and labels; around the house too (Swisstopo), the relief map stays as an alternative.
 */
@Composable
fun AreaMap(st: ch.rolfwalker.hauszentrale.home.FlightState, selected: String?, now: () -> Long, motion: PlaneMotion, zoom: Float, modifier: Modifier) {
    val tm = rememberCachedMeasurer()
    val tiles by MapTiles.version.collectAsStateWithLifecycle()
    val planeName = TextStyle(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
    val planeSub = TextStyle(fontSize = 8.sp, color = Hz.muted)
    val place = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Hz.teal)
    val credit = TextStyle(fontSize = 7.5.sp, color = Color(0xFF3A4450))
    Canvas(modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFFDDE3E6)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp))) {
        @Suppress("UNUSED_EXPRESSION") tiles
        val isHome = st.area == null
        val a = st.area ?: ch.rolfwalker.hauszentrale.home.Flights.Area(
            "Zuhause", if (st.homeLat != 0.0) st.homeLat else SkyGeo.EYE_LAT, if (st.homeLon != 0.0) st.homeLon else SkyGeo.EYE_LON,
        )
        val t = now()
        val sel = st.planes.firstOrNull { it.hex == selected }
        val (clat, clon) = if (zoom > 1f && sel != null) motion.pos(sel, t) else a.lat to a.lon
        val tile = 160.dp.toPx()
        // the radius plus a margin fits the shorter side
        val spanKm = st.radiusKm.coerceAtLeast(10.0) * 2.15 / zoom
        val mPerWorldPx = 40_075_016.0 * cos(Math.toRadians(clat)) / 256
        val world = (minOf(size.width, size.height) / (spanKm * 1000 / mPerWorldPx))
        val zf = log2(world * 256 / tile).coerceIn(2.0, 16.0)
        val w = tile * 2.0.pow(zf) / 256
        val cx = Merc.x(clon); val cy = Merc.y(clat)
        val cY = size.height / 2
        fun at(lat: Double, lon: Double) = Offset((size.width / 2 + (Merc.x(lon) - cx) * w).toFloat(), (cY + (Merc.y(lat) - cy) * w).toFloat())
        drawTiles(cx, cy, w, zf, tile, cY)
        val c = at(a.lat, a.lon)
        val rPx = (st.radiusKm * 1000 / mPerWorldPx * w).toFloat()
        drawCircle(Color(0xFF1D2733).copy(alpha = 0.45f), rPx, c, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))))
        val markCol = if (isHome) Hz.accent else Color(0xFF0B8A80)
        drawCircle(markCol.copy(alpha = 0.3f), 10.dp.toPx(), c)
        drawCircle(markCol, 5.dp.toPx(), c)
        chip(tm.measure(a.name, place.copy(color = if (isHome) Color(0xFFB4530A) else Color(0xFF0B6E66))), Offset(c.x + 11.dp.toPx(), c.y - 7.dp.toPx()))
        val crowded = st.planes.size > 25 && zoom <= 1f
        st.planes.forEach { p ->
            val col = mapColor(p)
            val (la, lo) = motion.pos(p, t)
            val o = at(la, lo)
            val trail = st.trails[p.hex].orEmpty()
            if (trail.size > 1) {
                val path = Path()
                trail.forEachIndexed { i, (x, y) -> val q = at(x, y); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
                path.lineTo(o.x, o.y)
                drawPath(path, col.copy(alpha = 0.75f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
            if (o.x < -20 || o.y < -20 || o.x > size.width + 20 || o.y > size.height + 20) return@forEach
            val isSel = p.hex == selected
            if (isSel) drawCircle(Hz.accent, 19.dp.toPx(), o, style = Stroke(3.dp.toPx()))
            drawPlane(o, motion.track(p, t).toFloat(), (if (isSel) 15f else 14f).dp.toPx(), if (p.onGround) col.copy(alpha = 0.55f) else col, p.helicopter)
            if (!crowded || isSel || p.special != null) {
                val t1 = tm.measure(p.label, planeName)
                val sub = if (p.onGround) "am Boden" else p.altM?.let { Fmt.altitude(it).substringBefore(" (") } ?: ""
                val t2 = tm.measure(listOf(sub, p.to?.let { "→ $it" } ?: "").filter { it.isNotEmpty() }.joinToString(" · "), planeSub)
                val pad = 4.dp.toPx()
                val bw = maxOf(t1.size.width, t2.size.width) + 2 * pad; val bh = (t1.size.height + t2.size.height).toFloat() + pad
                val left = (o.x + 20.dp.toPx()).coerceAtMost(size.width - bw - 2); val top = o.y - bh / 2
                drawRoundRect(Color(0xE6131820), Offset(left, top), androidx.compose.ui.geometry.Size(bw, bh), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
                drawText(t1, topLeft = Offset(left + pad, top + pad / 2))
                drawText(t2, topLeft = Offset(left + pad, top + pad / 2 + t1.size.height))
            }
        }
        chip(tm.measure("Karte: Esri, HERE, Garmin, USGS, © OpenStreetMap-Mitwirkende · Flugdaten: eigener Überflug-Server", credit), Offset(10.dp.toPx(), size.height - 16.dp.toPx()), Color(0xB3FFFFFF))
    }
}
