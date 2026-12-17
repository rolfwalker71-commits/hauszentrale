package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.system.Device
import kotlinx.coroutines.delay
import java.time.LocalTime
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val Face = Color(0xFFF3F4F0)
private val Rim = Color(0xFF1C222B)
private val Ink = Color(0xFF121417)
private val Second = Color(0xFFE8922A)

/**
 * Analogue clock in the spirit of a station clock: bars instead of numbers, black hands, an orange second hand of its own
 * (not the protected SBB "lollipop"). With [Settings.stationClock] the second hand sweeps in 58.5 s, waits at twelve,
 * and the minute hand jumps.
 */
@Composable
fun AnalogClock(size: Dp) {
    val ctx = LocalContext.current
    // `now` is read only inside the hands' draw lambda: ticking redraws the hands layer, nothing recomposes.
    val nowState = remember { mutableStateOf(LocalTime.now()) }
    var label by remember { mutableStateOf("") }
    val sweep = Settings.stationClock
    LaunchedEffect(sweep) {
        val calm = Device.reduceMotion(ctx)
        while (true) {
            val t = LocalTime.now()
            nowState.value = t
            "Uhr ${t.hour}:${"%02d".format(t.minute)}".let { if (it != label) label = it }
            delay(if (sweep && !calm) 50 else 1000L - (System.currentTimeMillis() % 1000))
        }
    }
    Box(Modifier.size(size).semantics { contentDescription = label }) {
    // static dial: drawn once into its own layer
    Canvas(Modifier.matchParentSize().graphicsLayer()) {
        val r = min(this.size.width, this.size.height) / 2
        val c = center
        drawCircle(Rim, r, c)
        drawCircle(Face, r * 0.95f, c)
        for (i in 0 until 60) {
            val big = i % 5 == 0
            val a = Math.toRadians(i * 6.0 - 90)
            val r1 = r * 0.885f
            val r2 = if (big) r * 0.70f else r * 0.82f
            drawLine(
                Ink, Offset(c.x + r1 * cos(a).toFloat(), c.y + r1 * sin(a).toFloat()), Offset(c.x + r2 * cos(a).toFloat(), c.y + r2 * sin(a).toFloat()),
                strokeWidth = if (big) r * 0.055f else r * 0.018f,
            )
        }
    }
    Canvas(Modifier.matchParentSize().graphicsLayer()) {
        val now = nowState.value
        val r = min(this.size.width, this.size.height) / 2
        val c = center
        val sec = now.second + now.nano / 1e9
        val secAngle: Float
        val minAngle: Float
        if (sweep) {
            secAngle = (min(sec * 60 / 58.5, 60.0) * 6).toFloat()
            minAngle = now.minute * 6f
        } else {
            secAngle = now.second * 6f
            minAngle = now.minute * 6f + now.second * 0.1f
        }
        val hourAngle = (now.hour % 12) * 30f + now.minute * 0.5f
        hand(hourAngle, r, 0.14f, 0.52f, 0.076f, 0.052f)
        hand(minAngle, r, 0.16f, 0.81f, 0.06f, 0.036f)
        rotate(secAngle, c) {
            drawLine(Second, Offset(c.x, c.y + r * 0.26f), Offset(c.x, c.y - r * 0.78f), strokeWidth = r * 0.016f, cap = StrokeCap.Round)
            drawLine(Second, Offset(c.x, c.y + r * 0.12f), Offset(c.x, c.y + r * 0.26f), strokeWidth = r * 0.048f, cap = StrokeCap.Round)
        }
        drawCircle(Second, r * 0.034f, c)
        drawCircle(Face, r * 0.014f, c)
    }
    }
}

/** Tapered hand: [back] behind the centre, [length] in front, widths at the base and the tip. */
private fun DrawScope.hand(angle: Float, r: Float, back: Float, length: Float, base: Float, tip: Float) {
    val c = center
    rotate(angle, c) {
        val p = Path().apply {
            moveTo(c.x - r * base / 2, c.y + r * back)
            lineTo(c.x + r * base / 2, c.y + r * back)
            lineTo(c.x + r * tip / 2, c.y - r * length)
            lineTo(c.x - r * tip / 2, c.y - r * length)
            close()
        }
        drawPath(p, Ink)
    }
}
