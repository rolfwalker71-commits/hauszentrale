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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/** A calendar of the account (from the CalDAV server). */
data class CalInfo(val href: String, val name: String, val color: Long?)

/** One appointment (recurring ones already expanded by the server). */
data class CalEvent(val cal: String, val title: String, val start: LocalDateTime, val end: LocalDateTime, val allDay: Boolean, val location: String?, val color: Long?, val image: String? = null, val code: String? = null) {
    /** Days it touches (an all-day event ends at midnight of the next day). */
    fun covers(d: LocalDate): Boolean {
        val last = if (allDay || end.toLocalTime() == LocalTime.MIDNIGHT) end.toLocalDate().minusDays(1) else end.toLocalDate()
        return !d.isBefore(start.toLocalDate()) && !d.isAfter(maxOf(last, start.toLocalDate()))
    }
}

/** How a shift looks: a symbol (emoji or short text) on a coloured square. */
data class ShiftLook(val symbol: String, val color: Long)

/**
 * Calendars over CalDAV (Hetzner webmail, Horde: https://webmail.your-server.de/rpc/) with the login of one of the
 * address books. Chosen calendars give the appointments; one calendar can be the shift plan of a person (e.g. the
 * events the Shiftplanner app writes), shown as its own card with a symbol per shift.
 */
object Agenda {
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val xml = "application/xml; charset=utf-8".toMediaType()

    data class State(
        val configured: Boolean = false, val calendars: List<CalInfo> = emptyList(), val events: List<CalEvent> = emptyList(),
        val error: String? = null, val updatedAt: Long = 0,
    ) {
        /** Shifts from Schichtklar when the server has any, else from the chosen calendar. */
        val shifts get() = events.filter { it.cal == SK }.ifEmpty { shiftCal().let { c -> if (c.isBlank()) emptyList() else events.filter { it.cal == c } } }
        val fromServer get() = events.any { it.cal == SK }
        val appointments get() = shiftCal().let { c -> events.filter { it.cal != c && it.cal != SK && it.cal in Settings.calShow } }
    }
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var loaded = false
    @Volatile private var forceReload = false

    fun account() = Settings.calAccount.coerceIn(0, Birthdays.ACCOUNTS - 1)
    fun loginReady() = Settings.calUrl.startsWith("https://") && Birthdays.user(account()).isNotBlank() && Secrets.has(Birthdays.secretId(account()))
    fun configured() = demoOn || skLinked() || loginReady() && (Settings.calShow.isNotEmpty() || Settings.calShift.isNotBlank())
    fun hasShifts() = Settings.calShift.isNotBlank() || _state.value.fromServer
    fun skLinked() = Secrets.get(Secrets.SCHICHTKLAR)?.isNotBlank() == true

    /** Shifts straight from Schichtklar (widget link with token): pictures, codes and colours of the shift types. */
    const val SK = "schichtklar"
    fun shiftCal() = Settings.calShift
    fun shiftName() = Settings.calShiftName.ifBlank { "Schichten" }

    /** Every 15 minutes with the weather: reads again after 30 minutes (or at once after a change). */
    suspend fun tick(ctx: Context) {
        if (demoOn) return
        val prefs = ctx.getSharedPreferences("agenda", Context.MODE_PRIVATE)
        if (!loaded) {
            loaded = true
            _state.value = State(configured(), decodeCals(prefs.getString("cals", "") ?: ""), decodeEvents(prefs.getString("events", "") ?: ""), null, prefs.getLong("at", 0))
        }
        if (!configured()) { _state.value = _state.value.copy(configured = false, events = emptyList()); return }
        val skNew = skLinked() && prefs.getLong("skAt", 0) == 0L  // linked but never read: at once
        if (forceReload || skNew || System.currentTimeMillis() - _state.value.updatedAt > 30 * 60_000L) { forceReload = false; refresh(ctx) }
    }

    fun reload() { forceReload = true; loaded = false }

    /** Debug builds only: sample shifts and appointments (am start … --ez demoAgenda true). */
    fun demo() {
        Settings.calShift = "demo-shift"; Settings.calShowRaw = "demo-cal"; if (Settings.calShiftName.isBlank()) Settings.calShiftName = "Valentyna"
        val t = LocalDate.now()
        fun sh(n: Long, title: String, h1: Int, h2: Int) = CalEvent("demo-shift", title, t.plusDays(n).atTime(h1, 0), t.plusDays(n).atStartOfDay().plusHours(h2.toLong()), false, null, null, null, CODES[title])
        fun allDay(n: Long, title: String) = CalEvent("demo-shift", title, t.plusDays(n).atStartOfDay(), t.plusDays(n + 1).atStartOfDay(), true, null, null, null, CODES[title])
        val ev = listOf(sh(0, "Frühdienst", 6, 14), sh(1, "Spätdienst", 13, 21), allDay(2, "Frei"), sh(3, "Nachtdienst", 21, 30), sh(5, "Frühdienst", 6, 14), allDay(6, "Urlaub"),
            CalEvent("demo-cal", "Zahnarzt", t.atTime(16, 30), t.atTime(17, 15), false, "Altdorf", 0xFF5B8FD9),
            CalEvent("demo-cal", "Elternabend", t.plusDays(1).atTime(19, 0), t.plusDays(1).atTime(21, 0), false, null, 0xFF4FA35B))
        loaded = true
        _state.value = State(true, listOf(CalInfo("demo-shift", "Arbeitsplan Valentyna", null), CalInfo("demo-cal", "Familie", 0xFF5B8FD9)), ev.sortedBy { it.start }, null, System.currentTimeMillis())
        demoOn = true
    }
    @Volatile private var demoOn = false
    private val CODES = mapOf("Frühdienst" to "F2", "Spätdienst" to "S1", "Nachtdienst" to "N", "Frei" to "FR", "Urlaub" to "U")

    /** Reads the chosen calendars now; returns an error text or null. */
    suspend fun refresh(ctx: Context): String? = withContext(Dispatchers.IO) {
        if (demoOn || !configured()) return@withContext null
        val wanted = if (!loginReady()) emptyList() else (Settings.calShow + Settings.calShift).filter { it.isNotBlank() }.distinct()
        val cals = _state.value.calendars
        val all = mutableListOf<CalEvent>(); val errors = mutableListOf<String>(); var ok = false
        val today = LocalDate.now()
        val from = minOf(today.minusDays(1), today.withDayOfMonth(1).minusDays(7)); val to = today.plusDays(45)
        for (href in wanted) {
            runCatching { events(href, from, to, cals.firstOrNull { it.href == href }?.color) }
                .onSuccess { all += it; ok = true }
                .onFailure { errors += (cals.firstOrNull { c -> c.href == href }?.name ?: "Kalender") + ": " + (it.message ?: "Fehler") }
        }
        if (!skLinked()) android.util.Log.i("Schichtklar", "Kein Schichtklar-Link auf diesem Gerät")
        else {
            runCatching { schichtklar(ctx) }
                .onSuccess { all += it; ok = true }
                .onFailure { e ->
                    all += _state.value.events.filter { it.cal == SK }  // keep the last plan
                    errors += "Schichtklar: " + (e.message ?: "Fehler")
                    android.util.Log.w("Schichtklar", "Abgleich fehlgeschlagen: ${e.message}")
                }
        }
        val err = errors.joinToString(" · ").ifBlank { null }
        if (ok) {
            val list = all.sortedWith(compareBy({ it.start }, { it.title }))
            val now = System.currentTimeMillis()
            _state.value = State(true, cals, list, err, now)
            ctx.getSharedPreferences("agenda", Context.MODE_PRIVATE).edit().putString("events", encodeEvents(list)).putLong("at", now).apply()
        } else _state.value = _state.value.copy(configured = true, error = err)
        err
    }

    /** Settings: all calendars of the account (also kept for later). */
    suspend fun discover(ctx: Context, url: String, user: String, pass: String): List<CalInfo> = withContext(Dispatchers.IO) {
        val list = calendars(url, user, pass)
        ctx.getSharedPreferences("agenda", Context.MODE_PRIVATE).edit().putString("cals", encodeCals(list)).apply()
        _state.value = _state.value.copy(calendars = list)
        list
    }

    // --- view helpers ---

    /** Shifts of one day (normally one). */
    fun shiftsOn(d: LocalDate, st: State = _state.value) = st.shifts.filter { if (it.allDay) it.covers(d) else it.start.toLocalDate() == d }  // a night shift counts on the day it starts

    /** Appointments from now on, for [days] days. */
    fun upcoming(days: Int = 14, st: State = _state.value): List<CalEvent> {
        val now = LocalDateTime.now(); val until = LocalDate.now().plusDays(days.toLong())
        return st.appointments.filter { (it.allDay && !it.end.toLocalDate().isBefore(LocalDate.now().plusDays(1))) || (!it.allDay && it.end.isAfter(now)) }
            .filter { !it.start.toLocalDate().isAfter(until) }
    }

    fun timeText(e: CalEvent): String = when {
        e.allDay -> "ganzer Tag"
        else -> e.start.format(HM) + "–" + e.end.format(HM)
    }

    private val HM = DateTimeFormatter.ofPattern("HH:mm")

    /** True when a symbol was chosen in the settings for this shift (it then wins over the Schichtklar picture). */
    fun hasOwnSymbol(title: String) = title.trim().lowercase().let { k -> Settings.shiftSymbols.any { it.substringBefore('|').lowercase() == k } }

    /** Look of a shift event: own symbol from the settings, else the Schichtklar code, else guessed from the name. */
    fun look(e: CalEvent): ShiftLook {
        if (hasOwnSymbol(e.title)) return look(e.title, e.color)
        val art = ShiftArt.find(e.code, e.title)
        val color = if (e.cal == SK) e.color ?: art?.color else art?.color ?: e.color
        return if (!e.code.isNullOrBlank()) ShiftLook(e.code, color ?: guess(e.title, null).color) else guess(e.title, color)
    }

    fun hasPicture(e: CalEvent?) = e != null && !hasOwnSymbol(e.title) && (e.image != null || ShiftArt.find(e.code, e.title)?.file != null)

    /** Redraw after the shift pictures changed. */
    fun touch() { _state.value = _state.value.copy() }

    /** Symbol and colour of a shift: chosen in the settings, else guessed from the name. */
    fun look(title: String, color: Long? = null): ShiftLook {
        val key = title.trim().lowercase()
        Settings.shiftSymbols.firstOrNull { it.substringBefore('|').lowercase() == key }?.split('|')?.let { p ->
            if (p.size >= 3) return ShiftLook(p[1], p[2].toLongOrNull(16) ?: 0xFF5A6B80)
        }
        return guess(title, color)
    }

    internal fun guess(title: String, color: Long?): ShiftLook {
        val t = title.lowercase()
        fun has(vararg w: String) = w.any { t.contains(it) }
        return when {
            has("nacht", "night") -> ShiftLook("🌙", 0xFF3F5BA8)
            has("früh", "frueh", "morgen", "early") -> ShiftLook("🌅", 0xFFE8923A)
            has("spät", "spaet", "abend", "late") -> ShiftLook("🌇", 0xFF8A5BC4)
            has("urlaub", "ferien", "vacation") -> ShiftLook("🌴", 0xFF2FA89A)
            has("krank", "sick") -> ShiftLook("🤒", 0xFFD9534F)
            has("frei", "free", "ruhetag", "off") -> ShiftLook("🏠", 0xFF4FA35B)
            has("schule", "kurs", "weiterbildung") -> ShiftLook("📚", 0xFF5B8FD9)
            has("tag", "mittel", "day") -> ShiftLook("☀️", 0xFFD9B23A)
            else -> ShiftLook(title.trim().split(Regex("\\s+")).take(2).joinToString("") { it.take(1) }.uppercase().ifBlank { "?" }.take(2), color ?: PALETTE[Math.floorMod(t.hashCode(), PALETTE.size)])
        }
    }

    val PALETTE = listOf(0xFFE8923A, 0xFF8A5BC4, 0xFF3F5BA8, 0xFF4FA35B, 0xFF2FA89A, 0xFFD9534F, 0xFFD9B23A, 0xFF5B8FD9, 0xFFEC6EA0, 0xFF7A8696)
    val SYMBOLS = listOf("🌅", "☀️", "🌇", "🌙", "🏠", "🌴", "🤒", "📚", "⏰", "🏥", "🚑", "☕", "⭐", "❌")

    // --- CalDAV ---

    private fun dav(auth: String, method: String, url: String, depth: String, body: String): Pair<String, String> {
        val req = Request.Builder().url(url).header("Authorization", auth).header("Depth", depth).method(method, body.toRequestBody(xml)).build()
        client.newCall(req).execute().use { r ->
            if (r.code == 401) error("Benutzer oder Passwort falsch")
            if (!r.isSuccessful && r.code != 207) error("Server antwortet ${r.code}")
            return r.request.url.toString() to r.body.string()
        }
    }

    private fun calendars(start: String, user: String, pass: String): List<CalInfo> {
        val auth = Credentials.basic(user, pass)
        val base = start.toHttpUrl()
        fun abs(h: String) = base.resolve(h.trim())?.toString() ?: error("Ungültiger Pfad")
        val (startUrl, p1) = dav(auth, "PROPFIND", start, "0", PROP_PRINCIPAL)
        val principal = Birthdays.tagText(p1, "current-user-principal")?.let { Birthdays.hrefs(it).firstOrNull() }?.let { abs(it) } ?: startUrl
        val (_, p2) = dav(auth, "PROPFIND", principal, "0", PROP_HOME)
        val home = Birthdays.tagText(p2, "calendar-home-set")?.let { Birthdays.hrefs(it).firstOrNull() }?.let { abs(it) } ?: principal
        val (_, p3) = dav(auth, "PROPFIND", home, "1", PROP_CALS)
        val list = Birthdays.responses(p3).filter { isCalendar(it) && supportsEvents(it) }.mapNotNull { r ->
            val href = Birthdays.hrefs(r).firstOrNull()?.let { abs(it) } ?: return@mapNotNull null
            val name = Birthdays.tagText(r, "displayname")?.trim()?.takeIf { it.isNotBlank() } ?: href.trimEnd('/').substringAfterLast('/')
            CalInfo(href, unescape(name), Birthdays.tagText(r, "calendar-color")?.let(::parseColor))
        }.distinctBy { it.href }
        if (list.isEmpty()) error("Kein Kalender gefunden")
        return list.sortedBy { it.name.lowercase() }
    }

    private fun events(href: String, from: LocalDate, to: LocalDate, calColor: Long?): List<CalEvent> {
        if (!loginReady()) error("Anmeldung fehlt")
        val auth = Credentials.basic(Birthdays.user(account()), Secrets.get(Birthdays.secretId(account())) ?: error("Passwort fehlt"))
        val f = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
        val s = from.atStartOfDay(ZoneId.systemDefault()).withZoneSameInstant(ZoneOffset.UTC).format(f)
        val e = to.atStartOfDay(ZoneId.systemDefault()).withZoneSameInstant(ZoneOffset.UTC).format(f)
        val (_, body) = dav(auth, "REPORT", href, "1", query(s, e))
        return calendarData(body).flatMap { parseIcs(it, href, calColor) }
    }

    // --- parsing (internal for tests) ---

    internal fun isCalendar(r: String) = Regex("<(?:[\\w-]+:)?calendar[\\s/>]", RegexOption.IGNORE_CASE).containsMatchIn(Birthdays.tagText(r, "resourcetype") ?: "")

    /** Calendars that hold only tasks (VTODO) are left out. */
    internal fun supportsEvents(r: String): Boolean {
        val set = Birthdays.tagText(r, "supported-calendar-component-set") ?: return true
        return set.contains("VEVENT", ignoreCase = true)
    }

    internal fun calendarData(xml: String) = Regex("<(?:[\\w-]+:)?calendar-data\\b[^>]*>(.*?)</(?:[\\w-]+:)?calendar-data>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        .findAll(xml).map { unescape(it.groupValues[1].removePrefix("<![CDATA[").removeSuffix("]]>")) }.toList()

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&#13;", "\r").replace("&#xD;", "\r").replace("&#10;", "\n").replace("&amp;", "&")

    /** "#RRGGBB" or "#RRGGBBAA" → ARGB. */
    internal fun parseColor(s: String): Long? {
        val h = s.trim().removePrefix("#")
        return when (h.length) { 6 -> h.toLongOrNull(16)?.let { 0xFF000000 or it }; 8 -> h.take(6).toLongOrNull(16)?.let { 0xFF000000 or it }; else -> null }
    }

    /** All VEVENTs of one iCalendar object. */
    internal fun parseIcs(ics: String, cal: String, calColor: Long?): List<CalEvent> {
        val lines = ics.replace("\r\n", "\n").replace("\n ", "").replace("\n\t", "").split('\n')
        val out = mutableListOf<CalEvent>()
        var inEvent = false; var props = mutableListOf<String>()
        for (l in lines) {
            when {
                l.equals("BEGIN:VEVENT", true) -> { inEvent = true; props = mutableListOf() }
                l.equals("END:VEVENT", true) -> { inEvent = false; event(props, cal, calColor)?.let { out += it } }
                inEvent -> props += l
            }
        }
        return out
    }

    private fun event(props: List<String>, cal: String, calColor: Long?): CalEvent? {
        fun line(name: String) = props.firstOrNull { it.substringBefore(':').substringBefore(';').equals(name, true) }
        fun value(name: String) = line(name)?.substringAfter(':')
        if (value("STATUS")?.equals("CANCELLED", true) == true) return null
        val title = value("SUMMARY")?.let(::text)?.takeIf { it.isNotBlank() } ?: "(ohne Titel)"
        val (start, allDay) = time(line("DTSTART") ?: return null) ?: return null
        val end = line("DTEND")?.let { time(it)?.first }
            ?: value("DURATION")?.let { runCatching { start.plus(java.time.Duration.parse(it.trim())) }.getOrNull() }
            ?: if (allDay) start.plusDays(1) else start.plusHours(1)
        val color = value("COLOR")?.let { cssColor(it) } ?: calColor
        // Schichtklar attaches the clay picture of the shift as a link (ATTACH / URL)
        val image = props.filter { it.substringBefore(':').substringBefore(';').uppercase() in setOf("ATTACH", "URL") }
            .map { it.substringAfter(':').trim() }.firstOrNull { it.startsWith("https://") && (it.contains("/uploads/") || Regex("\\.(png|jpe?g|webp)(\\?.*)?$", RegexOption.IGNORE_CASE).containsMatchIn(it)) }
        // Shiftplanner writes "F2 · Frühdienst": code and name
        val m = Regex("""^\s*([^\s·]{1,6})\s+·\s+(.+)$""").find(title)
        return CalEvent(cal, m?.groupValues?.get(2)?.trim() ?: title, start, end, allDay, value("LOCATION")?.let(::text)?.takeIf { it.isNotBlank() }, color, image, m?.groupValues?.get(1))
    }

    /** iCalendar text: \, \; \n and \\ unescaped; some servers escape twice ("\\,"), so it runs until nothing is left. */
    internal fun text(s: String): String {
        var t = s
        repeat(3) {
            val sb = StringBuilder(); var i = 0
            while (i < t.length) {
                val c = t[i]
                if (c == '\\' && i + 1 < t.length) {
                    when (val n = t[i + 1]) { 'n', 'N' -> sb.append(", "); ',', ';', '\\' -> sb.append(n); else -> sb.append(c).append(n) }
                    i += 2
                } else { sb.append(c); i++ }
            }
            if (sb.toString() == t) return@repeat
            t = sb.toString()
        }
        return t.replace(Regex("\\\\(?=[,;])"), "").replace(Regex(",\\s*,"), ",").trim().trim(',').trim()
    }

    /** DTSTART;VALUE=DATE:20261218 · DTSTART:20261218T080000Z · DTSTART;TZID=Europe/Zurich:20261218T080000 → local time. */
    internal fun time(line: String): Pair<LocalDateTime, Boolean>? {
        val params = line.substringBefore(':')
        val v = line.substringAfter(':').trim()
        val zone = ZoneId.systemDefault()
        return runCatching {
            when {
                v.length == 8 -> LocalDate.parse(v, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay() to true
                v.endsWith("Z") -> Instant.from(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssX").parse(v)).atZone(zone).toLocalDateTime() to false
                else -> {
                    val local = LocalDateTime.parse(v.take(15), DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))
                    val tz = Regex("TZID=([^;:]+)").find(params)?.groupValues?.get(1)?.trim('"')
                    val z = tz?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: zone
                    local.atZone(z).withZoneSameInstant(zone).toLocalDateTime() to false
                }
            }
        }.getOrNull()
    }

    private fun cssColor(s: String): Long? = parseColor(s) ?: when (s.trim().lowercase()) {
        "red" -> 0xFFD9534F; "orange" -> 0xFFE8923A; "yellow", "gold" -> 0xFFD9B23A; "green" -> 0xFF4FA35B; "blue" -> 0xFF3F5BA8
        "purple", "violet" -> 0xFF8A5BC4; "teal", "turquoise" -> 0xFF2FA89A; "pink" -> 0xFFEC6EA0; "gray", "grey" -> 0xFF7A8696; else -> null
    }

    // --- Schichtklar ---

    private val DMY = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    /** Where the shifts come from, for the settings. */
    fun shiftSource(ctx: Context, st: State = _state.value): String {
        val p = ctx.getSharedPreferences("agenda", Context.MODE_PRIVATE)
        val at = p.getLong("skAt", 0)
        return when {
            st.fromServer -> "Schichten aus Schichtklar: ${p.getInt("skCount", 0)} Tage mit Schicht" + (if (at > 0) " · Stand ${java.time.Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))}" else "")
            skLinked() && at > 0 && Settings.calShift.isNotBlank() -> "Schichten aus dem Kalender (Schichtklar ist noch leer)"
            skLinked() && at > 0 -> "Schichtklar ist noch leer"
            !skLinked() && Settings.calShift.isNotBlank() -> "Schichten aus dem Kalender. Kein Schichtklar-Link auf diesem Gerät: oben einfügen oder vom Handy übertragen"
            !skLinked() -> "Kein Schichtklar-Link auf diesem Gerät: oben einfügen oder vom Handy übertragen"
            Settings.calShift.isNotBlank() -> "Schichten aus dem Kalender (Schichtklar noch nicht gelesen)"
            else -> "Noch keine Schichten"
        }
    }

    /** The plan straight from Schichtklar (/api/widget/data, read only): one shift per day with code, colour, times and picture. */
    private fun schichtklar(ctx: Context): List<CalEvent> {
        val link = Secrets.get(Secrets.SCHICHTKLAR)?.takeIf { it.isNotBlank() } ?: return emptyList()
        val origin = Regex("^https://[^/]+").find(link)?.value ?: error("Link ungültig")
        val body = ch.rolfwalker.hauszentrale.net.Http.client.newCall(Request.Builder().url(link).header("User-Agent", ch.rolfwalker.hauszentrale.net.Http.USER_AGENT).build()).execute().use { r ->
            if (r.code == 401) error("Link ungültig, in Schichtklar unter Widgets neu kopieren")
            if (!r.isSuccessful) error("HTTP ${r.code}")
            r.body.string()
        }
        val days = (kotlinx.serialization.json.Json.parseToJsonElement(body) as? kotlinx.serialization.json.JsonObject)?.get("days") as? kotlinx.serialization.json.JsonArray ?: error("Unerwartete Antwort")
        fun kotlinx.serialization.json.JsonObject.s(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        fun kotlinx.serialization.json.JsonObject.b(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
        val list = days.mapNotNull { d ->
            val o = d as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val date = runCatching { LocalDate.parse(o.s("date")) }.getOrNull() ?: return@mapNotNull null
            val sh = o["shift"] as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val start = sh.s("start")?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
            val endT = sh.s("end")?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
            val allDay = sh.b("allDay") || start == null || endT == null
            val from = if (allDay) date.atStartOfDay() else date.atTime(start)
            val to = if (allDay) date.plusDays(1).atStartOfDay() else date.atTime(endT).let { if (!it.isAfter(from)) it.plusDays(1) else it }
            val pic = (sh.s("image") ?: sh.s("thumb"))?.let { if (it.startsWith("http")) it else origin + it }
            val code = sh.s("code")?.trim()?.ifBlank { null }
            CalEvent(SK, sh.s("name")?.trim()?.ifBlank { null } ?: code ?: "Schicht", from, to, allDay, null, sh.s("color")?.let(::parseColor), pic, code)
        }
        ctx.getSharedPreferences("agenda", Context.MODE_PRIVATE).edit().putLong("skAt", System.currentTimeMillis()).putInt("skCount", list.size).apply()
        val first = days.firstOrNull()?.let { (it as? kotlinx.serialization.json.JsonObject)?.s("date") }; val last = days.lastOrNull()?.let { (it as? kotlinx.serialization.json.JsonObject)?.s("date") }
        fun dmy(s: String?) = s?.let { runCatching { LocalDate.parse(it).format(DMY) }.getOrNull() } ?: "?"
        android.util.Log.i("Schichtklar", "Abgleich: ${list.size} Tage mit Schicht von ${days.size} Tagen (${dmy(first)}–${dmy(last)})")
        android.util.Log.i("Schichtklar", "Eigene Symbole: " + Settings.shiftSymbols.map { it.substringBefore('|') }.ifEmpty { listOf("keine") }.joinToString(", ") + " · Bilder lokal: ${ShiftArt.arts.value.count { it.file != null }}")
        list.forEach { e -> android.util.Log.i("Schichtklar", "${e.start.toLocalDate().format(DMY)} ${e.code ?: "-"} ${e.title} ${timeText(e)}" + (if (e.image != null) " mit Bild" else "")) }
        return list
    }

    /** The data link from what was pasted: the link itself, the Scriptable widget script (BASE and TOKEN) or the token alone. */
    fun schichtklarLink(input: String): String? {
        val s = input.trim()
        Regex("""https://[^\s"']+/api/widget/data\?token=[A-Za-z0-9._~%-]{20,}""").find(s)?.let { return it.value }
        val base = Regex("""BASE\s*=\s*"(https://[^"]+)"""").find(s)?.groupValues?.get(1)
        val token = Regex("""TOKEN\s*=\s*"([A-Za-z0-9._~-]{20,})"""").find(s)?.groupValues?.get(1)
        if (base != null && token != null) return base.trimEnd('/') + "/api/widget/data?token=" + token
        if (Regex("[A-Za-z0-9._~-]{20,}").matches(s)) return "https://schichten.rolfwalker.ch/api/widget/data?token=$s"
        return null
    }

    // --- cache ---

    private fun encodeCals(l: List<CalInfo>) = l.joinToString("\n") { "${it.href}\t${it.name.replace('\t', ' ').replace('\n', ' ')}\t${it.color ?: ""}" }
    private fun decodeCals(s: String) = s.lines().mapNotNull { l -> l.split('\t').takeIf { it.size >= 2 }?.let { CalInfo(it[0], it[1], it.getOrNull(2)?.toLongOrNull()) } }
    private fun encodeEvents(l: List<CalEvent>) = l.joinToString("\n") {
        listOf(it.cal, it.title, it.start.toString(), it.end.toString(), it.allDay.toString(), it.location ?: "", it.color?.toString() ?: "", it.image ?: "", it.code ?: "").joinToString("\t") { f -> f.replace('\t', ' ').replace('\n', ' ') }
    }
    private fun decodeEvents(s: String) = s.lines().mapNotNull { l ->
        runCatching { val f = l.split('\t'); CalEvent(f[0], f[1], LocalDateTime.parse(f[2]), LocalDateTime.parse(f[3]), f[4].toBoolean(), f[5].ifBlank { null }, f[6].toLongOrNull(), f.getOrNull(7)?.ifBlank { null }, f.getOrNull(8)?.ifBlank { null }) }.getOrNull()
    }

    private const val PROP_PRINCIPAL = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:current-user-principal/></d:prop></d:propfind>"""
    private const val PROP_HOME = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:prop><c:calendar-home-set/></d:prop></d:propfind>"""
    private const val PROP_CALS = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:a="http://apple.com/ns/ical/"><d:prop><d:resourcetype/><d:displayname/><a:calendar-color/><c:supported-calendar-component-set/></d:prop></d:propfind>"""
    private fun query(s: String, e: String) = """<?xml version="1.0" encoding="utf-8"?><c:calendar-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:prop><d:getetag/><c:calendar-data><c:expand start="$s" end="$e"/></c:calendar-data></d:prop><c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VEVENT"><c:time-range start="$s" end="$e"/></c:comp-filter></c:comp-filter></c:filter></c:calendar-query>"""
}
