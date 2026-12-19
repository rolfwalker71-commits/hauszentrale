package ch.rolfwalker.hauszentrale.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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

/** Dark map tiles (Esri World Dark Gray, base and labels, no key needed); a few kept in memory. */
object MapTiles {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 128 kB (base, RGB 565) or 256 kB (labels, with transparency) each; at most 16 MB, enough for a full screen of both. */
    private val cache = object : LruCache<String, ImageBitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * (if (key.startsWith("L")) 4 else 2)
    }
    private val loading = HashSet<String>()
    private val failed = HashMap<String, Long>()
    /** Changes when a tile arrived, so the map draws again. */
    val version = MutableStateFlow(0)

    fun get(z: Int, x: Int, y: Int, labels: Boolean = false): ImageBitmap? {
        val n = 1 shl z
        if (y !in 0 until n) return null
        val xx = ((x % n) + n) % n
        val key = (if (labels) "L" else "B") + "$z/$xx/$y"
        cache.get(key)?.let { return it }
        synchronized(loading) {
            if (key in loading || (failed[key]?.let { System.currentTimeMillis() - it < 60_000 } == true)) return null
            loading += key
        }
        scope.launch {
            val layer = if (labels) "World_Dark_Gray_Reference" else "World_Dark_Gray_Base"
            val req = Request.Builder().url("https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/$layer/MapServer/tile/$z/$y/$xx").header("User-Agent", Http.USER_AGENT).build()
            val img = runCatching {
                Http.client.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) null
                    else BitmapFactory.decodeStream(r.body.byteStream(), null, BitmapFactory.Options().apply { inPreferredConfig = if (labels) android.graphics.Bitmap.Config.ARGB_8888 else android.graphics.Bitmap.Config.RGB_565 })?.asImageBitmap()
                }
            }.getOrNull()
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
            val img = cache.get("B$zz/${xx shr up}/${y shr up}") ?: continue
            val part = img.width shr up
            return img to intArrayOf((xx and ((1 shl up) - 1)) * part, (y and ((1 shl up) - 1)) * part, part)
        }
        return null
    }
}

/** Map tiles so that zoom-0 world pixel ([cx], [cy]) lies at (centre, [centreY]); [world]: screen px per world px. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTiles(cx: Double, cy: Double, world: Double, zf: Double, tile: Float, centreY: Float) {
    val z = floor(zf).toInt()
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
        MapTiles.get(z, tx, ty, labels = true)?.let { lb ->
            drawImage(lb, srcOffset = IntOffset.Zero, srcSize = IntSize(lb.width, lb.height), dstOffset = at, dstSize = dst, alpha = 0.8f)
        }
    }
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
 * server's worldwide lookup every 10 s. Details along the bottom.
 */
@Composable
fun FlightFollow(start: Plane, tv: Boolean, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    val hex = start.hex
    var plane by remember { mutableStateOf(start) }
    var seenAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var trail by remember { mutableStateOf(listOf(start.lat to start.lon)) }
    var error by remember { mutableStateOf<String?>(null) }
    var close by remember { mutableStateOf(false) }
    val home by Flights.state.collectAsStateWithLifecycle()
    val clock = rememberFrameClock()
    val tiles by MapTiles.version.collectAsStateWithLifecycle()

    fun take(p: Plane, at: Long) {
        // keep what the live list knew about the route when the worldwide lookup has none
        plane = p.copy(
            from = p.from ?: plane.from, to = p.to ?: plane.to, fromName = p.fromName ?: plane.fromName, toName = p.toName ?: plane.toName,
            fromLat = p.fromLat ?: plane.fromLat, fromLon = p.fromLon ?: plane.fromLon, toLat = p.toLat ?: plane.toLat, toLon = p.toLon ?: plane.toLon,
            airline = p.airline ?: plane.airline, airlineIcao = p.airlineIcao ?: plane.airlineIcao, airlineLogo = p.airlineLogo ?: plane.airlineLogo,
            airlineColor = p.airlineColor ?: plane.airlineColor, flight = p.flight ?: plane.flight, typeName = p.typeName ?: plane.typeName,
        )
        seenAt = at
        if (trail.lastOrNull() != (p.lat to p.lon)) trail = (trail + (p.lat to p.lon)).takeLast(3000)
        error = null
    }

    LaunchedEffect(hex) {
        runCatching { Flights.track(hex) }.onSuccess { (p, tr) ->
            if (tr.size > 1) trail = tr
            p?.let { take(it, System.currentTimeMillis()) }
        }.onFailure { error = it.message }
        while (true) {
            val st = Flights.state.value
            val live = st.planes.firstOrNull { it.hex == hex }
            if (live != null && st.live) { take(live, st.at.takeIf { it > 0 } ?: System.currentTimeMillis()); delay(5_000); continue }
            runCatching { Flights.track(hex) }
                .onSuccess { (p, _) -> if (p != null) take(p, System.currentTimeMillis()) }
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

    Page(p.label + (p.airline?.takeIf { it != p.label }?.let { " · $it" } ?: ""), onBack, tv) {
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).background(Color(0xFF0E1216)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp))) {
            FollowMap(p, seenAt, trail, orig, dest, home.homeLat, home.homeLon, close, { clock.value }, tiles, Modifier.fillMaxSize())
            Row(Modifier.align(Alignment.TopEnd).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(if (close) "Ganze Strecke" else "Näher", { close = !close })
                if (tv) ActionButton("Zurück", onBack)
            }
            FollowDetails(p, orig, dest, leftKm, landed, quietMin, seenAt, error, tv, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp))
        }
    }
}

@Composable
private fun FollowMap(
    p: Plane, seenAt: Long, trail: List<Pair<Double, Double>>, orig: Pair<Double, Double>?, dest: Pair<Double, Double>?,
    homeLat: Double, homeLon: Double, close: Boolean, now: () -> Long, @Suppress("UNUSED_PARAMETER") tiles: Int, modifier: Modifier,
) {
    val tm = rememberCachedMeasurer()
    val label = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
    val home = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Hz.accent)
    val credit = TextStyle(fontSize = 7.5.sp, color = Color.White.copy(alpha = 0.45f))
    Canvas(modifier) {
        val (la, lo) = SkyGeo.now(p, (now() - seenAt) / 1000.0)
        // one 256-pixel tile on 160 dp: nearly sharp on the TV, few enough tiles for the memory
        val tile = 160.dp.toPx()
        // what has to be seen: the aircraft and, for the whole route, the destination and the recent trail
        val pts = buildList {
            add(la to lo)
            if (!close) { dest?.let { add(it) }; addAll(trail.takeLast(60)) }
        }
        val bottomPad = size.height * 0.36f
        val minX = pts.minOf { Merc.x(it.second) }; val maxX = pts.maxOf { Merc.x(it.second) }
        val minY = pts.minOf { Merc.y(it.first) }; val maxY = pts.maxOf { Merc.y(it.first) }
        val availW = size.width * 0.82f; val availH = (size.height - bottomPad) * 0.8f
        val spanX = (maxX - minX).coerceAtLeast(1e-6); val spanY = (maxY - minY).coerceAtLeast(1e-6)
        val zf = if (close) 9.0 else minOf(log2(availW * 256 / (tile * spanX)), log2(availH * 256 / (tile * spanY))).coerceIn(2.0, 9.0)
        val z = floor(zf).toInt()
        val world = tile * 2.0.pow(zf) / 256 // screen px per zoom-0 world px
        val cx = (minX + maxX) / 2; val cy = (minY + maxY) / 2
        val centreY = (size.height - bottomPad) / 2 + 6.dp.toPx()
        fun screen(lat: Double, lon: Double) = Offset((size.width / 2 + (Merc.x(lon) - cx) * world).toFloat(), (centreY + (Merc.y(lat) - cy) * world).toFloat())

        drawTiles(cx, cy, world, zf, tile, centreY)

        val col = planeColor(p)
        // the house
        val origin = orig?.let { screen(it.first, it.second) }
        if (homeLat != 0.0) {
            val h = screen(homeLat, homeLon)
            if (origin == null || (origin - h).getDistance() > 40.dp.toPx())
            { drawCircle(Hz.accent, 4.dp.toPx(), h); drawText(tm.measure("Zuhause", home), topLeft = Offset(h.x + 7.dp.toPx(), h.y - 6.dp.toPx())) }
        }
        // rest of the route: dashed great circle to the destination
        dest?.let { (dl, dn) ->
            val path = Path()
            gcPath(la, lo, dl, dn).forEachIndexed { i, (a, b) -> val q = screen(a, b); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
            drawPath(path, Color.White.copy(alpha = 0.55f), style = Stroke(1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)), cap = StrokeCap.Round))
        }
        // flown so far
        if (trail.size > 1) {
            val path = Path()
            trail.forEachIndexed { i, (a, b) -> val q = screen(a, b); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
            path.lineTo(screen(la, lo).x, screen(la, lo).y)
            drawPath(path, Hz.accent.copy(alpha = 0.9f), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        }
        // airports
        fun airport(at: Pair<Double, Double>, code: String?, filled: Boolean) {
            val o = screen(at.first, at.second)
            drawCircle(Hz.teal, 5.dp.toPx(), o, style = if (filled) androidx.compose.ui.graphics.drawscope.Fill else Stroke(2.dp.toPx()))
            code?.let { drawText(tm.measure(it, label.copy(color = Hz.teal)), topLeft = Offset(o.x + 8.dp.toPx(), o.y - 7.dp.toPx())) }
        }
        orig?.let { airport(it, p.from, false) }
        dest?.let { airport(it, p.to, true) }
        // the aircraft
        val o = screen(la, lo)
        drawCircle(col.copy(alpha = 0.18f), 18.dp.toPx(), o)
        drawPlane(o, (p.track ?: 0.0).toFloat(), 14.dp.toPx(), if (p.onGround) col.copy(alpha = 0.6f) else col, p.helicopter)
        drawText(tm.measure("Karte: Esri, HERE, Garmin, © OpenStreetMap-Mitwirkende · Flugdaten: eigener Überflug-Server", credit), topLeft = Offset(8.dp.toPx(), 6.dp.toPx()))
    }
}

@Composable
private fun FollowDetails(
    p: Plane, orig: Pair<Double, Double>?, dest: Pair<Double, Double>?, leftKm: Double?, landed: Boolean, quietMin: Int, seenAt: Long,
    error: String?, tv: Boolean, modifier: Modifier,
) {
    Column(modifier.background(Color(0xEE131820), RoundedCornerShape(14.dp)).border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AirlineBadge(p, if (tv) 44.dp else 38.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.label, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Hz.text)
                    p.special?.let { Spacer(Modifier.width(8.dp)); Text(it, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = planeColor(p)) }
                }
                val route = when {
                    p.fromName != null || p.toName != null ->
                        "${p.fromName ?: "?"}${p.from?.let { " ($it)" } ?: ""} → ${p.toName ?: "?"}${p.to?.let { " ($it)" } ?: ""}"
                    else -> "Strecke unbekannt"
                }
                Text(route, fontSize = 12.sp, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(p.typeName ?: p.type, p.reg, p.callsign?.takeIf { it != p.label }).joinToString(" · "), fontSize = 11.sp, color = Hz.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val status = when {
                landed -> "Gelandet" + (p.toName?.let { " in $it" } ?: "")
                p.onGround -> "Am Boden"
                quietMin >= 2 -> "Kein Signal seit ${Fmt.clock(seenAt)}"
                error != null && quietMin >= 1 -> error
                else -> "Live · ${Fmt.clock(seenAt)}"
            }
            Text(status, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (landed) Hz.teal else if (quietMin >= 2) Hz.warnText else Hz.muted)
        }
        Spacer(Modifier.height(8.dp))
        val speed = p.speedKmh
        val eta = if (!landed && !p.onGround && leftKm != null && speed != null && speed > 150) seenAt + (leftKm / speed * 3_600_000).toLong() else null
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("Höhe", if (p.onGround) "am Boden" else p.altM?.let { Fmt.altitude(it) } ?: "–", Modifier.weight(1.3f))
            Stat("Tempo", speed?.let { Fmt.speed(it) } ?: "–", Modifier.weight(1.3f))
            Stat("Kurs", p.track?.let { "${Math.round(it) % 360}° ${compassName(it)}" } ?: "–", Modifier.weight(0.8f))
            Stat("Steigen", p.vrateMs?.let { v -> if (kotlin.math.abs(v) < 1) "gleich" else (if (v > 0) "↑ " else "↓ ") + "${Math.round(kotlin.math.abs(v) * 60)} m/min" } ?: "–", Modifier.weight(0.9f))
            Stat("Noch", leftKm?.let { if (landed) "–" else Fmt.km(it).substringBefore(" (") } ?: "–", Modifier.weight(0.9f))
            Stat("Ankunft ca.", eta?.let { Fmt.clock(it) } ?: if (landed) "gelandet" else "–", Modifier.weight(0.9f))
        }
        if (orig != null && dest != null) {
            val done = gcKm(orig.first, orig.second, p.lat, p.lon)
            val frac = if (landed) 1f else (done / (done + (leftKm ?: 0.0)).coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.from ?: "", fontSize = 10.sp, color = Hz.muted)
                Box(Modifier.weight(1f).padding(horizontal = 8.dp).height(5.dp).background(Color.White.copy(alpha = 0.12f), RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxWidth(frac).height(5.dp).background(Hz.accent, RoundedCornerShape(3.dp)))
                }
                Text(p.to ?: "", fontSize = 10.sp, color = Hz.muted)
            }
        }
    }
}

@Composable
private fun Stat(title: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(title, fontSize = 9.sp, color = Hz.faint)
        Text(value, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * All aircraft around another place (an airport) on the dark world map: the place in the middle, the server's circle,
 * short trails and labels. The relief map only covers central Switzerland.
 */
@Composable
fun AreaMap(st: ch.rolfwalker.hauszentrale.home.FlightState, selected: String?, now: () -> Long, motion: PlaneMotion, zoom: Float, modifier: Modifier) {
    val tm = rememberCachedMeasurer()
    val tiles by MapTiles.version.collectAsStateWithLifecycle()
    val planeName = TextStyle(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
    val planeSub = TextStyle(fontSize = 8.sp, color = Hz.muted)
    val place = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Hz.teal)
    val credit = TextStyle(fontSize = 7.5.sp, color = Color.White.copy(alpha = 0.45f))
    Canvas(modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFF0E1216)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp))) {
        @Suppress("UNUSED_EXPRESSION") tiles
        val a = st.area ?: return@Canvas
        val t = now()
        val sel = st.planes.firstOrNull { it.hex == selected }
        val (clat, clon) = if (zoom > 1f && sel != null) motion.pos(sel, t) else a.lat to a.lon
        val tile = 160.dp.toPx()
        // the radius plus a margin fits the shorter side
        val spanKm = st.radiusKm.coerceAtLeast(10.0) * 2.15 / zoom
        val mPerWorldPx = 40_075_016.0 * cos(Math.toRadians(clat)) / 256
        val world = (minOf(size.width, size.height) / (spanKm * 1000 / mPerWorldPx))
        val zf = log2(world * 256 / tile).coerceIn(2.0, 13.0)
        val w = tile * 2.0.pow(zf) / 256
        val cx = Merc.x(clon); val cy = Merc.y(clat)
        val cY = size.height / 2
        fun at(lat: Double, lon: Double) = Offset((size.width / 2 + (Merc.x(lon) - cx) * w).toFloat(), (cY + (Merc.y(lat) - cy) * w).toFloat())
        drawTiles(cx, cy, w, zf, tile, cY)
        val c = at(a.lat, a.lon)
        val rPx = (st.radiusKm * 1000 / mPerWorldPx * w).toFloat()
        drawCircle(Color.White.copy(alpha = 0.25f), rPx, c, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))))
        drawCircle(Hz.teal, 5.dp.toPx(), c)
        drawText(tm.measure(a.name, place), topLeft = Offset(c.x + 8.dp.toPx(), c.y - 7.dp.toPx()))
        val crowded = st.planes.size > 25 && zoom <= 1f
        st.planes.forEach { p ->
            val col = planeColor(p)
            val (la, lo) = motion.pos(p, t)
            val o = at(la, lo)
            val trail = st.trails[p.hex].orEmpty()
            if (trail.size > 1) {
                val path = Path()
                trail.forEachIndexed { i, (x, y) -> val q = at(x, y); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
                path.lineTo(o.x, o.y)
                drawPath(path, col.copy(alpha = 0.4f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
            }
            if (o.x < -20 || o.y < -20 || o.x > size.width + 20 || o.y > size.height + 20) return@forEach
            val isSel = p.hex == selected
            if (isSel) drawCircle(Hz.accent, 13.dp.toPx(), o, style = Stroke(2.dp.toPx()))
            drawPlane(o, motion.track(p, t).toFloat(), (if (isSel) 11f else 9.5f).dp.toPx(), if (p.onGround) col.copy(alpha = 0.45f) else col, p.helicopter)
            if (!crowded || isSel || p.special != null) {
                val t1 = tm.measure(p.label, planeName)
                val sub = if (p.onGround) "am Boden" else p.altM?.let { "${Math.round(it / 100.0) * 100} m" } ?: ""
                val t2 = tm.measure(listOf(sub, p.to?.let { "→ $it" } ?: "").filter { it.isNotEmpty() }.joinToString(" · "), planeSub)
                val pad = 4.dp.toPx()
                val bw = maxOf(t1.size.width, t2.size.width) + 2 * pad; val bh = (t1.size.height + t2.size.height).toFloat() + pad
                val left = (o.x + 12.dp.toPx()).coerceAtMost(size.width - bw - 2); val top = o.y - bh / 2
                drawRoundRect(Color(0xE6131820), Offset(left, top), androidx.compose.ui.geometry.Size(bw, bh), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
                drawText(t1, topLeft = Offset(left + pad, top + pad / 2))
                drawText(t2, topLeft = Offset(left + pad, top + pad / 2 + t1.size.height))
            }
        }
        drawText(tm.measure("Karte: Esri, HERE, Garmin, © OpenStreetMap-Mitwirkende · Flugdaten: eigener Überflug-Server", credit), topLeft = Offset(8.dp.toPx(), size.height - 14.dp.toPx()))
    }
}
