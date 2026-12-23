package ch.rolfwalker.hauszentrale.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Request
import java.io.File
import java.security.SecureRandom
import java.time.LocalDate
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Paperless-ngx, read only, with an API token the user enters in the app (stored in [Secrets]).
 * Without the code only numbers are shown; titles, thumbnails and the documents themselves need the code
 * (stored as a PBKDF2 hash, unlocked for a few minutes, five wrong tries lock it for five minutes).
 */
object Paperless {
    data class Doc(val id: Int, val title: String, val created: LocalDate?, val added: String?, val correspondent: String?, val type: String?, val tags: List<String>)

    data class Stats(
        val total: Int, val inbox: Int?, val thisMonth: Int?, val today: Int?, val correspondents: Int?, val tags: Int?, val types: Int?,
        val characters: Long?, val fileTypes: List<Pair<String, Int>>, val lastAdded: String?,
    )

    data class State(val configured: Boolean = false, val stats: Stats? = null, val error: String? = null, val updatedAt: Long = 0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var job: Job? = null
    private var users = 0
    private var bgUsers = 0
    private val json = Json { ignoreUnknownKeys = true }

    fun init(ctx: Context) { _state.value = State(configured = configured()) }

    fun configured() = base().isNotBlank() && Secrets.has(Secrets.PAPERLESS_TOKEN)

    private fun base() = Settings.paperlessUrl.trim().trimEnd('/').let { u -> if (u.isBlank() || u.startsWith("http")) u else "https://$u" }

    @Synchronized fun acquireView() { users++; update(); scope.launch { refresh() } }
    @Synchronized fun releaseView() { users = (users - 1).coerceAtLeast(0); update(); lock() }
    @Synchronized fun acquire() { bgUsers++; update() }
    @Synchronized fun release() { bgUsers = (bgUsers - 1).coerceAtLeast(0); update() }

    fun restart() {
        _state.value = State(configured = configured())
        synchronized(this) { job?.cancel(); job = null; update() }
    }

    @Synchronized private fun update() {
        val want = configured() && (users > 0 || bgUsers > 0)
        if (want && job?.isActive != true) job = scope.launch {
            while (isActive) { refresh(); delay(if (users > 0) 120_000 else 900_000) }
        }
        if (!want) { job?.cancel(); job = null }
    }

    // --- code ---------------------------------------------------------------------------------------------------

    @Volatile private var unlockedUntil = 0L
    @Volatile private var wrong = 0
    @Volatile private var blockedUntil = 0L

    fun hasCode() = Secrets.has(Secrets.PAPERLESS_PIN)
    fun unlocked() = System.currentTimeMillis() < unlockedUntil
    fun lock() { unlockedUntil = 0 }
    /** Keeps it open while the user is doing something. */
    fun touch() { if (unlocked()) unlockedUntil = System.currentTimeMillis() + 5 * 60_000 }

    fun setCode(code: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val enc = Base64.getEncoder()
        Secrets.set(Secrets.PAPERLESS_PIN, enc.encodeToString(salt) + ":" + enc.encodeToString(hash(code, salt)))
        lock()
    }

    /** Null when open, else the reason. */
    fun unlock(code: String): String? {
        val now = System.currentTimeMillis()
        if (now < blockedUntil) return "Gesperrt bis " + java.time.Instant.ofEpochMilli(blockedUntil).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withNano(0).toString().take(5)
        val stored = Secrets.get(Secrets.PAPERLESS_PIN)?.split(':') ?: return "Kein Code festgelegt"
        val dec = Base64.getDecoder()
        val ok = runCatching { java.security.MessageDigest.isEqual(hash(code, dec.decode(stored[0])), dec.decode(stored[1])) }.getOrDefault(false)
        if (ok) { wrong = 0; unlockedUntil = now + 5 * 60_000; return null }
        wrong++
        if (wrong >= 5) { wrong = 0; blockedUntil = now + 5 * 60_000; return "5-mal falsch: 5 Minuten gesperrt" }
        return "Falscher Code (noch ${5 - wrong} Versuche)"
    }

    private fun hash(code: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(code.toCharArray(), salt, 20_000, 256)).encoded

    // --- data ---------------------------------------------------------------------------------------------------

    private fun request(path: String): Request = Request.Builder().url(base() + path)
        .header("Authorization", "Token ${Secrets.get(Secrets.PAPERLESS_TOKEN).orEmpty()}")
        .header("Accept", "application/json").header("User-Agent", Http.USER_AGENT).build()

    private fun client() = Http.lan(null, timeoutSeconds = 20).first

    private fun get(path: String): String = client().newCall(request(path)).execute().use { r ->
        when (r.code) { 401, 403 -> error("API-Schlüssel ungültig"); 404 -> error("Keine Paperless-Schnittstelle unter dieser Adresse"); 406 -> error("Paperless lehnt die API-Version ab (406)") }
        if (!r.isSuccessful) error("Paperless meldet ${r.code}")
        r.body?.string().orEmpty()
    }

    private fun count(query: String): Int? = runCatching {
        (json.parseToJsonElement(get("/api/documents/?page_size=1&fields=id&$query")).jsonObject["count"] as? JsonPrimitive)?.intOrNull
    }.getOrNull()

    suspend fun refresh() {
        if (!configured()) { _state.value = State(); return }
        runCatching { loadStats() }.fold(
            { _state.value = State(true, it, null, System.currentTimeMillis()) },
            { _state.value = _state.value.copy(configured = true, error = it.message ?: "Nicht erreichbar"); android.util.Log.w("HzPaperless", "Fehler: ${it.message}") },
        )
    }

    /** Settings test: total number of documents, or throws. */
    suspend fun test(): String = withContext(Dispatchers.IO) { loadStats().let { "Verbunden: ${it.total} Dokumente" } }

    private suspend fun loadStats(): Stats = withContext(Dispatchers.IO) {
        val o = json.parseToJsonElement(get("/api/statistics/")).jsonObject
        fun i(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
        val types = (o["document_file_type_counts"] as? JsonArray)?.mapNotNull { e ->
            val x = e as? JsonObject ?: return@mapNotNull null
            val mime = (x["mime_type"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val n = (x["mime_type_count"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            mime to n
        }.orEmpty().sortedByDescending { it.second }
        val today = LocalDate.now()
        val last = runCatching {
            val l = json.parseToJsonElement(get("/api/documents/?page_size=1&ordering=-added&fields=id,added")).jsonObject
            ((l["results"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("added")?.let { (it as? JsonPrimitive)?.contentOrNull }
        }.getOrNull()
        Stats(
            total = i("documents_total")?.toInt() ?: 0, inbox = i("documents_inbox")?.toInt(),
            thisMonth = count("added__date__gte=${today.withDayOfMonth(1)}"), today = count("added__date__gte=$today"),
            correspondents = i("correspondent_count")?.toInt(), tags = i("tag_count")?.toInt(), types = i("document_type_count")?.toInt(),
            characters = i("character_count"), fileTypes = types, lastAdded = last,
        ).also { android.util.Log.i("HzPaperless", "${it.total} Dokumente, Eingang ${it.inbox}, diesen Monat ${it.thisMonth}") }
    }

    private var names: Triple<Map<Int, String>, Map<Int, String>, Map<Int, String>>? = null
    private var namesAt = 0L

    private fun names(): Triple<Map<Int, String>, Map<Int, String>, Map<Int, String>> {
        names?.takeIf { System.currentTimeMillis() - namesAt < 30 * 60_000 }?.let { return it }
        fun map(path: String) = runCatching {
            (json.parseToJsonElement(get("$path?page_size=1000&fields=id,name")).jsonObject["results"] as? JsonArray)?.mapNotNull { e ->
                val x = e as? JsonObject ?: return@mapNotNull null
                val id = (x["id"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                id to ((x["name"] as? JsonPrimitive)?.contentOrNull ?: "")
            }?.toMap().orEmpty()
        }.getOrDefault(emptyMap())
        return Triple(map("/api/correspondents/"), map("/api/document_types/"), map("/api/tags/")).also { names = it; namesAt = System.currentTimeMillis() }
    }

    /** The last documents (only when unlocked). */
    suspend fun recent(n: Int = 12): List<Doc> = withContext(Dispatchers.IO) {
        check(unlocked()) { "Gesperrt" }
        val (corr, types, tags) = names()
        val o = json.parseToJsonElement(get("/api/documents/?page_size=$n&ordering=-added&fields=id,title,created,created_date,added,correspondent,document_type,tags")).jsonObject
        (o["results"] as? JsonArray).orEmpty().mapNotNull { e ->
            val x = e as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (x[k] as? JsonPrimitive)?.contentOrNull
            Doc(
                id = (x["id"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null,
                title = s("title").orEmpty(),
                created = (s("created_date") ?: s("created"))?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                added = s("added"),
                correspondent = (x["correspondent"] as? JsonPrimitive)?.intOrNull?.let { corr[it] },
                type = (x["document_type"] as? JsonPrimitive)?.intOrNull?.let { types[it] },
                tags = (x["tags"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull?.let { t -> tags[t] } },
            )
        }
    }

    /** Thumbnail of a document (only when unlocked), small enough for a tile. */
    suspend fun thumb(id: Int): Bitmap? = withContext(Dispatchers.IO) {
        if (!unlocked()) return@withContext null
        runCatching {
            client().newCall(request("/api/documents/$id/thumb/")).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val bytes = r.body?.bytes() ?: return@use null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 })
            }
        }.getOrNull()
    }

    /**
     * The document for viewing (only when unlocked): the archived PDF (or the original image) in the app's cache.
     * The caller deletes the file when done; it never leaves the box.
     */
    suspend fun download(ctx: Context, id: Int): Pair<File, String> = withContext(Dispatchers.IO) {
        check(unlocked()) { "Gesperrt" }
        client().newCall(request("/api/documents/$id/preview/")).execute().use { r ->
            if (!r.isSuccessful) error("Dokument: Paperless meldet ${r.code}")
            val type = r.header("Content-Type").orEmpty()
            val f = File(ctx.cacheDir, "paperless-view").apply { delete() }
            r.body?.byteStream()?.use { input -> f.outputStream().use { input.copyTo(it) } }
            f to type
        }
    }

    fun clearCache(ctx: Context) { File(ctx.cacheDir, "paperless-view").delete() }
}
