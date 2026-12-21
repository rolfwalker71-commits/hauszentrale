package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import ch.rolfwalker.hauszentrale.home.Sky
import ch.rolfwalker.hauszentrale.home.Weather
import kotlinx.coroutines.delay
import kotlin.math.sin

/**
 * The current weather moving over the landscape: snow, rain, drifting clouds, fog in the valley, föhn clouds over the ridge.
 * Light enough for the box: at most 80 particles, about 20 frames a second, and only the draw phase runs again
 * (no recomposition); Compose stops the frames while an app is in front or the screen is off.
 */
@Composable
fun SkyWeather(w: Weather?, night: Boolean, modifier: Modifier = Modifier) {
    w ?: return
    val hourRain = w.hours.firstOrNull()?.rain ?: 0.0
    val snow = w.sky == Sky.SNOW
    val rain = w.sky == Sky.RAIN || w.sky == Sky.DRIZZLE || w.sky == Sky.STORM
    val flakes = when {
        snow -> if (hourRain >= 1.0) 80 else 55
        rain -> if (w.sky == Sky.DRIZZLE) 30 else if (hourRain >= 2 || w.sky == Sky.STORM) 80 else 55
        else -> 0
    }
    val clouds = when (w.sky) { Sky.PARTLY -> 3; Sky.CLOUDY, Sky.RAIN, Sky.SNOW, Sky.DRIZZLE, Sky.STORM -> 5; else -> 0 }
    val fog = w.sky == Sky.FOG
    val foehn = (w.foehn?.level ?: 0) >= 2
    if (flakes == 0 && clouds == 0 && !fog && !foehn) return
    // wind from the west pushes to the right of the picture (the view looks south), from the east to the left
    val windX = when (w.windDir) { "W", "SW", "NW" -> 1f; "O", "SO", "NO", "E", "SE", "NE" -> -1f; else -> 0f } * (w.wind.toFloat() / 30f).coerceAtMost(1.2f)
    val t = remember { mutableLongStateOf(0L) }
    LaunchedEffect(flakes, clouds, fog, foehn) {
        val start = withFrameMillis { it }
        while (true) { withFrameMillis { t.longValue = it - start }; delay(if (rain) 40 else if (snow) 60 else 150) }
    }
    val bright = if (night) 0.55f else 1f
    Canvas(modifier.fillMaxSize()) {
        val sec = t.longValue / 1000f
        val sc = maxOf(size.width / SkyGeo.IMG_W, size.height / SkyGeo.IMG_H)
        val oy = (size.height - SkyGeo.IMG_H * sc) / 2
        val horizon = oy + SkyGeo.HORIZON * sc
        // clouds: soft ovals drifting slowly over the sky
        for (i in 0 until clouds) {
            val speed = 6f + (i * 37 % 7)
            val cw = size.width * (0.28f + (i * 13 % 5) * 0.04f)
            val span = size.width + cw
            val x = ((i * 0.23f * span + sec * speed * (1 + windX * 0.6f)) % span + span) % span - cw
            val y = horizon * (0.12f + (i * 29 % 6) * 0.07f)
            val a = (if (w.sky == Sky.PARTLY) 0.10f else 0.16f) * bright
            val ch = cw * 0.22f
            drawOval(
                Brush.radialGradient(listOf(Color.White.copy(alpha = a), Color.Transparent), Offset(x + cw / 2, y + ch / 2), cw / 2),
                Offset(x, y), Size(cw, ch),
            )
        }
        // fog: wide bands in the valley, moving a little
        if (fog) for (i in 0 until 3) {
            val y = horizon + size.height * (0.06f + i * 0.08f)
            val dx = sin(sec / 20f + i) * size.width * 0.05f
            drawOval(
                Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f * bright), Color.Transparent), Offset(size.width / 2 + dx, y), size.width * 0.6f),
                Offset(-size.width * 0.1f + dx, y - size.height * 0.05f), Size(size.width * 1.2f, size.height * 0.1f),
            )
        }
        // föhn: lens clouds standing over the ridge (they hardly move)
        if (foehn) for (i in 0 until 2) {
            val cx = size.width * (0.42f + i * 0.2f); val cy = horizon * (0.38f - i * 0.1f) + sin(sec / 15f + i) * 3f
            val lw = size.width * (0.22f - i * 0.05f)
            drawOval(
                Brush.radialGradient(listOf(Color(0xFFFFE7D0).copy(alpha = 0.2f * bright), Color.Transparent), Offset(cx, cy), lw / 2),
                Offset(cx - lw / 2, cy - lw * 0.06f), Size(lw, lw * 0.12f),
            )
        }
        // snow and rain
        if (flakes > 0) {
            val h = size.height; val wdt = size.width
            for (i in 0 until flakes) {
                val seed = (i * 7919) % 1000 / 1000f
                val seed2 = (i * 104729) % 1000 / 1000f
                if (snow) {
                    val v = 30f + seed2 * 40f
                    val y = ((seed * h + sec * v * sc * 2) % (h + 20)) - 10
                    val x = ((seed2 * wdt + sin(sec * 0.8f + i) * 12f + windX * sec * 15f) % wdt + wdt) % wdt
                    drawCircle(Color.White.copy(alpha = (0.45f + seed * 0.4f) * bright), (1.5f + seed2 * 2f) * sc * 1.6f, Offset(x, y))
                } else {
                    val v = 700f + seed2 * 400f
                    val y = ((seed * h + sec * v * sc) % (h + 40)) - 20
                    val x = ((seed2 * wdt + windX * y * 0.25f) % wdt + wdt) % wdt
                    val len = (14f + seed * 10f) * sc * 1.6f
                    drawLine(
                        Color(0xFFCFE0F5).copy(alpha = (0.25f + seed * 0.25f) * bright),
                        Offset(x, y), Offset(x + windX * len * 0.25f, y + len), 1.2f * sc * 1.6f, StrokeCap.Round,
                    )
                }
            }
        }
    }
}
