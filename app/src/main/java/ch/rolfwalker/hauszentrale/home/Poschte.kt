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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class ShopItem(
    val id: String, val listId: String, val name: String, val category: String?, val catalogKey: String?,
    val quantity: String?, val note: String?, val urgent: Boolean, val offer: Boolean, val optional: Boolean, val addedAt: String?,
)
/** A purchase: what, when (epoch ms) and by whom. */
data class ShopBought(val id: String, val listId: String, val name: String, val category: String?, val catalogKey: String?, val quantity: String?, val by: String?, val at: Long) {
    val entry get() = ShopEntry(name, category ?: "Andere", catalogKey.orEmpty())
}
data class ShopList(val id: String, val name: String, val items: List<ShopItem>)

/**
 * Rolf's shopping list app «Poschte!» (poschte.rolfwalker.ch): shows the lists and the last purchases and can
 * put articles on a list (ticking off stays in the app). The TV signs in once with a device
 * invitation from the app (Einstellungen → weiteres Gerät), the server then gives it its own device token, which can
 * be removed again in the app. Lists are read every 5 minutes on the TV, every minute while the list is open.
 */
object Poschte {
    data class State(val configured: Boolean = false, val me: String? = null, val lists: List<ShopList> = emptyList(), val bought: List<ShopBought> = emptyList(), val error: String? = null, val updatedAt: Long = 0) {
        val open get() = lists.sumOf { it.items.size }
        val urgent get() = lists.sumOf { l -> l.items.count { it.urgent } }
        fun openItem(listId: String, name: String) = lists.firstOrNull { it.id == listId }?.items?.firstOrNull { it.name.equals(name, true) }
        fun listName(id: String) = lists.firstOrNull { it.id == id }?.name.orEmpty()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var job: Job? = null
    private var users = 0
    private var bgUsers = 0
    private val gate = Mutex()
    /** «listId|name» while the server is being asked, so a second press does nothing. */
    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    val busy: StateFlow<Set<String>> = _busy
    /** Ids of the articles put on the list from this device since the start: only these can be taken off again here. */
    private val _mine = MutableStateFlow<Set<String>>(emptySet())
    val mine: StateFlow<Set<String>> = _mine
    private val _writeError = MutableStateFlow<String?>(null)
    val writeError: StateFlow<String?> = _writeError
    private val jsonType = "application/json".toMediaType()

    fun init(ctx: Context) { ShopCatalog.init(ctx); _state.value = State(configured = configured()) }

    fun configured() = Http.safe(Settings.poschteUrl) && Secrets.has(Secrets.POSCHTE_TOKEN)

    /** Picture of a catalogue article, as the server hands it to the web app. */
    fun picture(key: String?) = key?.takeIf { it.isNotBlank() && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }
        ?.let { "${Settings.poschteUrl.trimEnd('/')}/bilder/artikel/$it.webp" }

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
            while (isActive) { refresh(); delay(if (users > 0) 60_000 else 300_000) }
        }
        if (!want) { job?.cancel(); job = null }
    }

    /**
     * Signs in with an invitation link («https://poschte…/join#code») or the bare code. Returns an error text or null.
     * Only device invitations are accepted: a group invitation would create a new person on the list.
     */
    suspend fun connect(invite: String, deviceName: String): String? = withContext(Dispatchers.IO) {
        val text = invite.trim()
        val code = text.substringAfter('#', text).substringAfter("code=").trim()
        if (code.length < 10) return@withContext "Das sieht nicht nach einer Einladung aus"
        val base = if (Http.safe(text) && "/join" in text) text.substringBefore("/join") else Settings.poschteUrl.trimEnd('/')
        if (!Http.safe(base)) return@withContext "Nur https-Adressen"
        runCatching {
            val preview = post("$base/api/invites/preview", buildJsonObject { put("code", code) }.toString(), null)
            if (preview.s("type") != "device") error("Bitte in Poschte! eine Einladung für ein weiteres Gerät erstellen, keine Gruppen-Einladung")
            val r = post("$base/api/invites/redeem", buildJsonObject { put("code", code); put("deviceName", deviceName.take(60)) }.toString(), null)
            val token = r.s("token") ?: error("Server hat kein Gerät angelegt")
            Settings.poschteUrl = base
            Secrets.set(Secrets.POSCHTE_TOKEN, token)
            restart()
            refresh()
        }.fold({ it }, { it.message ?: "Fehler" })
    }

    fun disconnect() { Secrets.set(Secrets.POSCHTE_TOKEN, ""); restart() }

    suspend fun refresh(): String? = withContext(Dispatchers.IO) {
        if (!configured()) { _state.value = State(); return@withContext "Nicht angemeldet" }
        val err = gate.withLock { runCatching { load() } }.exceptionOrNull()?.let(::reason)
        if (err != null) _state.value = _state.value.copy(configured = true, error = err)
        err
    }

    fun busyKey(listId: String, name: String) = "$listId|${name.lowercase()}"
    fun clearWriteError() { _writeError.value = null }

    /**
     * Puts [e] on the list; if it was put there from this device a moment ago, takes it off again. Articles that are on
     * the list already for another reason stay untouched. Runs on after the screen is closed.
     */
    fun toggle(listId: String, e: ShopEntry) {
        val key = busyKey(listId, e.name)
        synchronized(_busy) { if (key in _busy.value) return; _busy.value += key }
        scope.launch {
            val err = gate.withLock {
                runCatching {
                    val there = _state.value.openItem(listId, e.name)
                    val base = Settings.poschteUrl.trimEnd('/')
                    when {
                        there == null -> {
                            val id = java.util.UUID.randomUUID().toString()
                            send("PUT", "$base/api/lists/$listId/items/$id", buildJsonObject { put("name", e.name.take(80)); put("category", e.category); put("catalogKey", e.key) }.toString())
                            _mine.value += id
                        }
                        there.id in _mine.value -> { send("DELETE", "$base/api/items/${there.id}", null); _mine.value -= there.id }
                        else -> return@runCatching
                    }
                }.exceptionOrNull().also { runCatching { load() } }   // also after an error: the article may have arrived anyway
            }
            _writeError.value = err?.let { "«${e.name}»: ${reason(it)}" }
            synchronized(_busy) { _busy.value -= key }
        }
    }

    private fun reason(t: Throwable) = if (t is java.io.IOException) "keine Verbindung zu Poschte!" else t.message ?: "Fehler"

    private fun send(method: String, url: String, body: String?) {
        val token = Secrets.get(Secrets.POSCHTE_TOKEN) ?: error("Nicht angemeldet")
        val req = Request.Builder().url(url).method(method, body?.toRequestBody(jsonType)).header("Authorization", "Bearer $token").header("User-Agent", Http.USER_AGENT).build()
        Http.client.newCall(req).execute().use { r ->
            if (r.isSuccessful) return
            val o = runCatching { json.parseToJsonElement(r.body.string()).obj() }.getOrNull()
            error(if (r.code == 401) "Gerät in Poschte! abgemeldet" else o.o("error").s("message") ?: "Server antwortet ${r.code}")
        }
    }

    private fun load() {
        val token = Secrets.get(Secrets.POSCHTE_TOKEN) ?: error("Nicht angemeldet")
        val body = Http.client.newCall(
            Request.Builder().url("${Settings.poschteUrl.trimEnd('/')}/api/sync").header("Authorization", "Bearer $token").header("User-Agent", Http.USER_AGENT).build()
        ).execute().use { r ->
            when (r.code) {
                200 -> r.body.string()
                401 -> error("Gerät in Poschte! abgemeldet")
                else -> error("Server antwortet ${r.code}")
            }
        }
        _state.value = parse(body)
    }

    /** The /api/sync snapshot as state (also used by the unit test). */
    internal fun parse(body: String): State {
        val o = json.parseToJsonElement(body).obj() ?: error("Unerwartete Antwort")
        val items = o.a("items")?.mapNotNull { e ->
            val i = e.obj() ?: return@mapNotNull null
            if (i.s("boughtAt") != null) return@mapNotNull null
            ShopItem(
                i.s("id") ?: return@mapNotNull null, i.s("listId").orEmpty(), i.s("name").orEmpty(), i.s("category"), i.s("catalogKey"),
                i.s("quantity")?.takeIf { it.isNotBlank() }, i.s("note")?.takeIf { it.isNotBlank() },
                i.b("urgent") ?: false, i.b("offer") ?: false, i.b("optional") ?: false, i.s("addedAt"),
            )
        }.orEmpty()
        val lists = o.a("lists")?.mapNotNull { e ->
            val l = e.obj() ?: return@mapNotNull null
            val id = l.s("id") ?: return@mapNotNull null
            ShopList(id, l.s("name").orEmpty(), items.filter { it.listId == id }.sortedWith(compareByDescending<ShopItem> { it.urgent }.thenBy { it.category.orEmpty() }.thenBy { it.name.lowercase() }))
        }.orEmpty()
        val people = o.a("groups")?.flatMap { it.obj().a("members").orEmpty() }?.mapNotNull { m -> m.obj().s("id")?.let { it to m.obj().s("name").orEmpty() } }.orEmpty().toMap() +
            listOfNotNull(o.o("me").s("id")?.let { it to o.o("me").s("name").orEmpty() })
        val bought = o.a("items")?.mapNotNull { e ->
            val i = e.obj() ?: return@mapNotNull null
            val at = i.s("boughtAt")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return@mapNotNull null
            ShopBought(
                i.s("id") ?: return@mapNotNull null, i.s("listId").orEmpty(), i.s("name").orEmpty(), i.s("category")?.takeIf { it.isNotBlank() }, i.s("catalogKey"),
                i.s("quantity")?.takeIf { it.isNotBlank() }, i.s("boughtBy")?.let { people[it] }?.takeIf { it.isNotBlank() }, at,
            )
        }.orEmpty().sortedByDescending { it.at }
        return State(true, o.o("me").s("name"), lists, bought, null, System.currentTimeMillis())
    }

    private fun post(url: String, body: String, token: String?): kotlinx.serialization.json.JsonObject {
        val req = Request.Builder().url(url).post(body.toRequestBody(jsonType)).header("User-Agent", Http.USER_AGENT)
        if (token != null) req.header("Authorization", "Bearer $token")
        return Http.client.newCall(req.build()).execute().use { r ->
            val text = r.body.string()
            val o = runCatching { json.parseToJsonElement(text).obj() }.getOrNull()
            if (!r.isSuccessful) error(o?.o("error")?.s("message") ?: o?.s("message") ?: "Server antwortet ${r.code}")
            o ?: error("Unerwartete Antwort")
        }
    }
}
