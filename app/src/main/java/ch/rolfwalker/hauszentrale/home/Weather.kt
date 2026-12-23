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

data class DayForecast(
    val date: LocalDate, val sky: Sky, val max: Double, val min: Double, val rainChance: Int?,
    val rainSum: Double? = null, val gustMax: Double? = null, val uvMax: Double? = null, val text: String = "",
)

data class HourForecast(
    val time: LocalDateTime, val sky: Sky, val temp: Double, val rainChance: Int?, val rain: Double?,
    val wind: Double?, val gust: Double?, val windDir: String?, val freezing: Double?, val day: Boolean,
) {
    /** Snow line: roughly 300 m below the freezing level. */
    val snowLine get() = freezing?.let { (it - 300).coerceAtLeast(0.0) }
}

/** South foehn index: pressure Lugano minus Zürich (hPa, sea level). */
data class Foehn(
    val now: Double, val hours: List<Pair<LocalDateTime, Double>>,
    /** The last 24 hours of the index, and the gusts at home (km/h) from 24 h ago to 48 h ahead. */
    val past: List<Pair<LocalDateTime, Double>> = emptyList(), val gusts: List<Pair<LocalDateTime, Double>> = emptyList(),
) {
    val level get() = level(now)
    val peak get() = hours.maxByOrNull { it.second }

    /**
     * For the status bar: föhn (level 2 or more) now or within 12 hours. Start (null: blowing now), strongest
     * level and the highest gust at home in that window (null if unknown).
     */
    fun soon(now: LocalDateTime = LocalDateTime.now()): Triple<LocalDateTime?, Int, Double?>? {
        val end = now.plusHours(12)
        val ahead = hours.filter { it.first.isAfter(now.minusHours(1)) && !it.first.isAfter(end) }
        val strong = ahead.filter { level(it.second) >= 2 }
        val blowing = level >= 2
        if (!blowing && strong.isEmpty()) return null
        val start = if (blowing) null else strong.first().first.takeIf { it.isAfter(now) }
        val top = maxOf(if (blowing) level else 0, strong.maxOfOrNull { level(it.second) } ?: 0)
        val gust = gusts.filter { !it.first.isBefore(now.minusHours(1)) && !it.first.isAfter(end) }.maxOfOrNull { it.second }
        return Triple(start, top, gust)
    }
    companion object {
        fun level(d: Double) = when {
            d >= 10 -> 3
            d >= 6 -> 2
            d >= 4 -> 1
            d <= -6 -> -1
            else -> 0
        }
        fun text(level: Int) = when (level) {
            3 -> "Starker Föhn"
            2 -> "Föhn"
            1 -> "Föhn möglich"
            -1 -> "Nordstau (Nordföhn im Süden)"
            else -> "Kein Föhn"
        }
    }
}

/** Snowfall at one mountain spot (cm): the last 24 h and the next 24 / 48 h. */
data class SnowSpot(val name: String, val elev: Int, val past24: Double, val next24: Double, val next48: Double)

/** Snow line per day (m, from the freezing level, at the hours with precipitation when there are some) and new snow up in the mountains. */
data class Snow(val lineDays: List<Triple<LocalDate, Double, Boolean>>, val spots: List<SnowSpot>) {
    /** The most new snow expected in the next 24 h at one of the spots. */
    val comingTop get() = spots.maxByOrNull { it.next24 }
}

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
    val hours: List<HourForecast> = emptyList(),
    val gust: Double? = null,
    val pressure: Double? = null,
    val foehn: Foehn? = null,
    /** Precipitation per 15 minutes (mm), the next two hours. */
    val rain15: List<Pair<LocalDateTime, Double>> = emptyList(),
    val snow: Snow? = null,
) {
    /**
     * Rain (or snow) on the way: dry now, then at least 0,2 mm in a quarter of an hour within the next 60 minutes.
     * Returns the minutes until it starts (rounded to 5) and whether it falls as snow; null when nothing comes.
     */
    fun rainSoon(now: LocalDateTime = LocalDateTime.now()): Pair<Int, Boolean>? {
        if (rain15.isEmpty()) return null
        // each value is the sum of the quarter hour that ends at its time
        val current = rain15.firstOrNull { it.first.isAfter(now) } ?: return null
        if (current.second >= 0.1) return null
        val next = rain15.firstOrNull { it.first.isAfter(current.first) && it.second >= 0.2 } ?: return null
        val min = java.time.Duration.between(now, next.first.minusMinutes(15)).toMinutes().toInt()
        if (min > 60) return null
        return ((min + 4) / 5 * 5).coerceAtLeast(5) to (temp < 1.0)
    }
}

data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

/** Open-Meteo: free, no key. */
object WeatherApi {
    suspend fun load(): Weather = withContext(Dispatchers.IO) {
        val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", Settings.weatherLat.toString())
            .addQueryParameter("longitude", Settings.weatherLon.toString())
            .addQueryParameter("current", "temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,wind_direction_10m,wind_gusts_10m,pressure_msl,is_day")
            .addQueryParameter("daily", "weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,precipitation_probability_max,precipitation_sum,wind_gusts_10m_max,uv_index_max")
            .addQueryParameter("hourly", "temperature_2m,weather_code,precipitation_probability,precipitation,wind_speed_10m,wind_gusts_10m,wind_direction_10m,freezing_level_height,is_day")
            .addQueryParameter("minutely_15", "precipitation")
            .addQueryParameter("forecast_minutely_15", "9")
            .addQueryParameter("past_minutely_15", "1")
            .addQueryParameter("timezone", "Europe/Zurich")
            .addQueryParameter("forecast_days", "7")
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
                col("precipitation_sum").getOrNull(i)?.toString()?.toDoubleOrNull(),
                col("wind_gusts_10m_max").getOrNull(i)?.toString()?.toDoubleOrNull(),
                col("uv_index_max").getOrNull(i)?.toString()?.toDoubleOrNull(),
                text(col("weather_code")[i].toString().toDoubleOrNull()?.toInt() ?: 0),
            )
        }
        val hourly = o.o("hourly")
        fun hcol(name: String) = hourly.a(name).orEmpty()
        fun hnum(name: String, i: Int) = hcol(name).getOrNull(i)?.toString()?.toDoubleOrNull()
        val nowHour = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0)
        val hours = hcol("time").mapIndexedNotNull { i, e ->
            val time = runCatching { LocalDateTime.parse(e.toString().trim('"')) }.getOrNull() ?: return@mapIndexedNotNull null
            if (time.isBefore(nowHour)) return@mapIndexedNotNull null
            HourForecast(
                time, sky(hnum("weather_code", i)?.toInt() ?: 0), hnum("temperature_2m", i) ?: 0.0, hnum("precipitation_probability", i)?.toInt(),
                hnum("precipitation", i), hnum("wind_speed_10m", i), hnum("wind_gusts_10m", i), hnum("wind_direction_10m", i)?.let { compass(it) },
                hnum("freezing_level_height", i), hnum("is_day", i) != 0.0,
            )
        }.take(48)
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
            hours = hours,
            gust = cur.d("wind_gusts_10m"),
            pressure = cur.d("pressure_msl"),
            foehn = runCatching { foehn() }.getOrNull(),
            snow = runCatching {
                // snow line per day: freezing level − 300 m, over the hours with precipitation (else over the whole day)
                val byDay = hcol("time").indices.mapNotNull { i ->
                    val t = runCatching { LocalDateTime.parse(hcol("time")[i].toString().trim('"')) }.getOrNull() ?: return@mapNotNull null
                    val f = hnum("freezing_level_height", i) ?: return@mapNotNull null
                    Triple(t.toLocalDate(), (f - 300).coerceAtLeast(0.0), (hnum("precipitation", i) ?: 0.0) >= 0.1)
                }.groupBy { it.first }
                val lines = byDay.entries.sortedBy { it.key }.filter { !it.key.isBefore(LocalDate.now()) }.take(3).map { (d, l) ->
                    val wet = l.filter { it.third }
                    Triple(d, (if (wet.isNotEmpty()) wet.minOf { it.second } else l.map { it.second }.average()), wet.isNotEmpty())
                }
                Snow(lines, runCatching { snowSpots() }.getOrDefault(emptyList()))
            }.getOrNull(),
            rain15 = runCatching {
                val m = o.o("minutely_15")
                val t = m.a("time").orEmpty(); val p = m.a("precipitation").orEmpty()
                t.indices.mapNotNull { i ->
                    val time = runCatching { LocalDateTime.parse(t[i].toString().trim('"')) }.getOrNull() ?: return@mapNotNull null
                    time to (p.getOrNull(i)?.toString()?.toDoubleOrNull() ?: return@mapNotNull null)
                }
            }.getOrDefault(emptyList()),
        )
    }

    /** Public mountain spots near Altdorf (not the home position): Eggberge and the Bristen summit. */
    private val SPOTS = listOf(Triple("Eggberge", 1450, 46.8908 to 8.6503), Triple("Bristen", 3073, 46.7406 to 8.6881))

    /** Snowfall (cm) at the [SPOTS]: the last 24 h and the next 24 / 48 h. */
    private fun snowSpots(): List<SnowSpot> {
        val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", SPOTS.joinToString(",") { it.third.first.toString() })
            .addQueryParameter("longitude", SPOTS.joinToString(",") { it.third.second.toString() })
            .addQueryParameter("elevation", SPOTS.joinToString(",") { it.second.toString() })
            .addQueryParameter("hourly", "snowfall").addQueryParameter("timezone", "Europe/Zurich")
            .addQueryParameter("past_days", "1").addQueryParameter("forecast_days", "3").build()
        val arr = Http.client.newCall(Request.Builder().url(url).header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiException("Schnee: HTTP ${r.code}")
            json.parseToJsonElement(r.body.string()).arr() ?: throw ApiException("Schnee: unerwartete Antwort")
        }
        val now = LocalDateTime.now()
        return SPOTS.mapIndexedNotNull { k, (name, elev, _) ->
            val h = arr.getOrNull(k)?.obj()?.o("hourly") ?: return@mapIndexedNotNull null
            val t = h.a("time").orEmpty(); val s = h.a("snowfall").orEmpty()
            val pts = t.indices.mapNotNull { i ->
                val time = runCatching { LocalDateTime.parse(t[i].toString().trim('"')) }.getOrNull() ?: return@mapNotNull null
                time to (s.getOrNull(i)?.toString()?.toDoubleOrNull() ?: return@mapNotNull null)
            }
            fun sum(from: LocalDateTime, to: LocalDateTime) = pts.filter { it.first.isAfter(from) && !it.first.isAfter(to) }.sumOf { it.second }
            SnowSpot(name, elev, sum(now.minusHours(24), now), sum(now, now.plusHours(24)), sum(now, now.plusHours(48)))
        }
    }

    /** Pressure difference Lugano − Zürich over the next 48 hours (both at sea level). */
    private fun foehn(): Foehn {
        val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", "46.00,47.38,${Settings.weatherLat}").addQueryParameter("longitude", "8.96,8.54,${Settings.weatherLon}")
            .addQueryParameter("hourly", "pressure_msl,wind_gusts_10m").addQueryParameter("current", "pressure_msl")
            .addQueryParameter("timezone", "Europe/Zurich").addQueryParameter("forecast_days", "3").addQueryParameter("past_days", "1").build()
        val arr = Http.client.newCall(Request.Builder().url(url).header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiException("Föhn: HTTP ${r.code}")
            json.parseToJsonElement(r.body.string()).arr() ?: throw ApiException("Föhn: unerwartete Antwort")
        }
        val lu = arr[0].obj(); val zh = arr[1].obj()
        val now = (lu.o("current").d("pressure_msl") ?: 0.0) - (zh.o("current").d("pressure_msl") ?: 0.0)
        val times = lu.o("hourly").a("time").orEmpty()
        val pl = lu.o("hourly").a("pressure_msl").orEmpty(); val pz = zh.o("hourly").a("pressure_msl").orEmpty()
        val nowHour = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0)
        val from = nowHour.minusHours(24); val to = nowHour.plusHours(48)
        val all = times.indices.mapNotNull { i ->
            val t = runCatching { LocalDateTime.parse(times[i].toString().trim('"')) }.getOrNull() ?: return@mapNotNull null
            val a = pl.getOrNull(i)?.toString()?.toDoubleOrNull() ?: return@mapNotNull null
            val b = pz.getOrNull(i)?.toString()?.toDoubleOrNull() ?: return@mapNotNull null
            t to (a - b)
        }
        val hours = all.filter { !it.first.isBefore(nowHour) }.take(48)
        val past = all.filter { it.first.isBefore(nowHour) && !it.first.isBefore(from) }
        val home = arr.getOrNull(2)?.obj()?.o("hourly")
        val ht = home.a("time").orEmpty(); val hg = home.a("wind_gusts_10m").orEmpty()
        val gusts = ht.indices.mapNotNull { i ->
            val t = runCatching { LocalDateTime.parse(ht[i].toString().trim('"')) }.getOrNull() ?: return@mapNotNull null
            if (t.isBefore(from) || t.isAfter(to)) return@mapNotNull null
            t to (hg.getOrNull(i)?.toString()?.toDoubleOrNull() ?: return@mapNotNull null)
        }
        return Foehn(now, hours, past, gusts)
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
