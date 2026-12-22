package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.height
import androidx.compose.ui.res.painterResource
import ch.rolfwalker.hauszentrale.R
import ch.rolfwalker.hauszentrale.data.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Grain
import androidx.compose.material.icons.outlined.Thunderstorm
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbCloudy
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.Dehaze
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.home.Sky
import ch.rolfwalker.hauszentrale.home.Weather
import ch.rolfwalker.hauszentrale.home.Foehn
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import java.time.LocalDate

fun skyIcon(s: Sky): ImageVector = when (s) {
    Sky.CLEAR -> Icons.Outlined.WbSunny
    Sky.PARTLY -> Icons.Outlined.WbCloudy
    Sky.CLOUDY -> Icons.Outlined.Cloud
    Sky.FOG -> Icons.Outlined.Dehaze
    Sky.DRIZZLE -> Icons.Outlined.Grain
    Sky.RAIN -> Icons.Outlined.WaterDrop
    Sky.SNOW -> Icons.Outlined.AcUnit
    Sky.STORM -> Icons.Outlined.Thunderstorm
}

fun skyTint(s: Sky): Color = when (s) {
    Sky.CLEAR -> Color(0xFFFFD27A)
    Sky.SNOW, Sky.RAIN, Sky.DRIZZLE -> Color(0xFFBFD8FF)
    Sky.STORM -> Color(0xFFFFBE8C)
    else -> Color(0xFFDDE3EA)
}

/** Date, now, details and the next days. [compact] (TV start page): the same data, less height. */
@Composable
fun WeatherCard(w: Weather?, modifier: Modifier = Modifier, compact: Boolean = false) {
    val frame: @Composable (@Composable ColumnScope.() -> Unit) -> Unit = { body ->
        if (compact) Column(
            modifier.background(Hz.glass, RoundedCornerShape(14.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp), content = body,
        ) else GlassCard(modifier, content = body)
    }
    frame {
        // date left; place (bold) and, in Uri, the coat of arms at the far right
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(Fmt.date(LocalDate.now()), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text.copy(alpha = 0.85f), modifier = Modifier.weight(1f), maxLines = 1)
            Text(Settings.weatherName, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Hz.text, maxLines = 1)
            if (inUri(Settings.weatherLat, Settings.weatherLon)) {
                Spacer(Modifier.width(6.dp))
                Image(painterResource(R.drawable.wappen_uri), "Wappen Kanton Uri", Modifier.height(if (compact) 17.dp else 20.dp))
            }
        }
        if (w == null) {
            Text("Wetter wird geladen …", fontSize = 11.sp, color = Hz.muted)
            return@frame
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(skyIcon(w.sky), null, tint = skyTint(w.sky), modifier = Modifier.size(if (compact) 24.dp else 30.dp))
            Spacer(Modifier.width(7.dp))
            Text(Fmt.deg(w.temp), fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = if (compact) 27.sp else 34.sp, lineHeight = if (compact) 28.sp else 36.sp, color = Hz.text)
            Spacer(Modifier.width(9.dp))
            Column {
                Text(w.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, maxLines = 1)
                val today = w.days.firstOrNull()
                Text(
                    "gefühlt ${Fmt.deg(w.feels)}" + (today?.let { " · ${Fmt.deg(it.max)} / ${Fmt.deg(it.min)}" } ?: ""),
                    fontSize = 9.5.sp, color = Hz.muted, maxLines = 1,
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(if (compact) 1.dp else 3.dp)) {
            Row {
                Detail("Wind ${Math.round(w.wind)} km/h ${w.windDir}", Modifier.weight(1f))
                Detail("Niederschlag ${w.rainChance ?: 0} %", Modifier.weight(1f))
            }
            Row {
                val fo = w.foehn
                if (fo != null && fo.level >= 1) Text(Foehn.text(fo.level), fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = foehnColor(fo.level), maxLines = 1, modifier = Modifier.weight(1f))
                else Detail("Feuchte ${w.humidity ?: "–"} %", Modifier.weight(1f))
                Detail("Sonne ${Fmt.time(w.sunrise)} – ${Fmt.time(w.sunset)}", Modifier.weight(1f))
            }
        }
        val days = w.days.drop(1).take(4)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            days.forEach { d ->
                if (compact) Column(
                    // day and icon side by side: half the height of the tall tiles
                    Modifier.weight(1f).background(Color(0x0FFFFFFF), RoundedCornerShape(7.dp)).padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(Fmt.dayShort(d.date), fontSize = 8.5.sp, color = Hz.muted)
                        Spacer(Modifier.width(3.dp))
                        Icon(skyIcon(d.sky), null, tint = skyTint(d.sky), modifier = Modifier.size(13.dp))
                    }
                    Row {
                        Text(Fmt.deg(d.max), fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
                        Spacer(Modifier.width(3.dp))
                        Text(Fmt.deg(d.min), fontSize = 9.sp, color = Hz.muted)
                    }
                } else Column(
                    Modifier.weight(1f).background(Color(0x0FFFFFFF), RoundedCornerShape(7.dp)).padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(Fmt.dayShort(d.date), fontSize = 8.5.sp, color = Hz.muted)
                    Icon(skyIcon(d.sky), null, tint = skyTint(d.sky), modifier = Modifier.size(15.dp))
                    Row {
                        Text(Fmt.deg(d.max), fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
                        Spacer(Modifier.width(3.dp))
                        Text(Fmt.deg(d.min), fontSize = 9.sp, color = Hz.muted)
                    }
                }
            }
        }
    }
}

/** Rough outline of canton Uri: the coat of arms is only shown there. */
private fun inUri(lat: Double, lon: Double) = lat in 46.52..46.99 && lon in 8.39..8.97

@Composable
private fun Detail(text: String, modifier: Modifier) = Text(text, fontSize = 9.sp, color = Hz.text.copy(alpha = 0.8f), maxLines = 1, modifier = modifier)

@Composable
fun SmallWeather(w: Weather?, iconSize: Dp = 18.dp) {
    if (w == null) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(skyIcon(w.sky), null, tint = skyTint(w.sky), modifier = Modifier.size(iconSize))
        Spacer(Modifier.width(5.dp))
        Text(Fmt.deg(w.temp), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Hz.text)
    }
}


/** «Regen in 20 Min»: rain (or snow) within the hour while it is still dry. */
@Composable
fun SnowPill(cm: Int, where: String) {
    val c = Color(0xFFCFE3FF)
    Row(
        Modifier.background(c.copy(alpha = 0.14f), RoundedCornerShape(50)).border(1.dp, c.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(skyIcon(ch.rolfwalker.hauszentrale.home.Sky.SNOW), null, tint = c, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(6.dp))
        Text("Neuschnee $cm cm $where", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text, maxLines = 1)
    }
}

@Composable
fun RainPill(minutes: Int, snow: Boolean) {
    val blue = Color(0xFF6EAAFF)
    Row(
        Modifier.background(blue.copy(alpha = 0.16f), RoundedCornerShape(50)).border(1.dp, blue.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(skyIcon(if (snow) ch.rolfwalker.hauszentrale.home.Sky.SNOW else ch.rolfwalker.hauszentrale.home.Sky.RAIN), null, tint = blue, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(6.dp))
        Text((if (snow) "Schnee" else "Regen") + " in $minutes Min", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Hz.text, maxLines = 1)
    }
}
