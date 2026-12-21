package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Astro
import ch.rolfwalker.hauszentrale.home.Sky
import ch.rolfwalker.hauszentrale.home.Weather
import kotlinx.coroutines.delay
import java.time.Instant
import kotlin.math.abs
import kotlin.math.exp

/** Picture position (image pixels) of a place in the sky, or null outside the view; heights above 8° squeezed into 15° like the moon. */
internal fun skyPixel(alt: Double, az: Double): Offset? {
    val shown = if (alt <= 8) alt else 8 + 7 * (1 - exp(-(alt - 8) / 25))
    val x = ((az - SkyGeo.AZ_LEFT) * SkyGeo.PX_PER_DEG).toFloat()
    val y = (SkyGeo.HORIZON - shown * SkyGeo.PX_PER_DEG).toFloat()
    return if (x in -40f..SkyGeo.IMG_W + 40f) Offset(x, y) else null
}

/**
 * The sun by day, bright stars and planets by night, at their real places over the Bristen, and a light that changes
 * smoothly with the height of the sun between the fixed pictures (golden near the horizon, darker in the dusk).
 * Recomputed once a minute; nothing moves in between, so it costs next to nothing.
 */
@Composable
fun SkyBodies(w: Weather?, mood: Mood, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val skyline = remember { SkyGeo.skyline(ctx) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = System.currentTimeMillis() } }
    val lat = Settings.weatherLat; val lon = Settings.weatherLon
    val t = Instant.ofEpochMilli(now)
    val sun = remember(now / 60_000) { Astro.sun(t, lat, lon) }
    val clear = w?.sky == null || w.sky == Sky.CLEAR || w.sky == Sky.PARTLY
    val night = mood == Mood.NIGHT
    val bodies = remember(now / 60_000, night, clear) {
        if (!night || !clear || sun.first > -6) emptyList()
        else (Astro.planets(t, lat, lon) + Astro.stars(t, lat, lon)).filter { it.alt > 0.5 }
    }
    val tm = rememberCachedMeasurer()
    val label = TextStyle(fontSize = 8.sp, color = Color.White.copy(alpha = 0.55f))
    val planetLabel = TextStyle(fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFFFE9B0).copy(alpha = 0.8f))
    fun ridge(x: Float) = skyline?.getOrNull(x.toInt().coerceIn(0, 1919))?.toFloat() ?: SkyGeo.HORIZON
    Canvas(modifier.fillMaxSize()) {
        val sc = maxOf(size.width / SkyGeo.IMG_W, size.height / SkyGeo.IMG_H)
        val ox = (size.width - SkyGeo.IMG_W * sc) / 2; val oy = (size.height - SkyGeo.IMG_H * sc) / 2
        fun screen(p: Offset) = Offset(ox + p.x * sc, oy + p.y * sc)
        val (sAlt, sAz) = sun
        // light between the pictures: golden around sunrise and sunset, a little darker in the dusk before the night picture
        val gold = (1 - abs(sAlt - 2) / 10).coerceIn(0.0, 1.0).toFloat() * if (clear) 0.22f else 0.08f
        if (!night && gold > 0.01f) {
            val hx = (screen(Offset(((sAz - SkyGeo.AZ_LEFT) * SkyGeo.PX_PER_DEG).toFloat().coerceIn(0f, SkyGeo.IMG_W), SkyGeo.HORIZON)))
            drawRect(Brush.radialGradient(listOf(Color(0xFFFF9A3C).copy(alpha = gold), Color.Transparent), hx, size.width * 0.7f))
        }
        val dusk = ((-sAlt - 1) / 7).coerceIn(0.0, 1.0).toFloat() * 0.28f
        if (!night && dusk > 0.01f) drawRect(Color(0xFF0A1024).copy(alpha = dusk))
        // the sun itself, when it is in the view and above the mountains
        if (!night && clear && sAlt > -1) skyPixel(sAlt, sAz)?.let { p ->
            if (p.y < ridge(p.x) + 6) {
                val c = screen(p); val r = 14f * sc
                drawCircle(Brush.radialGradient(listOf(Color(0xFFFFF1C8).copy(alpha = 0.35f), Color.Transparent), c, r * 9), r * 9, c)
                drawCircle(Color(0xFFFFF6DE), r, c)
            }
        }
        // stars and planets
        bodies.forEach { b ->
            val p = skyPixel(b.alt, b.az) ?: return@forEach
            if (p.y > ridge(p.x) - 3) return@forEach
            val c = screen(p)
            val r = ((2.6 - b.mag * 0.55).coerceIn(0.8, 4.2) * sc * 1.4).toFloat()
            if (b.planet) {
                drawCircle(Brush.radialGradient(listOf(Color(0xFFFFE9B0).copy(alpha = 0.3f), Color.Transparent), c, r * 4), r * 4, c)
                drawCircle(Color(0xFFFFF3D6), r, c)
            } else {
                drawCircle(Color.White.copy(alpha = (0.95 - b.mag * 0.18).coerceIn(0.35, 0.95).toFloat()), r, c)
            }
            if (b.label) {
                val tl = tm.measure(b.name, if (b.planet) planetLabel else label)
                drawText(tl, topLeft = Offset(c.x + r + 4f * sc, c.y - tl.size.height / 2f))
            }
        }
    }
}
