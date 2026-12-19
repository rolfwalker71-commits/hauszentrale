package ch.rolfwalker.hauszentrale.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Http
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.Request
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Rain radar of the last two hours from RainViewer (free, no key, radar tiles up to zoom 7). Only map tiles are
 * fetched: they reveal the map area, never the home coordinates, which are drawn locally.
 */
object Radar {
    const val Z = 7
    data class Frame(val time: Long, val path: String)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val frames = MutableStateFlow<List<Frame>>(emptyList())
    private var host = "https://tilecache.rainviewer.com"
    private var loadedAt = 0L
    private val cache = object : LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val loading = HashSet<String>()
    private val failed = HashSet<String>()
    val version = MutableStateFlow(0)

    suspend fun refresh() = withContext(Dispatchers.IO) {
        if (System.currentTimeMillis() - loadedAt < 5 * 60_000 && frames.value.isNotEmpty()) return@withContext
        runCatching {
            val body = Http.client.newCall(Request.Builder().url("https://api.rainviewer.com/public/weather-maps.json").header("User-Agent", Http.USER_AGENT).build())
                .execute().use { if (it.isSuccessful) it.body.string() else null } ?: return@runCatching
            val o = Json.parseToJsonElement(body).jsonObject
            o["host"]?.jsonPrimitive?.content?.let { host = it }
            val past = o["radar"]?.jsonObject?.get("past")?.jsonArray.orEmpty().map {
                val f = it.jsonObject
                Frame(f["time"]!!.jsonPrimitive.long * 1000, f["path"]!!.jsonPrimitive.content)
            }
            if (past.isNotEmpty()) { frames.value = past; loadedAt = System.currentTimeMillis() }
        }
    }

    /**
     * Rain forecast from the MeteoSwiss model ICON-CH1 (Open-Meteo, 15-minute steps) on a fixed grid of 0.2° × 0.15°
     * around the region: the grid points are multiples of the step, so the home coordinates are never sent.
     * One small picture per step; drawn smoothly scaled over the map.
     */
    class Forecast(val times: List<Long>, val lat0: Double, val lat1: Double, val lon0: Double, val lon1: Double, val images: List<ImageBitmap>)
    val forecast = MutableStateFlow<Forecast?>(null)
    private var forecastAt = 0L

    suspend fun refreshForecast(lat: Double, lon: Double) = withContext(Dispatchers.IO) {
        if (System.currentTimeMillis() - forecastAt < 20 * 60_000 && forecast.value != null) return@withContext
        runCatching {
            val la0 = kotlin.math.floor(lat / 0.15) * 0.15 - 0.9; val lo0 = kotlin.math.floor(lon / 0.2) * 0.2 - 2.8
            val rows = 13; val cols = 29
            val lats = (0 until rows).map { Math.round((la0 + it * 0.15) * 100) / 100.0 }
            val lons = (0 until cols).map { Math.round((lo0 + it * 0.2) * 100) / 100.0 }
            val la = lats.flatMap { a -> lons.map { a } }.joinToString(","); val lo = lats.flatMap { lons }.joinToString(",")
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$la&longitude=$lo&minutely_15=precipitation&models=meteoswiss_icon_ch1&forecast_minutely_15=16&timezone=UTC"
            val body = Http.client.newCall(Request.Builder().url(url).header("User-Agent", Http.USER_AGENT).build()).execute().use { if (it.isSuccessful) it.body.string() else null } ?: return@runCatching
            val arr = Json.parseToJsonElement(body).jsonArray
            if (arr.size != rows * cols) return@runCatching
            val times = arr[0].jsonObject["minutely_15"]!!.jsonObject["time"]!!.jsonArray.map {
                java.time.LocalDateTime.parse(it.jsonPrimitive.content).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
            }
            val vals = arr.map { o -> o.jsonObject["minutely_15"]!!.jsonObject["precipitation"]!!.jsonArray.map { it.jsonPrimitive.content.toDoubleOrNull() ?: 0.0 } }
            val images = times.indices.map { t ->
                val bmp = android.graphics.Bitmap.createBitmap(cols, rows, android.graphics.Bitmap.Config.ARGB_8888)
                for (r in 0 until rows) for (c in 0 until cols) {
                    // picture rows run from north to south
                    bmp.setPixel(c, rows - 1 - r, rainArgb(vals[r * cols + c].getOrElse(t) { 0.0 } * 4))
                }
                bmp.asImageBitmap()
            }
            forecast.value = Forecast(times, lats.first(), lats.last(), lons.first(), lons.last(), images)
            forecastAt = System.currentTimeMillis()
        }
    }

    /** mm per hour → colour like the radar: light blue, blue, yellow, orange, magenta. */
    private fun rainArgb(mmh: Double): Int = when {
        mmh < 0.1 -> 0x00000000
        mmh < 0.5 -> 0x9988DDEE.toInt()
        mmh < 1.5 -> 0xBB33AADD.toInt()
        mmh < 4.0 -> 0xCC0077BB.toInt()
        mmh < 8.0 -> 0xDDFFDD00.toInt()
        mmh < 16.0 -> 0xDDFF6600.toInt()
        else -> 0xDDC10087.toInt()
    }

    fun tile(f: Frame, x: Int, y: Int): ImageBitmap? {
        val url = "$host${f.path}/256/$Z/$x/$y/2/1_1.png"
        cache.get(url)?.let { return it }
        synchronized(loading) { if (url in loading || url in failed) return null; loading += url }
        scope.launch {
            val img = runCatching {
                Http.client.newCall(Request.Builder().url(url).header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
                    if (r.isSuccessful) BitmapFactory.decodeStream(r.body.byteStream())?.asImageBitmap() else null
                }
            }.getOrNull()
            synchronized(loading) { loading -= url; if (img == null) failed += url }
            if (img != null) { cache.put(url, img); version.value++ }
        }
        return null
    }
}

/** One picture of the loop: a radar frame of the past or a forecast step. */
private data class Step(val time: Long, val frame: Radar.Frame? = null, val fc: Int? = null)

/** Radar box: base map, rain of the last two hours and the forecast of the next three as a calm loop, home marked locally. */
@Composable
fun RadarBox(tv: Boolean, modifier: Modifier) {
    val frames by Radar.frames.collectAsState()
    val fc by Radar.forecast.collectAsState()
    val rv by Radar.version.collectAsState()
    val mv by MapTiles.version.collectAsState()
    val lat = Settings.weatherLat; val lon = Settings.weatherLon
    LaunchedEffect(Unit) { while (true) { Radar.refresh(); Radar.refreshForecast(lat, lon); delay(5 * 60_000) } }
    val steps = remember(frames, fc) {
        val past = frames.map { Step(it.time, frame = it) }
        val last = past.lastOrNull()?.time ?: System.currentTimeMillis()
        val ahead = fc?.times?.withIndex()?.filter { it.value > last }?.take(12)?.map { Step(it.value, fc = it.index) }.orEmpty()
        past + ahead
    }
    val lastPast = steps.indexOfLast { it.frame != null }
    var idx by remember { mutableIntStateOf(0) }
    var blend by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(steps.size) {
        if (steps.isEmpty()) return@LaunchedEffect
        // calm loop: each picture stays a moment, then flows into the next; «now» and the end stay longer
        while (true) {
            for (i in steps.indices) {
                idx = i; blend = 0f
                delay(if (i == lastPast || i == steps.lastIndex) 2_500 else 600)
                androidx.compose.animation.core.animate(0f, 1f, animationSpec = androidx.compose.animation.core.tween(1_200, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { v, _ -> blend = v }
            }
        }
    }
    val cur = steps.getOrNull(idx.coerceAtMost(steps.lastIndex))
    val next = if (steps.isEmpty()) null else steps[(idx.coerceAtMost(steps.lastIndex) + 1) % steps.size]
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Regenradar und Prognose", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted, modifier = Modifier.weight(1f))
            cur?.let {
                val t = Instant.ofEpochMilli(it.time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
                val (txt, col) = when {
                    it.fc != null -> "$t · Prognose" to Hz.blue
                    idx == lastPast -> "$t · neuestes Radarbild" to Hz.accent
                    else -> "$t · Radar" to Hz.text
                }
                Text(txt, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = col)
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(if (tv) 300.dp else 240.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFFDDE3E6))) {
            Canvas(Modifier.matchParentSize()) {
                @Suppress("UNUSED_EXPRESSION") rv; @Suppress("UNUSED_EXPRESSION") mv
                val n = 1 shl Radar.Z
                fun mx(lo: Double) = (lo + 180) / 360 * n
                fun my(la: Double): Double { val r = Math.toRadians(la); return (1 - kotlin.math.ln(kotlin.math.tan(r) + 1 / kotlin.math.cos(r)) / Math.PI) / 2 * n }
                val tx = mx(lon); val ty = my(lat)
                // about 330 km across the box: all of Switzerland
                val tile = size.width / 1.6f
                val ox = size.width / 2 - (tx * tile).toFloat(); val oy = size.height / 2 - (ty * tile).toFloat()
                val x0 = kotlin.math.floor(-ox / tile).toInt(); val x1 = kotlin.math.floor((size.width - ox) / tile).toInt()
                val y0 = kotlin.math.floor(-oy / tile).toInt(); val y1 = kotlin.math.floor((size.height - oy) / tile).toInt()
                val sz = kotlin.math.ceil(tile).toInt() + 1
                val half = kotlin.math.ceil(tile / 2).toInt() + 1
                fun range() = sequence { for (x in x0..x1) for (y in y0..y1) if (y in 0 until n) yield(Triple(x, ((x % n) + n) % n, y)) }
                // base map one zoom step finer than the radar: sharper, smaller lettering
                range().forEach { (x, xx, y) ->
                    for (sx in 0..1) for (sy in 0..1) {
                        val d2 = IntOffset((ox + x * tile + sx * tile / 2).toInt(), (oy + y * tile + sy * tile / 2).toInt())
                        val img = MapTiles.get(Radar.Z + 1, xx * 2 + sx, y * 2 + sy)
                        if (img != null) drawImage(img, dstOffset = d2, dstSize = IntSize(half, half))
                        else MapTiles.get(Radar.Z, xx, y)?.let { b -> drawImage(b, srcOffset = IntOffset(sx * b.width / 2, sy * b.height / 2), srcSize = IntSize(b.width / 2, b.height / 2), dstOffset = d2, dstSize = IntSize(half, half)) }
                    }
                }
                fun drawStep(st: Step, alpha: Float) {
                    if (alpha <= 0f) return
                    st.frame?.let { f ->
                        range().forEach { (x, xx, y) ->
                            Radar.tile(f, xx, y)?.let { drawImage(it, dstOffset = IntOffset((ox + x * tile).toInt(), (oy + y * tile).toInt()), dstSize = IntSize(sz, sz), alpha = 0.7f * alpha) }
                        }
                    }
                    val g = fc; val i = st.fc
                    if (g != null && i != null) {
                        // grid cell centres → picture edges half a step further out
                        val l = (ox + mx(g.lon0 - 0.1) * tile).toFloat(); val rr = (ox + mx(g.lon1 + 0.1) * tile).toFloat()
                        val t = (oy + my(g.lat1 + 0.075) * tile).toFloat(); val b = (oy + my(g.lat0 - 0.075) * tile).toFloat()
                        drawImage(g.images[i], dstOffset = IntOffset(l.toInt(), t.toInt()), dstSize = IntSize((rr - l).toInt(), (b - t).toInt()),
                            alpha = alpha, filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
                    }
                }
                if (cur != null) {
                    // cross-fade: the next picture is loaded ahead and blended in
                    if (next != null) range().forEach { (_, xx, y) -> next.frame?.let { Radar.tile(it, xx, y) } }
                    drawStep(cur, 1f - blend)
                    if (next != null) drawStep(next, blend)
                }
                val c = Offset(size.width / 2, size.height / 2)
                drawCircle(Color.White, 7.dp.toPx(), c)
                drawCircle(Hz.accent, 5.dp.toPx(), c)
                drawCircle(Color(0xFF0B1016), 7.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
            }
            Text("Zuhause", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0B1016),
                modifier = Modifier.align(Alignment.Center).padding(start = 64.dp).background(Color(0xE6FFFFFF), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
            if (steps.isEmpty()) Text("Radar wird geladen …", fontSize = 11.sp, color = Color(0xFF0B1016), modifier = Modifier.align(Alignment.TopStart).padding(8.dp))
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            // timeline: grey = radar, blue = forecast, orange = now shown
            steps.forEachIndexed { i, st ->
                if (i == lastPast + 1) Spacer(Modifier.width(6.dp))
                Box(Modifier.padding(end = 3.dp).width(12.dp).height(4.dp).background(
                    when { i == idx.coerceAtMost(steps.lastIndex) -> Hz.accent; st.fc != null -> Hz.blue.copy(alpha = 0.5f); else -> Color(0x33FFFFFF) }, RoundedCornerShape(2.dp)))
            }
            Spacer(Modifier.weight(1f))
            Text("schwach", fontSize = 9.sp, color = Hz.faint)
            Box(Modifier.padding(horizontal = 5.dp).width(70.dp).height(6.dp).background(
                Brush.horizontalGradient(listOf(Color(0xFF88DDEE), Color(0xFF0099CC), Color(0xFF0077AA), Color(0xFFFFEE00), Color(0xFFFF4400), Color(0xFFC10087))), RoundedCornerShape(3.dp)))
            Text("stark", fontSize = 9.sp, color = Hz.faint)
        }
        Text("Radar: RainViewer (letzte 2 Stunden) · Prognose: MeteoSchweiz ICON-CH1 über Open-Meteo (nächste 3 Stunden) · Karte: Esri, HERE, Garmin, © OpenStreetMap-Mitwirkende",
            fontSize = 9.sp, color = Hz.faint, modifier = Modifier.padding(top = 3.dp))
    }
}
