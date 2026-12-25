package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.util.concurrent.TimeUnit

/** Snow at an SLF measuring station: depth now, change over 24 h, air temperature. */
data class SnowStation(val code: String, val name: String, val elevation: Int, val depth: Int?, val change24: Int?, val temp: Double?, val at: Instant?)

/** Ski area: lifts and slopes open. */
data class SkiArea(val name: String, val liftsOpen: Int, val lifts: Int, val slopesOpen: Int, val slopes: Int, val openLifts: List<String>, val updated: String?)

/** Pollen (grains/m³) and UV now and today. */
data class AirInfo(val uvNow: Double?, val uvMax: Double?, val aqi: Int?, val pollen: Map<String, Double>)

/**
 * Mountains of Uri: snow depth at the SLF stations, lifts and slopes of the
 * Andermatt-Sedrun-Disentis ski area, pollen, UV and air quality (Open-Meteo, at the weather place).
 * All open data without a login. Read once an hour.
 */
object Mountains {
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    /** SLF stations in Uri (flat field, with snow depth). */
    val STATIONS = listOf("GOS3" to "Gütsch (Andermatt)", "URS2" to "Giltnasen (Realp)", "MEI2" to "Laucheren (Meiental)", "SCA2" to "Seewli (Schächental)", "SCA3" to "Alpler Tor (Klausen)", "GOS2" to "Rientallücke")

    data class State(
        val snow: List<SnowStation> = emptyList(), val ski: SkiArea? = null, val air: AirInfo? = null,
        val error: String? = null, val updatedAt: Long = 0,
    )
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    suspend fun tick(@Suppress("UNUSED_PARAMETER") ctx: Context) {
        if (System.currentTimeMillis() - _state.value.updatedAt > 60 * 60_000L) refresh()
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        coroutineScope {
            val s = async { runCatching { snow() } }
            val k = async { runCatching { ski() } }
            val r = async { runCatching { air() } }
            val old = _state.value
            val errs = listOfNotNull(
                s.await().exceptionOrNull()?.let { "Schneehöhen" },
                k.await().exceptionOrNull()?.let { "Skigebiet" }, r.await().exceptionOrNull()?.let { "Pollen/UV" },
            )
            _state.value = State(
                s.await().getOrNull() ?: old.snow, k.await().getOrNull() ?: old.ski, r.await().getOrNull() ?: old.air,
                errs.takeIf { it.isNotEmpty() }?.joinToString(", ", postfix = " nicht lesbar"), System.currentTimeMillis(),
            )
        }
    }

    private fun get(url: String): JsonElement = client.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { r ->
        if (!r.isSuccessful) error("HTTP ${r.code}")
        json.parseToJsonElement(r.body.string())
    }

    private fun JsonElement?.o() = this as? JsonObject
    private fun JsonElement?.a() = this as? JsonArray
    private fun JsonElement?.s() = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.d() = (this as? JsonPrimitive)?.doubleOrNull

    private fun snow(): List<SnowStation> = STATIONS.mapNotNull { (code, name) ->
        runCatching {
            val list = get("https://measurement-api.slf.ch/public/api/imis/station/$code/measurements").a()?.mapNotNull { it.o() } ?: return@runCatching null
            val withHs = list.filter { it["HS"].d() != null }
            val last = withHs.lastOrNull() ?: list.lastOrNull() ?: return@runCatching null
            val first = withHs.firstOrNull()
            val hs = last["HS"].d()
            val at = last["measure_date"].s()?.let { runCatching { Instant.parse(it) }.getOrNull() }
            val firstAt = first?.get("measure_date").s()?.let { runCatching { Instant.parse(it) }.getOrNull() }
            // change over the period the API returns (about 24 hours)
            val change = if (hs != null && first != null && firstAt != null && at != null && java.time.Duration.between(firstAt, at).toHours() >= 18) Math.round(hs - (first["HS"].d() ?: hs)).toInt() else null
            SnowStation(code, name, ELEV[code] ?: 0, hs?.let { Math.round(it).toInt().coerceAtLeast(0) }, change, last["TA_30MIN_MEAN"].d(), at)
        }.getOrNull()
    }

    private val ELEV = mapOf("GOS3" to 2209, "URS2" to 2169, "MEI2" to 2220, "SCA2" to 2032, "SCA3" to 2338, "GOS2" to 2325)

    private fun ski(): SkiArea {
        val root = get("https://winter.intermaps.com/andermatt_sedrun_disentis/data?lang=de").o() ?: error("leer")
        val lifts = root["lifts"].a()?.mapNotNull { it.o() } ?: emptyList()
        val slopes = root["slopes"].a()?.mapNotNull { it.o() } ?: emptyList()
        fun open(o: JsonObject) = o["status"].s() == "open"
        return SkiArea(
            "Andermatt-Sedrun-Disentis", lifts.count(::open), lifts.size, slopes.count(::open), slopes.count { it["status"].s() != "unknown" },
            lifts.filter(::open).mapNotNull { it["popup"].o()?.get("title").s() }, root["lastUpdate"].s(),
        )
    }

    private fun air(): AirInfo {
        val lat = Settings.weatherLat; val lon = Settings.weatherLon
        val root = get("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=european_aqi,uv_index,birch_pollen,grass_pollen,alder_pollen,mugwort_pollen,ragweed_pollen&daily=uv_index_max&timezone=Europe%2FZurich&forecast_days=1").o() ?: error("leer")
        val c = root["current"].o()
        val pollen = linkedMapOf<String, Double>()
        listOf("alder_pollen" to "Erle", "birch_pollen" to "Birke", "grass_pollen" to "Gräser", "mugwort_pollen" to "Beifuss", "ragweed_pollen" to "Ambrosia").forEach { (k, n) -> c?.get(k).d()?.let { pollen[n] = it } }
        return AirInfo(c?.get("uv_index").d(), root["daily"].o()?.get("uv_index_max").a()?.firstOrNull().d(), c?.get("european_aqi").d()?.toInt(), pollen)
    }

    /** Pollen load in words (thresholds as in the Swiss pollen information, roughly). */
    fun pollenLevel(name: String, v: Double): Int {
        val (weak, mid, strong) = when (name) { "Gräser" -> Triple(1.0, 20.0, 50.0); "Ambrosia", "Beifuss" -> Triple(1.0, 6.0, 11.0); else -> Triple(1.0, 11.0, 70.0) }
        return when { v >= strong -> 3; v >= mid -> 2; v >= weak -> 1; else -> 0 }
    }
    fun pollenWord(l: Int) = when (l) { 3 -> "stark"; 2 -> "mässig"; 1 -> "schwach"; else -> "keine" }
    fun uvWord(uv: Double) = when { uv >= 8 -> "sehr hoch"; uv >= 6 -> "hoch"; uv >= 3 -> "mässig"; else -> "niedrig" }
}
