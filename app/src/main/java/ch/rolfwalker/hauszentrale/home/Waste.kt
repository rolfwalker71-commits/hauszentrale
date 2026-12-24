package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/** One kind of waste collected on one day ("Papier", colour as the ZAKU calendar shows it). */
data class WasteKind(val code: String, val name: String, val color: Long)
data class Pickup(val date: LocalDate, val kinds: List<WasteKind>)

/**
 * Collection days from the ZAKU Sammelkalender (all of Uri except Seelisberg): the same JSON its web calendar
 * loads, for one collection area, this year and next. Fetched once a day, kept for offline use.
 */
object Waste {
    private const val BASE = "https://zaku.sammelkalender.ch"
    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow<List<Pickup>>(emptyList())
    val state: StateFlow<List<Pickup>> = _state
    private var loaded = false

    data class Area(val id: Int, val name: String, val place: String)

    /**
     * All collection areas, for the settings ("Altdorf", "Nördlich Seedorfbrücke", other places). The calendar
     * lists the municipalities, and for each its areas (the old single list call answers with nothing since 12.2026).
     */
    suspend fun areas(): List<Area> = withContext(Dispatchers.IO) {
        val y = LocalDate.now().year
        fun get(q: String) = client.newCall(Request.Builder().url("$BASE/kunden_WANN_auswahl_form.php?$q").build()).execute().use { it.body.string() }
        fun JsonElement.s(k: String) = ((this as? kotlinx.serialization.json.JsonObject)?.get(k) as? JsonPrimitive)?.contentOrNull
        val places = (json.parseToJsonElement(get("optGem=GEM&Jahr=$y")) as JsonArray).mapNotNull { e -> (e.s("GEMid")?.toIntOrNull() ?: return@mapNotNull null) to (e.s("GEMname") ?: return@mapNotNull null) }
        kotlinx.coroutines.coroutineScope {
            places.map { (id, place) ->
                async {
                    runCatching {
                        (json.parseToJsonElement(get("optGem=$id&fuerSage=1&Jahr=$y")) as JsonArray).mapNotNull { e ->
                            Area(e.s("SAGEid")?.toIntOrNull() ?: return@mapNotNull null, e.s("SAGEname")?.trim() ?: return@mapNotNull null, place)
                        }
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }.distinctBy { it.id }.sortedWith(compareBy({ it.place }, { it.name }))
    }

    private suspend fun year(area: Int, y: Int): List<Pickup> = withContext(Dispatchers.IO) {
        val url = "$BASE/kunden_sammlung_ausw_cont.php?nGem=null&nAbar=null&nSage=$area&nStr=null&sDatum=null&delsel=null&jahr1=$y"
        val raw = client.newCall(Request.Builder().url(url).build()).execute().use { r -> if (!r.isSuccessful) error("Sammelkalender ${r.code}"); r.body.string() }
        val body = raw.substring(0, raw.lastIndexOf(']') + 1)
        val re = Regex("£([A-Z]{2})£([^£]+)£(#[0-9a-fA-F]{6})£")
        (json.parseToJsonElement(body) as JsonArray).mapNotNull { e ->
            val o = e.jsonObject
            val tags = (o["SA_onlyAbar"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val kinds = re.findAll(tags).map { m -> WasteKind(m.groupValues[1], m.groupValues[2], 0xFF000000 or m.groupValues[3].drop(1).toLong(16)) }.toList()
            if (kinds.isEmpty()) return@mapNotNull null
            Pickup(LocalDate.parse((o["DATUM"] as JsonPrimitive).content), kinds)
        }
    }

    /** Called with the weather (every 15 minutes): loads once a day, notes the evening before. */
    suspend fun tick(ctx: Context) {
        val prefs = ctx.getSharedPreferences("waste", Context.MODE_PRIVATE)
        val area = Settings.wasteArea
        if (area <= 0) { _state.value = emptyList(); return }
        if (!loaded) { prefs.getString("data_$area", null)?.let { _state.value = decode(it) }; loaded = true }
        val today = LocalDate.now()
        if (prefs.getString("day_$area", "") != today.toString() || _state.value.isEmpty()) {
            runCatching {
                (year(area, today.year) + runCatching { year(area, today.year + 1) }.getOrDefault(emptyList())).filter { !it.date.isBefore(today.minusDays(1)) }
            }.onSuccess { list ->
                _state.value = list
                prefs.edit().putString("data_$area", encode(list)).putString("day_$area", today.toString()).apply()
            }
        }
        speak(ctx)
        note(ctx, prefs)
    }

    fun reload() { loaded = false; _state.value = emptyList() }

    /** Next collections from today on. */
    fun upcoming(n: Int = 12): List<Pickup> = _state.value.filter { !it.date.isBefore(LocalDate.now()) }.take(n)

    /** Spoken once the evening before (18:00–21:30), household waste too. */
    private fun speak(ctx: Context) {
        val now = LocalTime.now()
        if (now.isBefore(LocalTime.of(18, 0)) || now.isAfter(LocalTime.of(21, 30)) || !ch.rolfwalker.hauszentrale.system.Device.isTv(ctx)) return
        val tomorrow = LocalDate.now().plusDays(1)
        val p = _state.value.firstOrNull { it.date == tomorrow } ?: return
        Speakers.once(ctx, Speakers.Kind.WASTE, "k:$tomorrow", "Bitte rausstellen: Morgen ist Abfuhr für " + p.kinds.joinToString(" und ") { it.name })
    }

    private fun note(ctx: Context, prefs: android.content.SharedPreferences) {
        val now = LocalTime.now()
        if (now.isBefore(LocalTime.of(18, 0)) || now.isAfter(LocalTime.of(22, 30))) return
        val tomorrow = LocalDate.now().plusDays(1)
        val p = _state.value.firstOrNull { it.date == tomorrow } ?: return
        // weekly household waste is no news; the rarer collections are
        val kinds = p.kinds.filter { it.code != "KE" }
        if (kinds.isEmpty() || prefs.getString("noted", "") == tomorrow.toString()) return
        if (!Settings.wasteNotes || !Settings.overlay) return
        if (!ch.rolfwalker.hauszentrale.system.Device.isTv(ctx) || !ch.rolfwalker.hauszentrale.system.Device.canDrawOverlays(ctx)) return
        prefs.edit().putString("noted", tomorrow.toString()).apply()
        ch.rolfwalker.hauszentrale.system.WarningOverlay.waste(ctx, p.kinds.joinToString(", ") { it.name }, Settings.wasteAreaName)
    }

    private fun encode(list: List<Pickup>) = list.joinToString("\n") { p -> p.date.toString() + "|" + p.kinds.joinToString(";") { "${it.code},${it.name},${it.color}" } }
    private fun decode(s: String) = s.lines().mapNotNull { l ->
        runCatching {
            val (d, k) = l.split('|', limit = 2)
            Pickup(LocalDate.parse(d), k.split(';').map { val f = it.split(','); WasteKind(f[0], f[1], f[2].toLong()) })
        }.getOrNull()
    }
}
