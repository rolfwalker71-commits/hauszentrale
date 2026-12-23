package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Http
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.Request
import java.time.Instant
import java.time.OffsetDateTime

/**
 * Phones from Home Assistant: the HA companion app reports battery, charging, next alarm and Wi-Fi as sensors.
 * Read only, with a long-lived access token the user enters in the app (stored in [Secrets]). Every 2 minutes
 * while someone needs it (TV: always), every 30 seconds while the phone page is open.
 */
object HomeAssistant {
    data class Phone(
        /** Entity prefix, e.g. "pixel_8" from sensor.pixel_8_battery_level. */
        val id: String,
        val name: String,
        val battery: Int?,
        /** charging, discharging, full, not_charging (as HA reports it). */
        val batteryState: String?,
        val nextAlarm: Instant?,
        /** SSID, or null when not on Wi-Fi. */
        val wifi: String?,
        val updated: Instant?,
        /** Extra sensors, each null when the phone does not report it. */
        val chargerType: String? = null,
        val temperature: Double? = null,
        val health: String? = null,
        val cycles: Int? = null,
        val power: Double? = null,
        /** Minutes until full while charging. */
        val chargeMinutes: Int? = null,
        /** Screen on, from binary_sensor.<id>_interactive. */
        val screenOn: Boolean? = null,
    ) {
        val charging get() = batteryState == "charging" || batteryState == "full"
    }

    data class State(val configured: Boolean = false, val phones: List<Phone> = emptyList(), val error: String? = null, val updatedAt: Long = 0) {
        /** Only the phones chosen in the settings (all, if none chosen). */
        val shown get() = phones.filter { Settings.haPhones.isEmpty() || it.id in Settings.haPhones }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var job: Job? = null
    private var users = 0
    private var bgUsers = 0
    private var app: Context? = null
    private val json = Json { ignoreUnknownKeys = true }
    private val lowShown = mutableSetOf<String>()

    fun init(ctx: Context) { app = ctx.applicationContext; _state.value = State(configured = configured()) }

    fun configured() = base().isNotBlank() && Secrets.has(Secrets.HA_TOKEN)

    private fun base() = Settings.haUrl.trim().trimEnd('/').let { u -> if (u.isBlank() || u.startsWith("http")) u else "http://$u" }

    @Synchronized fun acquireView() { users++; update(); scope.launch { refresh() } }
    @Synchronized fun releaseView() { users = (users - 1).coerceAtLeast(0); update() }
    @Synchronized fun acquire() { bgUsers++; update() }
    @Synchronized fun release() { bgUsers = (bgUsers - 1).coerceAtLeast(0); update() }

    fun restart() {
        _state.value = State(configured = configured())
        synchronized(this) { job?.cancel(); job = null; update() }
    }

    @Synchronized private fun update() {
        val want = configured() && (users > 0 || bgUsers > 0)
        if (want && job?.isActive != true) job = scope.launch {
            while (isActive) { refresh(); delay(if (users > 0) 30_000 else 120_000) }
        }
        if (!want) { job?.cancel(); job = null }
    }

    suspend fun refresh() {
        if (!configured()) { _state.value = State(); return }
        runCatching { load(base(), Secrets.get(Secrets.HA_TOKEN).orEmpty()) }.fold(
            { _state.value = State(true, it, null, System.currentTimeMillis()); afterLoad()
              android.util.Log.i("HzHA", "${it.size} Handys: " + it.joinToString(", ") { p -> "${p.name} ${p.battery ?: "–"} %" + (if (p.charging) " lädt" else "") }) },
            { _state.value = _state.value.copy(configured = true, error = it.message ?: "Nicht erreichbar"); android.util.Log.w("HzHA", "Fehler: ${it.message}") },
        )
    }

    /** Settings test: returns the phones found, or throws with a readable message. */
    suspend fun test(url: String, token: String): List<Phone> = load(
        url.trim().trimEnd('/').let { if (it.startsWith("http")) it else "http://$it" }, token.trim(),
    )

    private suspend fun load(base: String, token: String): List<Phone> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("$base/api/states").header("Authorization", "Bearer $token").header("User-Agent", Http.USER_AGENT).build()
        val body = Http.lan(null, timeoutSeconds = 10).first.newCall(req).execute().use { r ->
            when (r.code) {
                401, 403 -> error("Token ungültig")
                404 -> error("Keine Home-Assistant-Schnittstelle unter dieser Adresse")
            }
            if (!r.isSuccessful) error("Home Assistant meldet ${r.code}")
            r.body?.string().orEmpty()
        }
        if (!inventoryDone) { inventoryDone = true; runCatching { inventory(body) } }
        parse(body)
    }

    @Volatile private var inventoryDone = false

    /**
     * Once per start: what Home Assistant knows, as log lines (tag HzHAInv): per entity its domain, device class,
     * unit, name and current state. Only in the box's own log, for suggesting what the box could show.
     */
    private fun inventory(body: String) {
        val all = json.parseToJsonElement(body).jsonArray.mapNotNull { it as? JsonObject }
        android.util.Log.i("HzHAInv", "${all.size} Einträge")
        all.forEach { o ->
            val id = (o["entity_id"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
            val a = o["attributes"] as? JsonObject
            fun at(k: String) = (a?.get(k) as? JsonPrimitive)?.contentOrNull.orEmpty()
            val state = (o["state"] as? JsonPrimitive)?.contentOrNull.orEmpty().take(40)
            android.util.Log.i("HzHAInv", "$id | ${at("device_class")} | ${at("unit_of_measurement")} | ${at("friendly_name")} | $state")
        }
    }

    internal fun parse(body: String): List<Phone> {
        val all = json.parseToJsonElement(body).jsonArray.mapNotNull { it as? JsonObject }
        val byId = all.associateBy { (it["entity_id"] as? JsonPrimitive)?.contentOrNull.orEmpty() }
        fun st(o: JsonObject?) = (o?.get("state") as? JsonPrimitive)?.contentOrNull?.takeIf { it != "unavailable" && it != "unknown" && it.isNotBlank() }
        fun attr(o: JsonObject?, k: String) = (o?.get("attributes") as? JsonObject)?.get(k)?.let { it as? JsonPrimitive }?.contentOrNull
        // companion app phones: a battery level together with a battery state of the same device
        return byId.keys.filter { it.startsWith("sensor.") && it.endsWith("_battery_level") }.mapNotNull { key ->
            val id = key.removePrefix("sensor.").removeSuffix("_battery_level")
            val stateKey = "sensor.${id}_battery_state"
            if (stateKey !in byId) return@mapNotNull null
            val lvl = byId[key]
            val alarm = st(byId["sensor.${id}_next_alarm"])?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
            // SSID needs the "Wi-Fi Connection" sensor plus location permission on the phone; without it the app reports
            // "<unknown ssid>". Fall back to "Wi-Fi State" or the network type, then shown as plain "WLAN" (empty string).
            val ssidRaw = st(byId["sensor.${id}_wifi_connection"])
            val ssid = ssidRaw?.takeIf { !it.startsWith("<") }
            val wifiOn = st(byId["binary_sensor.${id}_wifi_state"])?.let { it == "on" }
            val netType = st(byId["sensor.${id}_network_type"])?.lowercase()
            val onWifi = ssid != null || (ssidRaw != null && ssidRaw.startsWith("<") && wifiOn == true) || netType == "wifi" ||
                (ssidRaw == null && wifiOn == true && netType == null)
            val wifi = ssid ?: if (onWifi) "" else null
            android.util.Log.i("HzHA", "$id WLAN: ssid=${if (ssidRaw == null) "fehlt" else if (ssid == null) ssidRaw.take(20) else "ok"}, " +
                "wifi_state=${wifiOn ?: "fehlt"}, network_type=${netType ?: "fehlt"}")
            Phone(
                id = id,
                name = deviceName(attr(lvl, "friendly_name"), id),
                battery = st(lvl)?.toDoubleOrNull()?.toInt(),
                batteryState = st(byId[stateKey])?.lowercase(),
                nextAlarm = alarm,
                wifi = wifi,
                chargerType = st(byId["sensor.${id}_charger_type"])?.lowercase()?.takeIf { it != "none" },
                temperature = st(byId["sensor.${id}_battery_temperature"])?.toDoubleOrNull(),
                health = st(byId["sensor.${id}_battery_health"])?.lowercase(),
                cycles = st(byId["sensor.${id}_battery_cycles"])?.toDoubleOrNull()?.toInt(),
                power = st(byId["sensor.${id}_battery_power"])?.toDoubleOrNull(),
                chargeMinutes = st(byId["sensor.${id}_remaining_charge_time"])?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 },
                screenOn = st(byId["binary_sensor.${id}_interactive"])?.let { it == "on" },
                updated = (lvl?.get("last_updated") as? JsonPrimitive)?.contentOrNull?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() },
            )
        }.sortedBy { it.name.lowercase() }
    }

    /** One sensor over time: (time, value as text). */
    data class Series(val points: List<Pair<Instant, String>>)

    /**
     * History of a phone's battery sensors over the last [hours] (Home Assistant keeps 10 days by default):
     * level, state (charging), charger type, temperature and screen on, whichever exist. Keyed by entity id.
     */
    suspend fun history(phoneId: String, hours: Int): Map<String, Series> = withContext(Dispatchers.IO) {
        val ids = listOf("sensor.${phoneId}_battery_level", "sensor.${phoneId}_battery_state", "sensor.${phoneId}_charger_type",
            "sensor.${phoneId}_battery_temperature", "binary_sensor.${phoneId}_interactive")
        val start = Instant.now().minusSeconds(hours * 3600L)
        val url = "${base()}/api/history/period/$start?filter_entity_id=${ids.joinToString(",")}&minimal_response&no_attributes&significant_changes_only=0"
        val req = Request.Builder().url(url).header("Authorization", "Bearer ${Secrets.get(Secrets.HA_TOKEN).orEmpty()}").header("User-Agent", Http.USER_AGENT).build()
        val body = Http.lan(null, timeoutSeconds = 20).first.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("Verlauf: Home Assistant meldet ${r.code}")
            r.body?.string().orEmpty()
        }
        parseHistory(body)
    }

    internal fun parseHistory(body: String): Map<String, Series> =
        json.parseToJsonElement(body).jsonArray.mapNotNull { arr ->
            val items = (arr as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it as? JsonObject } ?: return@mapNotNull null
            val id = (items.firstOrNull()?.get("entity_id") as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val pts = items.mapNotNull { o ->
                val s = (o["state"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val t = ((o["last_changed"] ?: o["last_updated"]) as? JsonPrimitive)?.contentOrNull?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() } ?: return@mapNotNull null
                t to s
            }
            id to Series(pts)
        }.toMap()

    /** "Rolfs Pixel Akkustand" → "Rolfs Pixel"; without a friendly name the entity prefix, readable. */
    private fun deviceName(friendly: String?, id: String): String {
        val words = listOf("battery level", "batteriestand", "akkustand", "akku", "batterie", "battery")
        var n = friendly?.trim().orEmpty()
        words.forEach { w -> if (n.lowercase().endsWith(w)) n = n.dropLast(w.length).trim() }
        return n.ifBlank { id.split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) } }
    }

    /** Low battery: one card per drop below the threshold (the status bar chip comes from [PhoneInfo]). */
    private fun afterLoad() {
        val ctx = app ?: return
        ch.rolfwalker.hauszentrale.system.StatusOverlay.refresh()
        if (!ch.rolfwalker.hauszentrale.system.Device.isTv(ctx)) return
        _state.value.shown.forEach { p ->
            val low = p.battery != null && !p.charging && p.battery <= Settings.haBatteryAt
            if (low && lowShown.add(p.id) && Settings.notifyShow) ch.rolfwalker.hauszentrale.system.WarningOverlay.battery(ctx, p.name, p.battery!!)
            if (!low) lowShown.remove(p.id)
        }
    }
}
