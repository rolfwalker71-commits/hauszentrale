package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/** A birthday from an address book: day and month, the year only when it is known. */
data class Birthday(val name: String, val month: Int, val day: Int, val year: Int?) {
    /** Next time it comes round (today counts). */
    fun next(today: LocalDate = LocalDate.now()): LocalDate {
        fun at(y: Int) = if (month == 2 && day == 29 && !java.time.Year.isLeap(y.toLong())) LocalDate.of(y, 2, 28) else LocalDate.of(y, month, day)
        val d = at(today.year)
        return if (d.isBefore(today)) at(today.year + 1) else d
    }
    fun daysUntil(today: LocalDate = LocalDate.now()) = ChronoUnit.DAYS.between(today, next(today)).toInt()
    /** Age on the next birthday, null without a year. */
    fun turns(today: LocalDate = LocalDate.now()) = year?.let { next(today).year - it }
}

/**
 * Birthdays from up to two CardDAV address books (e.g. Hetzner webmail, Horde: https://webmail.your-server.de/rpc/).
 * The address books are found the standard way (current-user-principal → addressbook-home-set → collections),
 * all cards are read and only name and birthday are kept. Loaded once a day, kept for offline use.
 */
object Birthdays {
    const val ACCOUNTS = 2
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val xml = "application/xml; charset=utf-8".toMediaType()

    data class State(val configured: Boolean = false, val list: List<Birthday> = emptyList(), val error: String? = null, val updatedAt: Long = 0)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var loaded = false

    fun secretId(i: Int) = if (i == 0) Secrets.CARDDAV1_PASSWORD else Secrets.CARDDAV2_PASSWORD
    fun url(i: Int) = if (i == 0) Settings.carddav1Url else Settings.carddav2Url
    fun user(i: Int) = if (i == 0) Settings.carddav1User else Settings.carddav2User
    fun accountConfigured(i: Int) = url(i).startsWith("https://") && user(i).isNotBlank() && Secrets.has(secretId(i))
    fun configured() = (0 until ACCOUNTS).any { accountConfigured(it) }
    /** Read and shown only when switched on in the settings; the accounts still serve as calendar login. */
    fun active() = ch.rolfwalker.hauszentrale.data.Settings.birthdays && configured()
    fun off() { loaded = false; _state.value = State() }

    /** Upcoming birthdays, today first. */
    fun upcoming(n: Int = 50, today: LocalDate = LocalDate.now()) = _state.value.list.sortedWith(compareBy({ it.daysUntil(today) }, { it.name })).take(n)

    /** Called with the weather (every 15 minutes): loads once a day, notes on the day (and the evening before). */
    suspend fun tick(ctx: Context) {
        if (demoOn) return
        val prefs = ctx.getSharedPreferences("birthdays", Context.MODE_PRIVATE)
        if (!active()) { _state.value = State(); return }
        if (!loaded) {
            loaded = true
            prefs.getString("data", null)?.let { _state.value = State(true, decode(it), null, prefs.getLong("at", 0)) }
        }
        val today = LocalDate.now().toString()
        if (forceReload || prefs.getString("day", "") != today || _state.value.updatedAt == 0L) {
            // a load that brought the app down must not start again with every restart: at most every 2 hours
            val tried = prefs.getLong("triedAt", 0)
            if (forceReload || System.currentTimeMillis() - tried > 2 * 3600_000L) {
                forceReload = false
                prefs.edit().putLong("triedAt", System.currentTimeMillis()).commit()
                if (refresh(ctx) == null) prefs.edit().putString("day", today).apply()
            }
        }
        note(ctx, prefs)
    }

    /** Loads all accounts now; returns an error text or null. Keeps the old list if nothing could be read. */
    suspend fun refresh(ctx: Context): String? = withContext(Dispatchers.IO) {
        if (!active()) { _state.value = State(); return@withContext null }
        val all = mutableListOf<Birthday>()
        val errors = mutableListOf<String>()
        var anyOk = false
        for (i in 0 until ACCOUNTS) {
            if (!accountConfigured(i)) continue
            runCatching { load(url(i), user(i), Secrets.get(secretId(i)) ?: error("Passwort fehlt")) }
                .onSuccess { all += it; anyOk = true }
                .onFailure { errors += "Adressbuch ${i + 1}: ${it.message ?: "Fehler"}" }
        }
        val err = errors.joinToString(" · ").ifBlank { null }
        if (anyOk) {
            val list = all.distinctBy { it.name.lowercase() + it.month + "-" + it.day }
            val now = System.currentTimeMillis()
            _state.value = State(true, list, err, now)
            ctx.getSharedPreferences("birthdays", Context.MODE_PRIVATE).edit().putString("data", encode(list)).putLong("at", now).apply()
        } else _state.value = _state.value.copy(configured = true, error = err)
        err
    }

    /** Test of one account for the settings: number of contacts with a birthday, or an exception. */
    suspend fun test(url: String, user: String, pass: String): Int = withContext(Dispatchers.IO) { load(url, user, pass).size }

    /** Debug builds only: sample data for screenshots (am start … --ez demoBirthdays true). */
    @Volatile private var demoOn = false
    fun demo() {
        demoOn = true
        val t = LocalDate.now()
        fun at(n: Long, name: String, y: Int?) = t.plusDays(n).let { Birthday(name, it.monthValue, it.dayOfMonth, y) }
        _state.value = State(true, listOf(at(0, "Anna Muster", 1986), at(3, "Hans Beispiel", null), at(9, "Lea Probe", 2016), at(40, "Max Test", 1950)), null, System.currentTimeMillis())
    }

    /** After settings came in from another device: load again at the next tick. */
    fun reload() { loaded = false; forceReload = true }
    @Volatile private var forceReload = false

    fun reset(ctx: Context) {
        loaded = false
        ctx.getSharedPreferences("birthdays", Context.MODE_PRIVATE).edit().clear().apply()
        _state.value = State(active())
    }

    // --- CardDAV ---

    private fun load(start: String, user: String, pass: String): List<Birthday> {
        val auth = Credentials.basic(user, pass)
        val base = start.toHttpUrl()
        fun abs(href: String) = base.resolve(href.trim())?.toString() ?: error("Ungültiger Pfad")
        fun dav(method: String, url: String, depth: String, body: String): Pair<String, String> {
            val req = Request.Builder().url(url).header("Authorization", auth).header("Depth", depth)
                .method(method, body.toRequestBody(xml)).build()
            client.newCall(req).execute().use { r ->
                if (r.code == 401) error("Benutzer oder Passwort falsch")
                if (!r.isSuccessful && r.code != 207) error("Server antwortet ${r.code}")
                return r.request.url.toString() to r.body.string()
            }
        }
        /** REPORT with vCards: read as a stream, only the lines needed are kept (contact photos can be many MB). */
        fun cardsOf(url: String, body: String): List<String> {
            val req = Request.Builder().url(url).header("Authorization", auth).header("Depth", "1")
                .method("REPORT", body.toRequestBody(xml)).build()
            client.newCall(req).execute().use { r ->
                if (r.code == 401) error("Benutzer oder Passwort falsch")
                if (!r.isSuccessful && r.code != 207) error("Server antwortet ${r.code}")
                return addressData(r.body.charStream())
            }
        }
        // 1. who am I
        val (startUrl, p1) = dav("PROPFIND", start, "0", PROP_PRINCIPAL)
        val principal = tagText(p1, "current-user-principal")?.let { hrefs(it).firstOrNull() }?.let { base.resolve(it).toString() } ?: startUrl
        // 2. where are my address books
        val (_, p2) = dav("PROPFIND", principal, "0", PROP_HOME)
        val home = tagText(p2, "addressbook-home-set")?.let { hrefs(it).firstOrNull() }?.let { abs(it) } ?: principal
        // 3. which collections are address books
        val (_, p3) = dav("PROPFIND", home, "1", PROP_TYPE)
        val books = responses(p3).filter { isBook(it) }
            .mapNotNull { hrefs(it).firstOrNull() }.map { abs(it) }.distinct()
        if (books.isEmpty()) error("Kein Adressbuch gefunden")
        // 4. all cards with their data
        val cards = books.flatMap { book ->
            runCatching { cardsOf(book, QUERY) }.getOrNull()?.takeIf { it.isNotEmpty() }
                ?: run {
                    // servers without addressbook-query: list the cards, then fetch them in groups
                    val (_, list) = dav("PROPFIND", book, "1", PROP_ETAG)
                    val own = book.toHttpUrl().encodedPath
                    val cardHrefs = responses(list).filter { !isBook(it) }.mapNotNull { hrefs(it).firstOrNull() }.filter { abs(it).toHttpUrl().encodedPath != own }
                    cardHrefs.chunked(100).flatMap { chunk ->
                        val body = MULTIGET_HEAD + chunk.joinToString("") { "<d:href>" + it.replace("&", "&amp;").replace("<", "&lt;") + "</d:href>" } + "</c:addressbook-multiget>"
                        cardsOf(book, body)
                    }
                }
        }
        return cards.mapNotNull { parseVCard(it) }
    }

    // --- parsing (internal for tests) ---

    internal fun isBook(response: String) = Regex("<(?:[\\w-]+:)?addressbook[\\s/>]", RegexOption.IGNORE_CASE).containsMatchIn(response)

    internal fun tagText(xml: String, local: String): String? =
        Regex("<(?:[\\w-]+:)?$local\\b[^>]*>(.*?)</(?:[\\w-]+:)?$local>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(xml)?.groupValues?.get(1)

    internal fun hrefs(xml: String) = Regex("<(?:[\\w-]+:)?href\\b[^>]*>(.*?)</(?:[\\w-]+:)?href>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        .findAll(xml).map { unescape(it.groupValues[1]).trim() }.toList()

    internal fun responses(xml: String) = Regex("<(?:[\\w-]+:)?response\\b[^>]*>(.*?)</(?:[\\w-]+:)?response>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        .findAll(xml).map { it.groupValues[1] }.toList()

    internal fun addressData(xml: String) = addressData(java.io.StringReader(xml))

    /** Properties of a vCard that are kept; everything else (PHOTO, NOTE, …) is skipped while reading. */
    private val KEEP = setOf("BEGIN", "END", "VERSION", "FN", "N", "BDAY")

    /**
     * The vCards inside the `address-data` elements of a multistatus, read character by character from a stream:
     * entities and CDATA are resolved, and only the lines in [KEEP] are held (no regex over the whole answer, which
     * ran out of memory on the TV box with contact photos).
     */
    internal fun addressData(input: java.io.Reader): List<String> {
        val r = if (input is java.io.BufferedReader) input else java.io.BufferedReader(input, 16_384)
        val cards = mutableListOf<String>()
        val card = StringBuilder()
        val line = StringBuilder()
        var inData = false
        var skip = false          // the current line is not wanted: drop its characters
        var keptLast = false      // the previous line was kept (for folded continuation lines)
        fun endLine() {
            val l = line.toString().trimEnd('\r')
            line.setLength(0)
            if (skip) { skip = false; keptLast = false; return }
            if (l.isEmpty()) return
            if (l[0] == ' ' || l[0] == '\t') { if (keptLast) card.append(l.substring(1)); return }
            val key = l.substringBefore(':').substringBefore(';').substringAfterLast('.').uppercase()
            keptLast = key in KEEP
            if (keptLast) { if (card.isNotEmpty()) card.append('\n'); card.append(l) }
        }
        fun add(c: Char) {
            if (c == '\n') { endLine(); return }
            if (skip) return
            line.append(c)
            // a long line that is not one of ours (PHOTO): stop keeping it
            if (line.length == 400 || (line.length > 400 && line.length % 4096 == 0)) {
                val start = line.trimStart().toString()
                val folded = line.isNotEmpty() && (line[0] == ' ' || line[0] == '\t')
                val key = start.substringBefore(':').substringBefore(';').substringAfterLast('.').uppercase()
                if ((folded && !keptLast) || (!folded && key !in KEEP) || line.length > 16_384) { skip = true; line.setLength(0) }
            }
        }
        fun finishCard() {
            if (line.isNotEmpty()) endLine()
            skip = false; keptLast = false
            if (card.isNotBlank()) cards += card.toString()
            card.setLength(0)
        }
        val tag = StringBuilder()
        while (true) {
            val ch = r.read()
            if (ch < 0) break
            val c = ch.toChar()
            when {
                c == '<' -> {
                    tag.setLength(0)
                    // CDATA: raw text up to ]]>
                    r.mark(16)
                    val head = CharArray(8); val n = r.read(head)
                    if (n == 8 && String(head) == "![CDATA[") {
                        var a = -1; var b = -1
                        while (true) {
                            val x = r.read(); if (x < 0) break
                            if (a == ']'.code && b == ']'.code && x == '>'.code) break
                            if (a >= 0 && inData) add(a.toChar())
                            a = b; b = x
                        }
                        continue
                    }
                    r.reset()
                    while (true) { val x = r.read(); if (x < 0 || x == '>'.code) break; if (tag.length < 200) tag.append(x.toChar()) }
                    val t = tag.toString()
                    val closing = t.startsWith("/")
                    val local = t.removePrefix("/").substringBefore(' ').substringBefore('/').substringAfter(':')
                    if (local.equals("address-data", true)) {
                        if (closing) { if (inData) finishCard(); inData = false }
                        else if (!t.endsWith("/")) { inData = true; card.setLength(0); line.setLength(0); skip = false; keptLast = false }
                    }
                }
                !inData -> {}
                c == '&' -> {
                    val e = StringBuilder()
                    while (true) { val x = r.read(); if (x < 0 || x == ';'.code || e.length > 10) break; e.append(x.toChar()) }
                    val v = e.toString()
                    when {
                        v == "lt" -> add('<'); v == "gt" -> add('>'); v == "amp" -> add('&'); v == "quot" -> add('"'); v == "apos" -> add('\'')
                        v.startsWith("#x") || v.startsWith("#X") -> v.substring(2).toIntOrNull(16)?.let { add(it.toChar()) }
                        v.startsWith("#") -> v.substring(1).toIntOrNull()?.let { add(it.toChar()) }
                    }
                }
                else -> add(c)
            }
        }
        return cards
    }

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&#13;", "\r").replace("&#xD;", "\r").replace("&#10;", "\n").replace("&amp;", "&")

    /** Name and birthday from one vCard (3.0 or 4.0); null without a birthday. */
    internal fun parseVCard(card: String): Birthday? {
        val lines = card.replace("\r\n", "\n").replace("\n ", "").replace("\n\t", "").split('\n')
        fun prop(name: String) = lines.firstOrNull { l ->
            val key = l.substringBefore(':').substringBefore(';').substringAfterLast('.')
            key.equals(name, ignoreCase = true)
        }
        val bdayLine = prop("BDAY") ?: return null
        val raw = bdayLine.substringAfter(':').trim()
        val omitYear = bdayLine.substringBefore(':').contains("X-APPLE-OMIT-YEAR", ignoreCase = true)
        val (y, m, d) = parseDate(raw) ?: return null
        val name = prop("FN")?.substringAfter(':')?.let(::vText)?.takeIf { it.isNotBlank() }
            ?: prop("N")?.substringAfter(':')?.split(';')?.let { p -> listOfNotNull(p.getOrNull(1), p.getOrNull(0)).map(::vText).filter { it.isNotBlank() }.joinToString(" ") }?.takeIf { it.isNotBlank() }
            ?: return null
        val year = y?.takeIf { !omitYear && it in 1880..LocalDate.now().year && it != 1604 && it != 1900 }
        return runCatching { MonthDay.of(m, d); Birthday(name, m, d, year) }.getOrNull()
    }

    private fun vText(s: String) = s.replace("\\,", ",").replace("\\;", ";").replace("\\n", " ").replace("\\\\", "\\").trim()

    /** 19800315, 1980-03-15, 1980-03-15T00:00:00Z, --0315, --03-15. */
    private fun parseDate(s: String): Triple<Int?, Int, Int>? {
        val t = s.substringBefore('T')
        Regex("^(\\d{4})-?(\\d{2})-?(\\d{2})$").find(t)?.let { return Triple(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt()) }
        Regex("^--(\\d{2})-?(\\d{2})$").find(t)?.let { return Triple(null, it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
        return null
    }

    // --- notes ---

    private fun note(ctx: Context, prefs: android.content.SharedPreferences) {
        if (!Settings.overlay) return
        if (!ch.rolfwalker.hauszentrale.system.Device.isTv(ctx) || !ch.rolfwalker.hauszentrale.system.Device.canDrawOverlays(ctx)) return
        val now = LocalTime.now()
        val today = LocalDate.now()
        if (Settings.birthdayNotes && now.isAfter(LocalTime.of(8, 0)) && now.isBefore(LocalTime.of(21, 0)) && prefs.getString("noted", "") != today.toString()) {
            val list = _state.value.list.filter { it.daysUntil(today) == 0 }
            if (list.isNotEmpty()) {
                prefs.edit().putString("noted", today.toString()).apply()
                ch.rolfwalker.hauszentrale.system.WarningOverlay.birthday(ctx, "HEUTE GEBURTSTAG", list.map { line(it, today) })
            }
        }
        if (Settings.birthdayEve && now.isAfter(LocalTime.of(18, 0)) && now.isBefore(LocalTime.of(22, 30)) && prefs.getString("notedEve", "") != today.toString()) {
            val list = _state.value.list.filter { it.daysUntil(today) == 1 }
            if (list.isNotEmpty()) {
                prefs.edit().putString("notedEve", today.toString()).apply()
                ch.rolfwalker.hauszentrale.system.WarningOverlay.birthday(ctx, "MORGEN GEBURTSTAG", list.map { line(it, today) })
            }
        }
    }

    fun line(b: Birthday, today: LocalDate = LocalDate.now()) = b.name + (b.turns(today)?.let { " wird $it" } ?: "")

    private fun encode(list: List<Birthday>) = list.joinToString("\n") { "${it.month}|${it.day}|${it.year ?: ""}|${it.name.replace('\n', ' ')}" }
    private fun decode(s: String) = s.lines().mapNotNull { l ->
        runCatching { val f = l.split('|', limit = 4); Birthday(f[3], f[0].toInt(), f[1].toInt(), f[2].toIntOrNull()) }.getOrNull()
    }

    private const val PROP_PRINCIPAL = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:current-user-principal/></d:prop></d:propfind>"""
    private const val PROP_HOME = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:carddav"><d:prop><c:addressbook-home-set/></d:prop></d:propfind>"""
    private const val PROP_TYPE = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:displayname/></d:prop></d:propfind>"""
    private const val PROP_ETAG = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:getetag/><d:resourcetype/></d:prop></d:propfind>"""
    private const val MULTIGET_HEAD = """<?xml version="1.0" encoding="utf-8"?><c:addressbook-multiget xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:carddav"><d:prop><d:getetag/><c:address-data><c:prop name="VERSION"/><c:prop name="FN"/><c:prop name="N"/><c:prop name="BDAY"/></c:address-data></d:prop>"""
    private const val QUERY = """<?xml version="1.0" encoding="utf-8"?><c:addressbook-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:carddav"><d:prop><d:getetag/><c:address-data><c:prop name="VERSION"/><c:prop name="FN"/><c:prop name="N"/><c:prop name="BDAY"/></c:address-data></d:prop></c:addressbook-query>"""
}
