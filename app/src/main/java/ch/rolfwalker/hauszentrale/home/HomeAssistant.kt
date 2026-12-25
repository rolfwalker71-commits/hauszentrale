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
import okhttp3.MediaType.Companion.toMediaType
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
        /** When the battery will be full: remaining time, counted from the moment the phone reported it. */
        val fullAt: Instant? = null,
        /** Screen on, from binary_sensor.<id>_interactive. */
        val screenOn: Boolean? = null,
        /** False when the phone reports none of the Wi-Fi sensors, so "not on Wi-Fi" would be a guess. */
        val wifiKnown: Boolean = true,
        /** Location from device_tracker.<id>: "Zuhause", "unterwegs" or the zone name. */
        val place: String? = null,
        /** BSSID of the Wi-Fi access point, and its name from the Fritzbox mesh when known. */
        val bssid: String? = null,
        val accessPoint: String? = null,
        /** Further facts the phone reports (label to value), e.g. ringer mode, storage, activity. */
        val extras: List<Pair<String, String>> = emptyList(),
        /** Useful sensors the phone does not report (names as in the Home Assistant app), for a hint. */
        val missing: List<String> = emptyList(),
        /** Package of the app that set [nextAlarm]. */
        val alarmApp: String? = null,
        /** True for a watch: it has a heart rate sensor (phones do not), even while that has no value. */
        val watch: Boolean = false,
        /** Beats per minute, and when the watch measured it (it measures only now and then). */
        val heartRate: Int? = null,
        val heartAt: Instant? = null,
    ) {
        val charging get() = batteryState == "charging" || batteryState == "full"
        /** Android reports the next alarm of any app (calendar, reminders …): only one set by a clock app is a "Wecker". */
        val alarmIsClock get() = isClockApp(alarmApp)
        /** Watts flowing in (charging) or out (on battery), always positive; null when the sign contradicts the state (old value). */
        val watts: Double? get() = power?.takeIf { if (batteryState == "charging") it > 0 else batteryState == "discharging" && it < 0 }?.let { kotlin.math.abs(it) }
    }

    data class State(val configured: Boolean = false, val phones: List<Phone> = emptyList(), val error: String? = null, val updatedAt: Long = 0) {
        /** Only the phones chosen in the settings (all, if none chosen). */
        val shown get() = phones.filter { Settings.haPhones.isEmpty() || it.id in Settings.haPhones }
    }

    /** Clock apps by package name (com.sec.android.app.clockpackage, com.google.android.deskclock …); unknown counts as clock. */
    fun isClockApp(pkg: String?) = pkg.isNullOrBlank() || pkg.lowercase().let { p -> listOf("clock", "alarm", "wecker", "sleep").any { it in p } }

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

    internal fun token() = Secrets.get(Secrets.HA_TOKEN).orEmpty()

    internal fun base() = Settings.haUrl.trim().trimEnd('/').let { u -> if (u.isBlank() || u.startsWith("http")) u else "http://$u" }

    @Synchronized fun acquireView() { users++; update(); scope.launch { refresh() } }
    @Synchronized fun releaseView() { users = (users - 1).coerceAtLeast(0); update() }
    @Synchronized fun acquire() { bgUsers++; update() }
    @Synchronized fun release() { bgUsers = (bgUsers - 1).coerceAtLeast(0); update() }

    fun restart() {
        _state.value = State(configured = configured())
        Speakers.forget(); HaCommands.restart()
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
        runCatching { withAccessPoints(load(base(), Secrets.get(Secrets.HA_TOKEN).orEmpty())) }.fold(
            { _state.value = State(true, it, null, System.currentTimeMillis()); afterLoad()
              android.util.Log.i("HzHA", "${runCatching { java.net.URI(base()).host }.getOrNull() ?: "?"}: ${it.size} Handys: " + it.joinToString(", ") { p -> "${p.name} ${p.battery ?: "–"} %" + (if (p.charging) " lädt" else "") }) },
            { _state.value = _state.value.copy(configured = true, error = it.message ?: "Nicht erreichbar"); android.util.Log.w("HzHA", "Fehler: ${it.message}") },
        )
    }

    /** Names the Wi-Fi access point (Fritzbox or repeater) from the phone's BSSID, if the Fritzbox login is set. */
    private suspend fun withAccessPoints(list: List<Phone>): List<Phone> {
        if (list.none { it.bssid != null }) return list
        val aps = runCatching { Fritz.accessPoints() }.onFailure { android.util.Log.w("HzHA", "Zugangspunkte: ${it.message}") }.getOrNull().orEmpty()
        return list.map { p -> p.copy(accessPoint = Fritz.accessPointName(aps, p.bssid, p.wifi)).also {
            it.accessPoint?.let { ap -> android.util.Log.i("HzHA", "${p.id} Zugangspunkt: $ap") }
        } }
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
        val count = Regex("\"entity_id\"").findAll(body).count()
        if (count != inventoryCount) { inventoryCount = count; runCatching { inventory(body) } }
        if (System.currentTimeMillis() - aliasAt > 10 * 60_000L || count != aliasCount) {
            runCatching { aliases = deviceAliases(base, token, body) }.onFailure { android.util.Log.w("HzHA", "Geräte-Zuordnung: ${it.message}") }
            aliasAt = System.currentTimeMillis(); aliasCount = count
        }
        runCatching { Speakers.fromStates(json.parseToJsonElement(body).jsonArray.mapNotNull { it as? JsonObject }) }
        parse(body, aliases)
    }

    /** POST to the API of the configured Home Assistant; throws with a readable message. */
    internal suspend fun post(path: String, payload: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(base() + path).header("Authorization", "Bearer ${token()}").header("User-Agent", Http.USER_AGENT)
            .post(okhttp3.RequestBody.create("application/json".toMediaType(), payload)).build()
        Http.lan(null, timeoutSeconds = 20).first.newCall(req).execute().use { r ->
            when (r.code) { 401, 403 -> error("Token ungültig oder ohne Rechte"); 400, 500 -> error("Home Assistant konnte das nicht ausführen (${r.code})") }
            if (!r.isSuccessful) error("Home Assistant meldet ${r.code}")
            r.body?.string().orEmpty()
        }
    }

    @Volatile private var inventoryCount = -1
    @Volatile private var aliases: Map<String, String> = emptyMap()
    @Volatile private var aliasAt = 0L
    @Volatile private var aliasCount = -1

    /** Sensor suffixes the app reads, as the companion app names them. */
    private val SUFFIXES = listOf(
        "battery_level", "battery_state", "charger_type", "battery_temperature", "battery_health", "battery_cycles", "battery_power",
        "remaining_charge_time", "next_alarm", "wifi_connection", "wifi_state", "network_type", "wifi_signal_strength", "wifi_frequency", "wifi_link_speed", "wifi_bssid", "hotspot_state", "interactive",
        "android_auto", "detected_activity", "ringer_mode", "do_not_disturb_sensor", "power_save", "bluetooth_connection",
        "internal_storage", "last_reboot", "is_charging", "heart_rate",
    )

    /**
     * Entities of one phone do not always share a prefix: after renaming the device in Home Assistant, new sensors get the
     * new name (sensor.galaxy_…) while old ones keep theirs (sensor.samsung_…). Ask Home Assistant per phone which entities
     * belong to its device and map "domain.<id>_<suffix>" (id from the battery level) to the real entity id.
     */
    private fun deviceAliases(base: String, token: String, body: String): Map<String, String> {
        val tpl = "{% for s in states.sensor if s.entity_id.endswith('_battery_level') %}{{ s.entity_id }}={{ device_entities(device_id(s.entity_id)) | join(',') }}\n{% endfor %}"
        val payload = kotlinx.serialization.json.buildJsonObject { put("template", JsonPrimitive(tpl)) }.toString()
        val req = Request.Builder().url("$base/api/template").header("Authorization", "Bearer $token").header("User-Agent", Http.USER_AGENT)
            .post(okhttp3.RequestBody.create("application/json".toMediaType(), payload)).build()
        val text = Http.lan(null, timeoutSeconds = 10).first.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("Vorlage: ${r.code}"); r.body?.string().orEmpty()
        }
        val out = mutableMapOf<String, String>()
        text.lines().forEach { line ->
            val key = line.substringBefore('=', "").trim(); if (!key.endsWith("_battery_level")) return@forEach
            val id = key.removePrefix("sensor.").removeSuffix("_battery_level")
            val ents = line.substringAfter('=').split(',').map { it.trim() }.filter { it.isNotEmpty() }
            ents.forEach { e ->
                val domain = e.substringBefore('.')
                if (domain == "device_tracker") out.putIfAbsent("device_tracker.$id", e)
                SUFFIXES.firstOrNull { e.replace("_wi_fi_", "_wifi_").replace("_battery_cycle_count", "_battery_cycles").endsWith("_$it") }?.let { suf -> out.putIfAbsent("$domain.${id}_$suf", e) }
            }
            val renamed = ents.count { !it.substringAfter('.').startsWith(id) }
            android.util.Log.i("HzHA", "$id: ${ents.size} Sensoren am Gerät" + (if (renamed > 0) ", $renamed mit anderem Namen" else ""))
        }
        return out.filter { (k, v) -> k != v }
    }

    /** Real entity id for "domain.<id>_<suffix>" (see [deviceAliases]). */
    fun entity(canonical: String) = aliases[canonical] ?: canonical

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

    internal fun parse(body: String, alias: Map<String, String> = emptyMap()): List<Phone> {
        val all = json.parseToJsonElement(body).jsonArray.mapNotNull { it as? JsonObject }
        val real = all.associateBy { (it["entity_id"] as? JsonPrimitive)?.contentOrNull.orEmpty() }
        // newer companion apps name some sensors differently ("wi_fi_" instead of "wifi_"): map them to one name
        val renames = listOf("_wi_fi_" to "_wifi_", "_battery_cycle_count" to "_battery_cycles")
        val alt = real.keys.mapNotNull { k -> renames.firstOrNull { k.contains(it.first) }?.let { (a, b) -> k.replace(a, b) to real.getValue(k) } }
        val byId = real + (alias.mapNotNull { (k, v) -> real[v]?.let { k to it } } + alt).filter { it.first !in real }
        fun st(o: JsonObject?) = (o?.get("state") as? JsonPrimitive)?.contentOrNull?.takeIf { it != "unavailable" && it != "unknown" && it.isNotBlank() }
        fun attr(o: JsonObject?, k: String) = (o?.get("attributes") as? JsonObject)?.get(k)?.let { it as? JsonPrimitive }?.contentOrNull
        // companion app phones: a battery level together with a battery state of the same device
        return real.keys.filter { it.startsWith("sensor.") && it.endsWith("_battery_level") }.mapNotNull { key ->
            val id = key.removePrefix("sensor.").removeSuffix("_battery_level")
            val stateKey = "sensor.${id}_battery_state"
            if (stateKey !in byId) return@mapNotNull null
            val lvl = byId[key]
            val alarm = st(byId["sensor.${id}_next_alarm"])?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
            val alarmApp = attr(byId["sensor.${id}_next_alarm"], "Package")?.takeIf { alarm != null && it.isNotBlank() }
            if (alarm != null) android.util.Log.i("HzHA", "$id Alarm: $alarm von ${alarmApp ?: "?"}")
            // SSID needs the "Wi-Fi Connection" sensor plus location permission on the phone; without it the app reports
            // "<unknown ssid>". Fall back to "Wi-Fi State" or the network type, then shown as plain "WLAN" (empty string).
            val ssidRaw = st(byId["sensor.${id}_wifi_connection"])
            val ssid = ssidRaw?.takeIf { !it.startsWith("<") }
            val wifiOn = st(byId["binary_sensor.${id}_wifi_state"])?.let { it == "on" }
            val netType = st(byId["sensor.${id}_network_type"])?.lowercase()
            val onWifi = ssid != null || (ssidRaw != null && ssidRaw.startsWith("<") && wifiOn == true) || netType == "wifi" ||
                (ssidRaw == null && wifiOn == true && netType == null)
            val wifi = ssid ?: if (onWifi) "" else null
            val wifiKnown = ssidRaw != null || wifiOn != null || netType != null
            val tracker = byId["device_tracker.$id"]
            val place = st(tracker)?.let { when (it) { "home" -> "Zuhause"; "not_home" -> "unterwegs"; else -> it.replaceFirstChar { c -> c.uppercase() } } }
            fun unit(e: String) = attr(byId[e], "unit_of_measurement").orEmpty()
            val extras = buildList {
                if (st(byId["binary_sensor.${id}_android_auto"]) == "on") add("Auto" to "Android Auto verbunden")
                st(byId["sensor.${id}_detected_activity"])?.let { a -> when (a) {
                    "still" -> "ruhig"; "walking", "on_foot" -> "zu Fuss"; "running" -> "rennt"; "on_bicycle" -> "auf dem Velo"; "in_vehicle" -> "im Fahrzeug"; else -> null
                }?.let { add("Aktivität" to it) } }
                st(byId["sensor.${id}_ringer_mode"])?.let { r -> add("Ton" to when (r) { "normal" -> "Klingeln"; "vibrate" -> "Vibration"; "silent" -> "lautlos"; else -> r }) }
                st(byId["sensor.${id}_do_not_disturb_sensor"])?.takeIf { it != "off" }?.let { d -> add("Nicht stören" to when (d) {
                    "priority_only" -> "nur Wichtiges"; "total_silence" -> "absolute Ruhe"; "alarms_only" -> "nur Wecker"; else -> d }) }
                if (st(byId["binary_sensor.${id}_power_save"]) == "on") add("Energiesparen" to "an")
                // without Wi-Fi some devices report -1 or 0 dBm
                st(byId["sensor.${id}_wifi_signal_strength"])?.toDoubleOrNull()?.takeIf { it < -10 }?.let { dbm ->
                    add("WLAN-Signal" to "${dbm.toInt()} dBm (" + when { dbm >= -60 -> "gut"; dbm >= -72 -> "mittel"; else -> "schwach" } + ")") }
                if (netType != null && netType != "wifi") add("Netz" to when (netType) { "cellular" -> "mobil"; "ethernet" -> "LAN"; "bluetooth" -> "über Bluetooth"; "none", "unavailable" -> "keins"; else -> netType })
                if (ssid != null || netType == "wifi") {
                    val ghz = st(byId["sensor.${id}_wifi_frequency"])?.toDoubleOrNull()?.let { if (it > 5900) "6 GHz" else if (it > 4000) "5 GHz" else "2,4 GHz" }
                    val mbit = st(byId["sensor.${id}_wifi_link_speed"])?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }?.let { "$it Mbit/s" }
                    listOfNotNull(ghz, mbit).joinToString(", ").takeIf { it.isNotEmpty() }?.let { add("WLAN" to it) }
                }
                if (st(byId["binary_sensor.${id}_hotspot_state"]) == "on") add("Hotspot" to "an")
                st(byId["sensor.${id}_bluetooth_connection"])?.toIntOrNull()?.takeIf { it > 0 }?.let { add("Bluetooth" to "$it verbunden") }
                st(byId["sensor.${id}_internal_storage"])?.toDoubleOrNull()?.let { v ->
                    add("Speicher" to (if (unit("sensor.${id}_internal_storage") == "%") "${v.toInt()} % frei" else "%.1f %s frei".format(v, unit("sensor.${id}_internal_storage")).trim())) }
                st(byId["sensor.${id}_last_reboot"])?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }?.let { t ->
                    add("Neustart" to t.atZoneSameInstant(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))) }
            }
            val heart = byId["sensor.${id}_heart_rate"]
            val bpm = st(heart)?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
            // the hint lists phone sensors, most of which a watch does not have
            val missing = if (heart != null) emptyList() else listOfNotNull(
                "Wi-Fi Connection".takeIf { ssidRaw == null },
                "Next Alarm".takeIf { "sensor.${id}_next_alarm" !in byId },
                "Interactive".takeIf { "binary_sensor.${id}_interactive" !in byId },
                "Battery Power".takeIf { "sensor.${id}_battery_power" !in byId },
                "Remaining Charge Time".takeIf { "sensor.${id}_remaining_charge_time" !in byId },
                "Battery Temperature".takeIf { "sensor.${id}_battery_temperature" !in byId },
                "Ringer Mode".takeIf { "sensor.${id}_ringer_mode" !in byId },
                "Do Not Disturb".takeIf { "sensor.${id}_do_not_disturb_sensor" !in byId },
                "Detected Activity".takeIf { "sensor.${id}_detected_activity" !in byId },
                "Storage".takeIf { "sensor.${id}_internal_storage" !in byId },
            )
            android.util.Log.i("HzHA", "$id WLAN: ssid=${if (ssidRaw == null) "fehlt" else if (ssid == null) ssidRaw.take(20) else "ok"}, " +
                "wifi_state=${wifiOn ?: "fehlt"}, network_type=${netType ?: "fehlt"}")
            Phone(
                id = id,
                name = deviceName(attr(lvl, "friendly_name"), id),
                battery = st(lvl)?.toDoubleOrNull()?.toInt(),
                batteryState = st(byId[stateKey])?.lowercase() ?: st(byId["binary_sensor.${id}_is_charging"])?.let { if (it == "on") "charging" else "discharging" },
                nextAlarm = alarm,
                alarmApp = alarmApp,
                wifi = wifi,
                chargerType = st(byId["sensor.${id}_charger_type"])?.lowercase()?.takeIf { it != "none" },
                temperature = st(byId["sensor.${id}_battery_temperature"])?.toDoubleOrNull(),
                health = st(byId["sensor.${id}_battery_health"])?.lowercase(),
                cycles = st(byId["sensor.${id}_battery_cycles"])?.toDoubleOrNull()?.toInt(),
                power = st(byId["sensor.${id}_battery_power"])?.toDoubleOrNull(),
                fullAt = byId["sensor.${id}_remaining_charge_time"]?.let { o ->
                    val min = st(o)?.toDoubleOrNull()?.takeIf { it > 0 } ?: return@let null
                    ((o["last_reported"] ?: o["last_updated"]) as? JsonPrimitive)?.contentOrNull
                        ?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }?.plusSeconds((min * 60).toLong())
                },
                screenOn = st(byId["binary_sensor.${id}_interactive"])?.let { it == "on" },
                wifiKnown = wifiKnown,
                bssid = st(byId["sensor.${id}_wifi_bssid"])?.lowercase()?.takeIf { it.length == 17 && it != "02:00:00:00:00:00" && ssid != null },
                place = place,
                extras = extras,
                missing = missing,
                watch = heart != null,
                heartRate = bpm,
                heartAt = heart?.takeIf { bpm != null }?.let { o -> ((o["last_reported"] ?: o["last_updated"]) as? JsonPrimitive)?.contentOrNull }
                    ?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() },
                // last contact: newest "last_reported" (HA 2024.3+, also set when a value is sent unchanged) or
                // "last_updated" over all sensors of this phone, not just the battery level (which only changes per percent)
                updated = (real.filterKeys { it.substringAfter('.').startsWith("${id}_") }.values +
                    alias.filterKeys { it.substringAfter('.').startsWith("${id}_") }.values.mapNotNull { real[it] })
                    .mapNotNull { o -> ((o["last_reported"] ?: o["last_updated"]) as? JsonPrimitive)?.contentOrNull?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() } }
                    .maxOrNull(),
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
        val canon = listOf("sensor.${phoneId}_battery_level", "sensor.${phoneId}_battery_state", "sensor.${phoneId}_charger_type",
            "sensor.${phoneId}_battery_temperature", "binary_sensor.${phoneId}_interactive", "sensor.${phoneId}_heart_rate")
        val ids = canon.map { entity(it) }
        val back = canon.associateBy { entity(it) }
        val start = Instant.now().minusSeconds(hours * 3600L)
        val url = "${base()}/api/history/period/$start?filter_entity_id=${ids.joinToString(",")}&minimal_response&no_attributes&significant_changes_only=0"
        val req = Request.Builder().url(url).header("Authorization", "Bearer ${Secrets.get(Secrets.HA_TOKEN).orEmpty()}").header("User-Agent", Http.USER_AGENT).build()
        val body = Http.lan(null, timeoutSeconds = 20).first.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("Verlauf: Home Assistant meldet ${r.code}")
            r.body?.string().orEmpty()
        }
        parseHistory(body).mapKeys { (k, _) -> back[k] ?: k }
    }

    /** Raw history of one entity since [from] (ms), with attributes. */
    internal suspend fun period(id: String, from: Long): String = withContext(Dispatchers.IO) {
        val url = "${base()}/api/history/period/${Instant.ofEpochMilli(from)}?filter_entity_id=$id&significant_changes_only=0"
        val req = Request.Builder().url(url).header("Authorization", "Bearer ${token()}").header("User-Agent", Http.USER_AGENT).build()
        Http.lan(null, timeoutSeconds = 20).first.newCall(req).execute().use { r -> if (!r.isSuccessful) error("Home Assistant meldet ${r.code}"); r.body?.string().orEmpty() }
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
