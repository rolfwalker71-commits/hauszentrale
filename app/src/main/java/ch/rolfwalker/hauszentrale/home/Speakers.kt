package ch.rolfwalker.hauszentrale.home

import android.content.Context
import android.util.Log
import ch.rolfwalker.hauszentrale.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.time.LocalTime

/**
 * Google Hubs and speakers through Home Assistant (media_player entities): what plays, volume, radio, and spoken
 * announcements (tts.speak). Uses the address and token of [HomeAssistant]; nothing talks to the speakers directly.
 */
object Speakers {
    private const val TAG = "HzSpeakers"

    data class Speaker(
        val id: String, val name: String, val state: String, val volume: Float?, val muted: Boolean,
        val title: String?, val artist: String?, val app: String?, val model: String?, val content: String?,
    ) {
        val available get() = state != "unavailable" && state != "unknown"
        /** Shows a page from [HubScreen] (of whichever device): a picture or silent video, no music. */
        val page get() = content != null && isPage(content)
        val playing get() = !page && (state == "playing" || state == "buffering")
        val active get() = playing || !page && state == "paused"
        /** Has a screen of its own that can show a picture (Nest Hub, Hub Max). */
        val hub get() = model?.contains("hub", true) == true
        /** A TV or TV box: an announcement would interrupt the programme. */
        val tv get() = model != null && listOf("tv", "chromecast", "shield", "bravia").any { model.contains(it, true) } && !model.contains("audio", true)

        fun what(): String = when {
            !available -> "nicht erreichbar"
            page && state != "off" -> "zeigt Infos"
            active -> (listOfNotNull(title, artist).distinct().joinToString(" · ").ifBlank { app ?: "Wiedergabe" }) + if (state == "paused") " (Pause)" else ""
            else -> "aus"
        }
    }

    data class State(val speakers: List<Speaker> = emptyList(), val tts: List<String> = emptyList(), val error: String? = null, val updatedAt: Long = 0)

    private val PAGE = Regex("http://[0-9.]+:\\d+/[0-9a-f]{32}\\.(png|mp4)")

    internal fun isPage(content: String) = PAGE.matches(content)

    data class Station(val name: String, val url: String)

    /** Swiss public radio, the official stream addresses. Own stations are added in the settings. */
    val BUILT_IN = listOf(
        Station("SRF 1", "https://stream.srg-ssr.ch/m/drs1/mp3_128"), Station("SRF 2 Kultur", "https://stream.srg-ssr.ch/m/drs2/mp3_128"),
        Station("SRF 3", "https://stream.srg-ssr.ch/m/drs3/mp3_128"), Station("SRF 4 News", "https://stream.srg-ssr.ch/m/drs4news/mp3_128"),
        Station("SRF Musikwelle", "https://stream.srg-ssr.ch/m/drsmw/mp3_128"), Station("SRF Virus", "https://stream.srg-ssr.ch/m/drsvirus/mp3_128"),
        Station("Swiss Pop", "https://stream.srg-ssr.ch/m/rsp/mp3_128"), Station("Swiss Classic", "https://stream.srg-ssr.ch/m/rsc_de/mp3_128"),
        Station("Swiss Jazz", "https://stream.srg-ssr.ch/m/rsj/mp3_128"),
    )
    fun ownStations(): List<Station> = parseStations(Settings.radioOwn)
    fun stations() = BUILT_IN + ownStations()
    internal fun parseStations(s: String) = s.lines().mapNotNull { l ->
        val (n, u) = l.split('|', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        if (n.isBlank() || !u.trim().startsWith("http")) null else Station(n.trim(), u.trim())
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val json = Json { ignoreUnknownKeys = true }
    private var users = 0
    private var job: Job? = null
    /** Last volume seen per speaker: an idle Cast device does not report one. */
    private val lastVolume = java.util.concurrent.ConcurrentHashMap<String, Float>()
    private val models = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Synchronized fun acquireView() {
        users++
        if (job?.isActive != true) job = scope.launch { while (isActive) { refresh(); delay(4_000) } }
    }
    @Synchronized fun releaseView() { users = (users - 1).coerceAtLeast(0); if (users == 0) { job?.cancel(); job = null } }

    fun forget() { _state.value = State() }

    private const val TEMPLATE = "{% set ns = namespace(l=[]) %}{% for s in states.media_player %}{% set ns.l = ns.l + [{'id': s.entity_id, 'name': s.name, 'state': s.state, " +
        "'volume': s.attributes.get('volume_level'), 'muted': s.attributes.get('is_volume_muted'), 'title': s.attributes.get('media_title'), 'artist': s.attributes.get('media_artist'), " +
        "'app': s.attributes.get('app_name'), 'content': s.attributes.get('media_content_id'), 'model': device_attr(s.entity_id, 'model')}] %}{% endfor %}" +
        "{{ {'players': ns.l, 'tts': states.tts | map(attribute='entity_id') | list} | to_json }}"

    suspend fun refresh() {
        if (!HomeAssistant.configured()) { _state.value = State(); return }
        runCatching { parse(HomeAssistant.post("/api/template", buildJsonObject { put("template", TEMPLATE) }.toString())) }.fold(
            { s -> remember(s.speakers); if (s.speakers.map { it.id } != _state.value.speakers.map { it.id }) Log.i(TAG, s.speakers.joinToString { "${it.id} (${it.model ?: "Modell unbekannt"})" } + "; Sprache: ${s.tts.size}"); _state.value = s },
            { _state.value = _state.value.copy(error = it.message ?: "Nicht erreichbar") },
        )
    }

    private fun remember(l: List<Speaker>) = l.forEach { s -> s.volume?.let { lastVolume[s.id] = it }; s.model?.let { models[s.id] = it } }

    internal fun parse(body: String): State {
        val o = json.parseToJsonElement(body).jsonObject
        return State(
            (o["players"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { p -> speaker(p) } }.sortedWith(compareBy({ it.name.lowercase() }, { it.id })),
            (o["tts"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, null, System.currentTimeMillis(),
        )
    }

    private fun speaker(p: JsonObject): Speaker? {
        fun s(k: String) = (p[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "None" }
        return Speaker(s("id") ?: return null, s("name") ?: s("id")!!, s("state") ?: "unknown", s("volume")?.toFloatOrNull(), s("muted") == "true", s("title"), s("artist"), s("app"), s("model"), s("content"))
    }

    /** From the full state list [HomeAssistant] loads anyway, so the start page knows what plays without more requests. */
    internal fun fromStates(all: List<JsonObject>) {
        val list = all.mapNotNull { o ->
            val id = (o["entity_id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("media_player.") } ?: return@mapNotNull null
            val a = o["attributes"] as? JsonObject
            fun at(k: String) = (a?.get(k) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            Speaker(id, at("friendly_name") ?: id, (o["state"] as? JsonPrimitive)?.contentOrNull ?: "unknown", at("volume_level")?.toFloatOrNull(), at("is_volume_muted") == "true",
                at("media_title"), at("media_artist"), at("app_name"), models[id], at("media_content_id"))
        }.sortedWith(compareBy({ it.name.lowercase() }, { it.id }))
        remember(list)
        _state.value = _state.value.copy(speakers = list, error = null, updatedAt = System.currentTimeMillis())
    }

    // --- control --------------------------------------------------------------------------------------------------

    /** Calls a Home Assistant action; returns an error text or null. */
    private suspend fun call(service: String, data: JsonObject): String? =
        runCatching { HomeAssistant.post("/api/services/$service", data.toString()) }.fold({ null }, { Log.w(TAG, "$service: ${it.message}"); it.message ?: "Fehler" })

    private suspend fun media(service: String, id: String, extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}): String? =
        call("media_player/$service", buildJsonObject { put("entity_id", id); extra() }).also { if (users > 0) { delay(400); refresh() } }

    suspend fun playPause(s: Speaker) = media(if (s.playing) "media_pause" else "media_play", s.id)
    suspend fun stop(id: String) = media("turn_off", id)
    suspend fun volume(id: String, v: Float) = media("volume_set", id) { put("volume_level", Math.round(v.coerceIn(0f, 1f) * 100) / 100.0) }
    /** Louder or quieter by 5 %; without a known volume Home Assistant takes its own step. */
    suspend fun step(s: Speaker, up: Boolean): String? {
        val v = s.volume ?: return media(if (up) "volume_up" else "volume_down", s.id)
        return volume(s.id, v + if (up) 0.05f else -0.05f)
    }

    suspend fun radio(id: String, st: Station) = media("play_media", id) {
        put("media_content_id", st.url); put("media_content_type", "audio/mp3")
        put("extra", buildJsonObject {
            put("stream_type", "LIVE")
            put("metadata", buildJsonObject { put("metadataType", 3); put("title", st.name) })
        })
    }

    /** A page of [HubScreen]: a silent video, or a picture if there is none. */
    suspend fun show(id: String, url: String) = media("play_media", id) { put("media_content_id", url); put("media_content_type", if (url.endsWith(".mp4")) "video/mp4" else "image/png") }

    suspend fun now(id: String): Speaker? { refresh(); return _state.value.speakers.firstOrNull { it.id == id } }

    /** State and content of a player since [from] (ms), oldest first; null if Home Assistant has no history. */
    suspend fun seen(id: String, from: Long): List<Pair<String, String?>>? = runCatching { parseSeen(HomeAssistant.period(id, from)) }.getOrElse { Log.w(TAG, "Verlauf: ${it.message}"); null }
    internal fun parseSeen(body: String): List<Pair<String, String?>> = (json.parseToJsonElement(body) as JsonArray).flatMap { it as JsonArray }.mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val st = (o["state"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        st to ((o["attributes"] as? JsonObject)?.get("media_content_id") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    // --- announcements ----------------------------------------------------------------------------------------------

    enum class Kind { TIMER, WARNING, WASTE, PHONE, MANUAL }

    fun quiet(t: LocalTime = LocalTime.now(), from: Int = Settings.speakQuietFrom, to: Int = Settings.speakQuietTo): Boolean = when {
        from == to -> false
        from < to -> t.hour in from until to
        else -> t.hour >= from || t.hour < to
    }

    /** Why nothing would be spoken right now, or null. */
    fun blocked(kind: Kind): String? = when {
        !HomeAssistant.configured() -> "Home Assistant ist nicht eingerichtet"
        !Settings.sound -> "Ton ist für die ganze App ausgeschaltet (Einstellungen → Warnungen und Ton)"
        !Settings.speakOn && kind != Kind.MANUAL -> "Durchsagen sind auf diesem Gerät ausgeschaltet"
        Settings.speakTo.isEmpty() -> "Noch kein Lautsprecher für Durchsagen gewählt"
        kind == Kind.TIMER && !Settings.speakTimer || kind == Kind.WARNING && !Settings.speakWarn || kind == Kind.WASTE && !Settings.speakWaste || kind == Kind.PHONE && !Settings.speakPhone -> "Diese Art ist ausgeschaltet"
        kind != Kind.MANUAL && quiet() -> "Ruhezeit bis %02d:00".format(Settings.speakQuietTo)
        else -> null
    }

    /** Speaks in the background if switched on; the box stays awake for it. */
    fun say(ctx: Context, kind: Kind, text: String) {
        blocked(kind)?.let { Log.i(TAG, "Durchsage $kind nicht gesprochen: $it"); return }
        val wl = ctx.getSystemService(android.os.PowerManager::class.java).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "hauszentrale:speak").apply { acquire(90_000) }
        scope.launch { try { speak(text) } finally { if (wl.isHeld) wl.release() } }
    }

    /** Speaks something once for good (kept over restarts); while it is blocked, e.g. in the quiet hours, it stays due. */
    fun once(ctx: Context, kind: Kind, key: String, text: String): Boolean {
        val p = ctx.getSharedPreferences("speakers", Context.MODE_PRIVATE)
        val said = p.getString("said", "")!!.lines().filter { it.isNotBlank() }
        if (key in said || blocked(kind) != null) return false
        p.edit().putString("said", (said + key).takeLast(60).joinToString("\n")).apply()
        say(ctx, kind, text)
        return true
    }

    private val speaking = Mutex()
    /** An announcement is on its way; the Hubs belong to it. */
    val busy get() = speaking.isLocked

    /** Speaks now on the chosen speakers; returns an error text or null. Volume and radio come back afterwards. */
    suspend fun speak(text: String): String? = speakNow(text).also { HubScreen.nudge() }

    private suspend fun speakNow(text: String): String? = withContext(Dispatchers.IO) { speaking.withLock {
        refresh()
        _state.value.error?.let { return@withLock it }
        val tts = _state.value.tts.firstOrNull() ?: return@withLock "Home Assistant hat keine Sprachausgabe (Integration «Google Translate text-to-speech» hinzufügen)"
        val before = _state.value.speakers.filter { it.id in Settings.speakTo && it.available }
        if (before.isEmpty()) return@withLock "Kein gewählter Lautsprecher erreichbar"
        val known = before.associate { it.id to (it.volume ?: lastVolume[it.id]) }
        val loud = Settings.speakVolume
        if (loud > 0) before.forEach { call("media_player/volume_set", buildJsonObject { put("entity_id", it.id); put("volume_level", loud / 100.0) }) }
        fun data(lang: Boolean) = buildJsonObject {
            put("entity_id", tts); put("media_player_entity_id", JsonArray(before.map { JsonPrimitive(it.id) }))
            put("message", text.take(300)); if (lang) put("language", "de")
        }
        // engines name German differently (de, de-DE); when "de" is refused, take the engine's own default
        val err = call("tts/speak", data(true))?.let { call("tts/speak", data(false)) }
        Log.i(TAG, "Durchsage an ${before.size} Lautsprecher: " + (err ?: "gesendet"))
        val radio = before.filter { it.playing }.mapNotNull { s -> stations().firstOrNull { it.url == s.content }?.let { s.id to it } }
        if (loud > 0 || radio.isNotEmpty()) {
            // wait until the sentence is over: roughly 14 characters a second, then until nothing plays any more
            if (err == null) {
                delay(3_000 + text.length * 70L)
                var n = 0
                while (n++ < 10) { refresh(); if (_state.value.speakers.none { it.id in known && it.playing }) break; delay(1_500) }
            }
            if (loud > 0) known.forEach { (id, v) ->
                // the announcement's own volume must not be taken for the usual one next time
                if (v == null) lastVolume.remove(id)
                else { call("media_player/volume_set", buildJsonObject { put("entity_id", id); put("volume_level", Math.round(v * 100) / 100.0) }); lastVolume[id] = v }
            }
            if (err == null) radio.forEach { (id, st) -> radio(id, st) }
        }
        err
    } }
}
