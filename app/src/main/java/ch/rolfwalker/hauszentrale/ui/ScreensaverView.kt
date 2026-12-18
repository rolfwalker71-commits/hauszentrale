package ch.rolfwalker.hauszentrale.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.home.RobotState
import ch.rolfwalker.hauszentrale.home.Travel
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import kotlinx.coroutines.delay
import java.time.LocalDate

private data class Tick(val text: String, val color: Color)

/**
 * Screensaver: the mountain landscape of the hour and weather, a large clock, and one line at the bottom that
 * cycles through departures, Gotthard, weather warnings, homelab warnings and the robot. The clock block drifts a
 * few dp every two minutes so nothing burns into the screen.
 */
@Composable
fun ScreensaverContent() {
    val house by HouseMonitor.state.collectAsStateWithLifecycle()
    val travel by Travel.state.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis(); step++ } }
    // drift: a slow walk over nine positions, one every two minutes
    val pos = ((now / 120_000) % 9).toInt()
    val dx by animateDpAsState((18 * ((pos % 3) - 1)).dp, tween(4000), label = "dx")
    val dy by animateDpAsState((12 * ((pos / 3) - 1)).dp, tween(4000), label = "dy")

    val ticks = buildList {
        val reach = now + Settings.travelMinutes * 60_000L
        travel.boards.forEach { b ->
            b.departures.filter { !it.cancelled && it.real >= reach }.take(2).forEach {
                add(Tick("${it.line} → ${it.to} ${countdown(it, now)}" + (if (it.delayMin > 0) " (+${it.delayMin}')" else ""), Hz.blue))
            }
        }
        if (travel.boards.isEmpty()) travel.next?.let { add(Tick("${it.line} → ${it.to} ${countdown(it, now)}", Hz.blue)) }
        travel.activeWarnings.forEach { add(Tick("${it.name} Stufe ${it.level}", if (it.level >= 3) Hz.warn else Color(0xFFF0C83C))) }
        travel.gotthard?.let { g -> add(Tick(listOfNotNull("Gotthard", g.jamKm?.let { Fmt.km(it).substringBefore(" (") + " Stau" }, g.delayMin?.let { Fmt.minutes(it) }).joinToString(" · "), Hz.warn)) }
        wasteSoon(ch.rolfwalker.hauszentrale.home.Waste.state.value)?.let { p -> add(Tick("Abfuhr ${wasteDay(p.date).lowercase()}: " + p.kinds.joinToString(", ") { it.name }, Color(0xFF78C86E))) }
        house.alerts.take(3).forEach { add(Tick(it.title, Hz.warn)) }
        house.robot.data?.let { r -> if (r.state !in setOf(RobotState.CHARGING, RobotState.DOCKED, RobotState.STANDBY, RobotState.SLEEP, RobotState.UNKNOWN)) add(Tick("${r.name}: ${r.state.label}", if (r.state == RobotState.FAULT) Hz.warn else Hz.blue)) }
    }
    val shadow = TextStyle(shadow = Shadow(Color(0xAA000000), blurRadius = 18f))

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        LandscapeBackground(house.weather)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x33000000), 0.45f to Color.Transparent, 1f to Color(0xB3000000))))
        Column(
            Modifier.align(Alignment.Center).offset(dx, dy - 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (Settings.flipClock) FlipClock(140.dp) else AnalogClock(250.dp)
            Spacer(Modifier.height(18.dp))
            Text(Fmt.date(LocalDate.now()), fontFamily = Grotesk, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, color = Hz.text, style = shadow)
            house.weather?.let { w ->
                Text("${Fmt.deg(w.temp)} ${w.text} · ${w.place}", fontSize = 18.sp, color = Hz.text.copy(alpha = 0.85f), style = shadow, modifier = Modifier.padding(top = 4.dp))
            }
        }
        if (ticks.isNotEmpty()) {
            // a stock-exchange style ticker: one line that runs from right to left; moving it is only a layer
            // translation, the text is laid out once, so it stays light on the box
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 30.dp)
                    .background(Brush.horizontalGradient(0f to Color.Transparent, 0.08f to Color(0x8C000000), 0.92f to Color(0x8C000000), 1f to Color.Transparent))
                    .padding(vertical = 9.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500, repeatDelayMillis = 0, spacing = MarqueeSpacing(90.dp), velocity = 55.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ticks.forEach { k ->
                        Box(Modifier.size(9.dp).background(k.color, CircleShape))
                        Spacer(Modifier.width(10.dp))
                        Text(k.text, fontSize = 19.sp, fontWeight = FontWeight.Medium, color = Hz.text, maxLines = 1, softWrap = false)
                        Spacer(Modifier.width(48.dp))
                    }
                }
            }
        }
    }
}
