package ch.rolfwalker.hauszentrale.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import ch.rolfwalker.hauszentrale.home.Sky
import ch.rolfwalker.hauszentrale.home.Weather
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

/** Pre-rendered views of the real horizon from Altdorf towards the Bristen (assets/backgrounds). */
enum class Mood(val file: String, val label: String) {
    MORNING("morgen", "Morgen"), DAY("tag", "Tag"), EVENING("abend", "Abendglühen"), NIGHT("nacht", "Nacht"),
    OVERCAST("bedeckt", "Bedeckt"), RAIN("regen", "Regen"), SNOW("schnee", "Schnee"), FOEHN("foehn", "Föhn"),
}

/** Picks the mood from the time of day (sunrise/sunset of the weather data) and the weather. */
fun pickMood(w: Weather?, now: LocalDateTime = LocalDateTime.now()): Mood {
    val rise = w?.sunrise ?: now.toLocalDate().atTime(8, 0)
    val set = w?.sunset ?: now.toLocalDate().atTime(16, 45)
    val night = now.isBefore(rise.minusMinutes(40)) || now.isAfter(set.plusMinutes(35))
    if (night) return Mood.NIGHT
    when (w?.sky) {
        Sky.SNOW -> return Mood.SNOW
        Sky.RAIN, Sky.DRIZZLE, Sky.STORM -> return Mood.RAIN
        else -> {}
    }
    if ((w?.foehn?.level ?: 0) >= 2) return Mood.FOEHN
    if (w?.sky == Sky.CLOUDY || w?.sky == Sky.FOG) return Mood.OVERCAST
    if (now.isBefore(rise.plusMinutes(70))) return Mood.MORNING
    if (now.isAfter(set.minusMinutes(70))) return Mood.EVENING
    return Mood.DAY
}

/** Full-screen landscape; checks the mood every 5 minutes and cross-fades when it changes (two images at most in memory). */
@Composable
fun LandscapeBackground(weather: Weather?, modifier: Modifier = Modifier.fillMaxSize()) {
    val ctx = LocalContext.current
    var mood by remember { mutableStateOf(pickMood(weather)) }
    LaunchedEffect(weather) {
        while (true) { mood = pickMood(weather); delay(5 * 60_000L) }
    }
    androidx.compose.foundation.layout.Box(modifier) {
    Crossfade(mood, Modifier.fillMaxSize(), animationSpec = tween(2500), label = "landscape") { m ->
        val img by produceState<ImageBitmap?>(null, m) {
            value = withContext(Dispatchers.IO) {
                runCatching { ctx.assets.open("backgrounds/${m.file}.webp").use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
            }
        }
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (m == Mood.NIGHT && img != null) SkyMoon()
        }
    }
    SkyBodies(weather, mood)
    if (ch.rolfwalker.hauszentrale.data.Settings.skyAnim) SkyWeather(weather, mood == Mood.NIGHT)
    }
}
