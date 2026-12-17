package ch.rolfwalker.hauszentrale.home

import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.time.LocalDate
import java.time.LocalDateTime

enum class Sky { CLEAR, PARTLY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, STORM }

data class DayForecast(val date: LocalDate, val sky: Sky, val max: Double, val min: Double, val rainChance: Int?)

data class Weather(
    val place: String,
    val temp: Double,
    val feels: Double,
    val sky: Sky,
    val text: String,
    val humidity: Int?,
    val wind: Double,
    val windDir: String,
    val rainChance: Int?,
    val sunrise: LocalDateTime?,
    val sunset: LocalDateTime?,
    val days: List<DayForecast>,
)

data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

/** Open-Meteo: free, no key. */
object WeatherApi {
    suspend fun load(): Weather = withContext(Dispatchers.IO) {
        val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", Settings.weatherLat.toString())
            .addQueryParameter("longitude", Settings.weatherLon.toString())
            .addQueryParameter("current", "temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,wind_direction_10m,is_day")
            .addQueryParameter("daily", "weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,precipitation_probability_max")
            .addQueryParameter("timezone", "Europe/Zurich")
            .addQueryParameter("forecast_days", "5")
            .build()
        val o = Http.client.newCall(Request.Builder().url(url).header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiException("Wetter: HTTP ${r.code}")
            json.parseToJsonElement(r.body.string()).obj()
        }
        val cur = o.o("current")
        val daily = o.o("daily")
        fun col(name: String) = daily.a(name).orEmpty()
        val dates = col("time").map { LocalDate.parse(it.toString().trim('"')) }
        val days = dates.indices.map { i ->
            DayForecast(
                dates[i], sky(col("weather_code")[i].toString().toDoubleOrNull()?.toInt() ?: 0),
                col("temperature_2m_max")[i].toString().toDoubleOrNull() ?: 0.0,
                col("temperature_2m_min")[i].toString().toDoubleOrNull() ?: 0.0,
                col("precipitation_probability_max").getOrNull(i)?.toString()?.toDoubleOrNull()?.toInt(),
            )
        }
        val code = cur.d("weather_code")?.toInt() ?: 0
        fun time(name: String) = col(name).firstOrNull()?.toString()?.trim('"')?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        Weather(
            place = Settings.weatherName,
            temp = cur.d("temperature_2m") ?: 0.0,
            feels = cur.d("apparent_temperature") ?: 0.0,
            sky = sky(code),
            text = text(code),
            humidity = cur.d("relative_humidity_2m")?.toInt(),
            wind = cur.d("wind_speed_10m") ?: 0.0,
            windDir = compass(cur.d("wind_direction_10m") ?: 0.0),
            rainChance = days.firstOrNull()?.rainChance,
            sunrise = time("sunrise"),
            sunset = time("sunset"),
            days = days,
        )
    }

    suspend fun search(q: String): List<Place> = withContext(Dispatchers.IO) {
        if (q.isBlank()) return@withContext emptyList()
        val url = "https://geocoding-api.open-meteo.com/v1/search".toHttpUrl().newBuilder()
            .addQueryParameter("name", q.trim()).addQueryParameter("count", "8").addQueryParameter("language", "de").build()
        Http.client.newCall(Request.Builder().url(url).header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
            json.parseToJsonElement(r.body.string()).obj().a("results").orEmpty().mapNotNull { it.obj() }.map {
                Place(it.s("name").orEmpty(), listOfNotNull(it.s("admin1"), it.s("country")).joinToString(", "), it.d("latitude") ?: 0.0, it.d("longitude") ?: 0.0)
            }
        }
    }

    private fun compass(deg: Double) = listOf("N", "NO", "O", "SO", "S", "SW", "W", "NW")[(((deg % 360) + 22.5) / 45).toInt() % 8]

    fun sky(code: Int) = when (code) {
        0, 1 -> Sky.CLEAR
        2 -> Sky.PARTLY
        3 -> Sky.CLOUDY
        45, 48 -> Sky.FOG
        51, 53, 55, 56, 57 -> Sky.DRIZZLE
        61, 63, 65, 66, 67, 80, 81, 82 -> Sky.RAIN
        71, 73, 75, 77, 85, 86 -> Sky.SNOW
        95, 96, 99 -> Sky.STORM
        else -> Sky.CLOUDY
    }

    fun text(code: Int) = when (code) {
        0 -> "Klar"
        1 -> "Meist sonnig"
        2 -> "Teilweise bewölkt"
        3 -> "Bedeckt"
        45, 48 -> "Nebel"
        51, 53, 55 -> "Nieselregen"
        56, 57 -> "Gefrierender Niesel"
        61 -> "Leichter Regen"
        63 -> "Regen"
        65 -> "Starker Regen"
        66, 67 -> "Gefrierender Regen"
        71 -> "Leichter Schneefall"
        73 -> "Schneefall"
        75 -> "Starker Schneefall"
        77 -> "Schneegriesel"
        80, 81 -> "Regenschauer"
        82 -> "Heftige Schauer"
        85, 86 -> "Schneeschauer"
        95 -> "Gewitter"
        96, 99 -> "Gewitter mit Hagel"
        else -> "Bewölkt"
    }
}
