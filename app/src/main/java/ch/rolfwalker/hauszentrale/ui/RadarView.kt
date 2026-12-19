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

/** Radar box: base map, rain of the last two hours as a loop, home marked locally. */
@Composable
fun RadarBox(tv: Boolean, modifier: Modifier) {
    val frames by Radar.frames.collectAsState()
    val rv by Radar.version.collectAsState()
    val mv by MapTiles.version.collectAsState()
    LaunchedEffect(Unit) { while (true) { Radar.refresh(); delay(5 * 60_000) } }
    var idx by remember { mutableIntStateOf(Int.MAX_VALUE) }
    LaunchedEffect(frames.size) {
        if (frames.isEmpty()) return@LaunchedEffect
        // loop: one frame each 0.5 s, the newest stays 2.5 s
        while (true) {
            for (i in frames.indices) { idx = i; delay(if (i == frames.lastIndex) 2_500 else 500) }
        }
    }
    val f = frames.getOrNull(idx.coerceAtMost(frames.lastIndex))
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Regenradar", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted, modifier = Modifier.weight(1f))
            f?.let {
                val t = Instant.ofEpochMilli(it.time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
                Text(if (it == frames.last()) "$t · neuestes Bild" else t, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (it == frames.last()) Hz.accent else Hz.text)
            }
        }
        Spacer(Modifier.height(6.dp))
        val lat = Settings.weatherLat; val lon = Settings.weatherLon
        Box(Modifier.fillMaxWidth().height(if (tv) 300.dp else 240.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFFDDE3E6))) {
            Canvas(Modifier.matchParentSize()) {
                @Suppress("UNUSED_EXPRESSION") rv; @Suppress("UNUSED_EXPRESSION") mv
                val n = 1 shl Radar.Z
                val tx = (lon + 180) / 360 * n
                val r = Math.toRadians(lat)
                val ty = (1 - kotlin.math.ln(kotlin.math.tan(r) + 1 / kotlin.math.cos(r)) / Math.PI) / 2 * n
                // about 330 km across the box: all of Switzerland
                val tile = size.width / 1.6f
                val ox = size.width / 2 - (tx * tile).toFloat(); val oy = size.height / 2 - (ty * tile).toFloat()
                val x0 = kotlin.math.floor(-ox / tile).toInt(); val x1 = kotlin.math.floor((size.width - ox) / tile).toInt()
                val y0 = kotlin.math.floor(-oy / tile).toInt(); val y1 = kotlin.math.floor((size.height - oy) / tile).toInt()
                val sz = kotlin.math.ceil(tile).toInt() + 1
                for (x in x0..x1) for (y in y0..y1) {
                    if (y !in 0 until n) continue
                    val xx = ((x % n) + n) % n
                    val dst = IntOffset((ox + x * tile).toInt(), (oy + y * tile).toInt())
                    // base map one zoom step finer than the radar: sharper, smaller lettering
                    val half = kotlin.math.ceil(tile / 2).toInt() + 1
                    for (sx in 0..1) for (sy in 0..1) {
                        val d2 = IntOffset((ox + x * tile + sx * tile / 2).toInt(), (oy + y * tile + sy * tile / 2).toInt())
                        val img = MapTiles.get(Radar.Z + 1, xx * 2 + sx, y * 2 + sy) ?: MapTiles.get(Radar.Z, xx, y)?.also { b -> drawImage(b, dstOffset = dst, dstSize = IntSize(sz, sz)) }.let { null }
                        img?.let { drawImage(it, dstOffset = d2, dstSize = IntSize(half, half)) }
                    }
                    if (f != null) Radar.tile(f, xx, y)?.let { drawImage(it, dstOffset = dst, dstSize = IntSize(sz, sz), alpha = 0.7f) }
                }
                val c = Offset(size.width / 2, size.height / 2)
                drawCircle(Color.White, 7.dp.toPx(), c)
                drawCircle(Hz.accent, 5.dp.toPx(), c)
                drawCircle(Color(0xFF0B1016), 7.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
            }
            Text("Zuhause", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0B1016),
                modifier = Modifier.align(Alignment.Center).padding(start = 64.dp).background(Color(0xE6FFFFFF), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
            if (frames.isEmpty()) Text("Radar wird geladen …", fontSize = 11.sp, color = Color(0xFF0B1016), modifier = Modifier.align(Alignment.TopStart).padding(8.dp))
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            // timeline of the loop
            frames.forEachIndexed { i, _ ->
                Box(Modifier.padding(end = 3.dp).width(14.dp).height(4.dp).background(if (i == idx.coerceAtMost(frames.lastIndex)) Hz.accent else Color(0x33FFFFFF), RoundedCornerShape(2.dp)))
            }
            Spacer(Modifier.weight(1f))
            Text("schwach", fontSize = 9.sp, color = Hz.faint)
            Box(Modifier.padding(horizontal = 5.dp).width(70.dp).height(6.dp).background(
                Brush.horizontalGradient(listOf(Color(0xFF88DDEE), Color(0xFF0099CC), Color(0xFF0077AA), Color(0xFFFFEE00), Color(0xFFFF4400), Color(0xFFC10087))), RoundedCornerShape(3.dp)))
            Text("stark", fontSize = 9.sp, color = Hz.faint)
        }
        Text("Radar: RainViewer (letzte 2 Stunden) · Karte: National Geographic, Esri", fontSize = 9.sp, color = Hz.faint, modifier = Modifier.padding(top = 3.dp))
    }
}
