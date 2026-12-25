package ch.rolfwalker.hauszentrale.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import androidx.core.content.res.ResourcesCompat
import ch.rolfwalker.hauszentrale.R
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Logos
import ch.rolfwalker.hauszentrale.sync.Transfer
import ch.rolfwalker.hauszentrale.system.WeatherGlyph
import ch.rolfwalker.hauszentrale.ui.Fmt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * A page for a Google Hub: weather, appointments, shifts and collections, drawn here as a picture. The Hub fetches it
 * from this device in the home network under a random address that is valid only while it is shown.
 * Either for five minutes ([show]) or for good ([Settings.hubPinned], TV only): then the page is renewed regularly,
 * gives way to music and announcements, and comes back once the Hub is free again.
 * Switched off on purpose (at the Hub, by voice, in Google Home) it stays away until it is switched on again ([dismissed]).
 * It is sent as a silent video ([StillVideo]): over a mere picture the Hub would soon put its own clock.
 */
object HubScreen {
    private const val TAG = "HzHub"
    private const val MINUTES = 5
    private const val RENEW = 10 * 60_000L
    /** Longer than [RENEW], so that the next video arrives before this one ends. */
    private const val VIDEO_S = 15 * 60
    private const val TICK = 20_000L
    private const val W = 1280
    private const val H = 750
    private const val LOGO = 210
    private const val SMALL = 40
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: ServerSocket? = null
    /** Path to picture; only what is shown right now can be fetched. */
    private val pages = ConcurrentHashMap<String, ByteArray>()
    private val hubs = ConcurrentHashMap<String, Hub>()
    private val timed = ConcurrentHashMap<String, Job>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var loop: Job? = null

    /** What this device put on a Hub, and how the permanent page is doing there. */
    private class Hub {
        var url: String? = null; var at = 0L; var sig = ""
        var drops = 0; var notBefore = 0L; var last = ""
        /** Since when nothing is on the Hub, and since when our video is paused; 0 = not so. */
        var freeSince = 0L; var pausedSince = 0L
        /** The running page was seen on the Hub, so it did arrive. */
        var kept = false
        /** The page of another box: its address, since when that address, since when any, last seen. */
        var other: String? = null; var otherAt = 0L; var otherSince = 0L; var otherLast = 0L
        fun noOther() { other = null; otherAt = 0; otherSince = 0; otherLast = 0 }
        fun drop() { url?.let { pages.remove(path(it)) }; url = null }
    }

    /** Shows the page on [id] for five minutes (on a Hub with the permanent page: right away); an error text or null. */
    suspend fun show(ctx: Context, id: String): String? {
        timed.remove(id)?.cancel()
        push(ctx, id)?.let { return it }
        val url = hubs[id]?.url
        timed[id] = scope.launch {
            delay(MINUTES * 60_000L)
            timed.remove(id)
            if (id in Settings.hubPinned && !night()) return@launch
            // back to the photo frame, but only if the page is still what the Hub shows
            if (Speakers.now(id)?.content == url) Speakers.stop(id)
            forget(id)
        }
        return null
    }

    /** Switches the permanent page of a Hub on or off. */
    suspend fun pin(ctx: Context, id: String, on: Boolean): String? {
        timed.remove(id)?.cancel()
        if (on) {
            Settings.hubPinned = (Settings.hubPinned - id) + id
            hubs.remove(id)?.drop()
            wake.trySend(Unit)
            val s = Speakers.now(id)
            return if (night() || s == null || !s.available || s.active) null else push(ctx, id)
        }
        Settings.hubPinned = Settings.hubPinned - id
        val err = if (Speakers.now(id)?.page == true) Speakers.stop(id) else null
        forget(id)
        return err
    }

    /** No permanent page in the quiet hours, if so chosen: the Hub shows its clock or photos. */
    fun night() = quiet() && match() == null
    private fun quiet() = Settings.hubNightOff && Speakers.quiet()

    /** A team whose running game fills the page: the Swiss one first, then Nashville. */
    private class Team(val state: () -> Hockey.State, val events: () -> Pair<String, List<HDEvent>>?, val atNight: () -> Boolean) { var liveId: String? = null; var endedAt = 0L }
    private val teams = listOf(
        Team({ Hockey.state.value }, { HockeyDetail.running }, { Settings.hubHockeyNight }),
        Team({ Nhl.state.value }, { Nhl.running }, { Settings.hubNhlNight }),
    )

    /** The game that fills the page: while it runs, and its result for a quarter of an hour. In the quiet hours only if allowed. */
    @Synchronized private fun match(): HGame? {
        val all = teams.filter { !quiet() || it.atNight() }.mapNotNull { it.match() }
        return all.firstOrNull { it.live } ?: all.firstOrNull()
    }

    private fun Team.match(): HGame? {
        val st = state(); val g = st.game ?: return null
        val now = System.currentTimeMillis()
        if (!Settings.hubHockey || now - st.updatedAt > 10 * 60_000) return null
        if (g.live) { liveId = g.id; endedAt = 0L; return g }
        if (!g.finished || g.id != liveId) return null
        if (endedAt == 0L) endedAt = now
        return g.takeIf { now - endedAt < 15 * 60_000 }
    }

    /** Changes as soon as there is something new to show: other page, score, period, event. */
    private fun signature(): String {
        val m = match()
        return teams.mapNotNull { it.state().game }.joinToString("/") { g ->
            val full = m?.id == g.id
            // behind a game on the whole page the other one does not matter
            if (m != null && !full) "" else listOf(full, g.id, g.status, g.score, g.periodShort, if (full) g.powerplay else null, if (full) goals(g).size else 0).joinToString("|")
        }
    }

    private fun goals(g: HGame) = teams.firstNotNullOfOrNull { t -> t.events()?.takeIf { it.first == g.id } }?.second.orEmpty()
        .filter { it.type == "goal" && it.home != null && it.away != null }.sortedByDescending { it.home!! + it.away!! }

    /** After an announcement: the Hub was taken over on purpose, so the page may return without a waiting time. */
    fun nudge() { hubs.values.forEach { it.drops = 0; it.notBefore = 0 }; wake.trySend(Unit) }

    @Synchronized fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (loop?.isActive == true) return
        scope.launch { Hockey.state.collect { if (it.hot || teams[0].liveId != null) wake.trySend(Unit) } }
        scope.launch { Nhl.state.collect { if (it.hot || teams[1].liveId != null) wake.trySend(Unit) } }
        loop = scope.launch {
            while (isActive) {
                withTimeoutOrNull(TICK) { wake.receive() }
                val ids = Settings.hubPinned
                if (ids.isEmpty() || Speakers.busy || !HomeAssistant.configured()) continue
                Speakers.refresh()
                val st = Speakers.state.value
                if (st.error == null) ids.forEach { id ->
                    if (!timed.containsKey(id)) st.speakers.firstOrNull { it.id == id }?.let { s -> runCatching { tick(app, s) }.onFailure { Log.w(TAG, "${s.id}: ${it.message}") } }
                }
            }
        }
    }

    enum class Step { KEEP, RENEW, WAIT, LEAVE, HIDE }

    /** What to do with a Hub that should show the page: [url] is ours, [due] when it needs a new picture, [host] is this device. */
    internal fun step(s: Speakers.Speaker, url: String?, due: Boolean, night: Boolean, host: String): Step {
        // a page of this device from before a restart counts as ours too, but cannot be fetched any more
        val stale = s.page && s.content != url && s.content!!.startsWith("http://$host:")
        val ours = s.content != null && s.content == url
        val video = ours && url!!.endsWith(".mp4")
        return when {
            !s.available -> Step.LEAVE
            night -> if (ours || stale) Step.HIDE else Step.LEAVE
            // a video that is over, or that was closed on the Hub, is no longer to be seen; for a paused one see [tick]
            video && s.state in setOf("off", "idle", "standby") -> Step.WAIT
            video && s.state == "paused" -> Step.RENEW
            ours -> if (due) Step.RENEW else Step.KEEP
            stale -> Step.RENEW
            s.page || s.active || s.state !in setOf("off", "idle", "standby") -> Step.LEAVE
            else -> Step.WAIT
        }
    }

    /**
     * Whether somebody switched the page off, as opposed to an interruption: it was there ([kept] or in the history), did
     * not simply run out ([age] in ms), and nothing else came in between (music, announcement, restart of the Hub).
     * [seen] are state and content since the page was sent; null if Home Assistant has no history.
     */
    internal fun dismissed(kept: Boolean, url: String, age: Long, seen: List<Pair<String, String?>>?): Boolean = when {
        age >= (VIDEO_S - 60) * 1000L -> false
        seen.orEmpty().any { (st, c) -> st == "unavailable" || st == "unknown" || st !in setOf("off", "idle", "standby") && c != null && !Speakers.isPage(c) } -> false
        else -> kept || seen.orEmpty().any { (st, c) -> st == "playing" && c == url }
    }

    /** The user does not want the page here any more: the switch goes off, the Hub keeps its clock. */
    private suspend fun giveUp(id: String, stop: Boolean) {
        Log.i(TAG, "$id: am Hub ausgeschaltet, bleibt aus")
        Settings.hubPinned = Settings.hubPinned - id
        if (stop) Speakers.stop(id)
        forget(id)
    }

    private suspend fun tick(ctx: Context, s: Speakers.Speaker) {
        val h = hubs.getOrPut(s.id) { Hub() }
        val now = System.currentTimeMillis()
        // Home Assistant needs a moment until it reports what was just sent
        if (now - h.at < 15_000) return
        val step = step(s, h.url, now - h.at >= RENEW || signature() != h.sig, night(), Transfer.localAddress())
        if (step != Step.WAIT && step.name != h.last) Log.i(TAG, "${s.id}: $step (${s.state})")
        h.last = step.name
        if (step != Step.WAIT) h.freeSince = 0
        // another box shows the page here: if it is switched off there, this one must not bring it back
        if (step == Step.LEAVE && s.available && s.page && !night()) {
            // closed there the Hub may still name the page for a while, but is idle
            if (s.state !in setOf("off", "idle", "standby")) {
                if (h.other != s.content) { h.other = s.content; h.otherAt = now }
                if (h.otherSince == 0L) h.otherSince = now
                h.otherLast = now
            }
        } else if (step != Step.WAIT) h.noOther()
        if (step == Step.RENEW && s.state == "paused" && s.content == h.url) {
            // a question to the Hub may pause it for a moment; paused for longer means stopped
            if (h.pausedSince == 0L) h.pausedSince = now
            if (now - h.pausedSince >= 45_000) giveUp(s.id, true)
            return
        }
        h.pausedSince = 0
        when (step) {
            Step.KEEP -> { h.kept = true; if (now - h.at > RENEW / 2) h.drops = 0 }
            Step.RENEW -> renew(ctx, s.id, h)
            Step.LEAVE -> { h.drops = 0; h.notBefore = 0; if (s.available) h.drop() }
            Step.HIDE -> { Speakers.stop(s.id); forget(s.id) }
            Step.WAIT -> {
                // between two songs, before an announcement or while a page is renewed the Hub is idle for a moment
                if (h.freeSince == 0L) h.freeSince = now
                if (now - h.freeSince < 15_000) return
                val own = h.url; val other = h.other
                if (own != null && dismissed(h.kept, own, h.freeSince - h.at, Speakers.seen(s.id, h.at + 5_000))) return giveUp(s.id, false)
                // a page of five minutes ends by itself
                if (own == null && other != null && h.otherLast - h.otherSince > (MINUTES + 1) * 60_000L &&
                    dismissed(true, other, h.otherLast - h.otherAt, Speakers.seen(s.id, h.otherAt))) return giveUp(s.id, false)
                h.noOther()
                // interrupted or never arrived: try again, but ever more rarely
                if (own != null) {
                    h.drop(); h.drops++
                    if (h.drops > 1) h.notBefore = now + minOf(h.drops * 5, 30) * 60_000L
                    Log.i(TAG, "${s.id}: Seite nach ${(now - h.at) / 1000} s nicht mehr da")
                }
                if (now >= h.notBefore) renew(ctx, s.id, h)
            }
        }
    }

    private suspend fun renew(ctx: Context, id: String, h: Hub) {
        h.freeSince = 0
        push(ctx, id)?.let { h.notBefore = System.currentTimeMillis() + 120_000; h.at = System.currentTimeMillis(); Log.w(TAG, "$id: $it") }
    }

    /** Draws the page and sends it to the Hub. */
    private suspend fun push(ctx: Context, id: String): String? {
        val host = Transfer.localAddress()
        if (host == "?") return "Kein Heimnetz"
        val sig = signature(); val match = match()
        // logos load in the background; give them a moment
        val logos = (if (match != null) listOf(match) else teams.mapNotNull { it.state().game }).flatMap { listOfNotNull(it.home.team.logo, it.away.team.logo) }
        val size = if (match != null) LOGO else SMALL
        withTimeoutOrNull(5_000) { while (logos.any { Logos.sharp(it, size) == null }) delay(250) }
        val bmp = runCatching { if (match != null) renderMatch(ctx, match) else render(ctx) }.getOrElse { Log.w(TAG, "Bild: ${it.message}"); return "Bild konnte nicht erstellt werden" }
        val video = runCatching { video(ctx, bmp, sig) }.getOrElse { Log.w(TAG, "Video: ${it.message}"); null }
        val data = video ?: ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val port = runCatching { port() }.getOrElse { return "Anzeige nicht möglich: ${it.message}" }
        val path = "/" + ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) } + if (video != null) ".mp4" else ".png"
        val url = "http://$host:$port$path"
        pages[path] = data
        val h = hubs.getOrPut(id) { Hub() }
        Speakers.show(id, url)?.let { pages.remove(path); return it }
        h.drop()
        h.url = url; h.at = System.currentTimeMillis(); h.sig = sig; h.kept = false; h.freeSince = 0; h.pausedSince = 0; h.noOther()
        return null
    }

    private class Made(val sig: String, val at: Long, val data: ByteArray)
    @Volatile private var made: Made? = null

    /** The picture as a video; two Hubs renewed one after the other share it. */
    @Synchronized private fun video(ctx: Context, bmp: Bitmap, sig: String): ByteArray {
        val t = System.currentTimeMillis()
        made?.takeIf { it.sig == sig && t - it.at < 60_000 }?.let { return it.data }
        val d = StillVideo.mp4(bmp, W, H / 16 * 16 + 16, VIDEO_S, java.io.File(ctx.cacheDir, "hub.mp4"))
        Log.i(TAG, "Video: ${d.size / 1024} KB in ${System.currentTimeMillis() - t} ms")
        made = Made(sig, System.currentTimeMillis(), d)
        return d
    }

    /** First and last byte asked for by a Range header; null without a usable one. */
    internal fun range(header: String?, size: Int): IntRange? {
        val (a, b) = Regex("bytes=(\\d*)-(\\d*)").matchEntire(header?.trim() ?: return null)?.destructured ?: return null
        val from = if (a.isEmpty()) size - (b.toIntOrNull() ?: return null) else a.toIntOrNull() ?: return null
        val to = if (a.isEmpty() || b.isEmpty()) size - 1 else minOf(b.toIntOrNull() ?: (size - 1), size - 1)
        return if (from in 0..to) from..to else null
    }

    private fun path(url: String) = "/" + url.substringAfterLast('/')

    @Synchronized private fun forget(id: String) {
        hubs.remove(id)?.drop()
        if (hubs.isEmpty() && Settings.hubPinned.isEmpty()) { runCatching { server?.close() }; server = null; pages.clear(); made = null }
    }

    @Synchronized private fun port(): Int {
        server?.takeIf { !it.isClosed }?.let { return it.localPort }
        val srv = ServerSocket(0); server = srv
        scope.launch { while (!srv.isClosed) { val s = runCatching { srv.accept() }.getOrNull() ?: break; launch { runCatching { serve(s) } } } }
        return srv.localPort
    }

    private fun serve(s: Socket) = s.use {
        s.soTimeout = 5_000
        val r = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val req = r.readLine()?.split(' ') ?: return@use
        var range: String? = null
        while (true) { val l = r.readLine(); if (l.isNullOrEmpty()) break; if (l.startsWith("range:", true)) range = l.substring(6) }
        val data = if (req.size >= 2 && (req[0] == "GET" || req[0] == "HEAD")) pages[req[1]] else null
        val out = s.getOutputStream()
        if (data == null) out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        else {
            val part = range(range, data.size); val send = part ?: data.indices
            val type = if (req[1].endsWith(".mp4")) "video/mp4" else "image/png"
            out.write(((if (part != null) "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes ${part.first}-${part.last}/${data.size}\r\n" else "HTTP/1.1 200 OK\r\n") +
                "Content-Type: $type\r\nContent-Length: ${send.count()}\r\nAccept-Ranges: bytes\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
            if (req[0] == "GET") { if (send.first == 0) Log.i(TAG, "Seite abgeholt"); out.write(data, send.first, send.last - send.first + 1) }
        }
        out.flush()
    }

    /** Debug builds only: writes what a Hub would show now to the app folder. */
    internal suspend fun debug(ctx: Context) {
        val m = match() ?: teams.mapNotNull { it.state().game }.firstOrNull { it.live }; val size = if (m != null) LOGO else SMALL
        teams.mapNotNull { it.state().game }.forEach { g -> listOf(g.home, g.away).forEach { Logos.sharp(it.team.logo, SMALL); Logos.sharp(it.team.logo, size) } }
        delay(2_000)
        fun save(n: String, b: Bitmap) = java.io.File(ctx.getExternalFilesDir(null), n).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        save("hub.png", render(ctx)); if (m != null) save("hubmatch.png", renderMatch(ctx, m))
        java.io.File(ctx.getExternalFilesDir(null), "hub.mp4").writeBytes(video(ctx, if (m != null) renderMatch(ctx, m) else render(ctx), "debug"))
        Log.i(TAG, "debug match=${m?.id} quiet=${quiet()} night=${night()}")
    }

    internal fun render(ctx: Context): Bitmap {
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        val bold = ResourcesCompat.getFont(ctx, R.font.barlow_bold) ?: Typeface.DEFAULT_BOLD
        val med = ResourcesCompat.getFont(ctx, R.font.barlow_medium) ?: Typeface.DEFAULT
        val white = 0xFFEEF1F5.toInt(); val muted = 0xFFA9B2BE.toInt(); val accent = 0xFFF2A541.toInt()
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, W.toFloat(), H.toFloat(), 0xFF14233A.toInt(), 0xFF07090D.toInt(), Shader.TileMode.CLAMP) })
        fun text(s: String, x: Float, y: Float, size: Float, color: Int = white, f: Typeface = med, width: Float = 2000f) {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = f }
            c.drawText(TextUtils.ellipsize(s, p, width, TextUtils.TruncateAt.END).toString(), x, y, p)
        }
        val today = LocalDate.now()
        fun day(d: LocalDate) = when (d) { today -> "Heute"; today.plusDays(1) -> "Morgen"; else -> Fmt.date(d).take(2) + " %02d.%02d.".format(d.dayOfMonth, d.monthValue) }
        // left: date and weather
        text(Fmt.date(today), 50f, 80f, 38f, white, bold, 560f)
        val w = HouseMonitor.state.value.weather
        if (w == null) text("Wetter noch nicht geladen", 50f, 180f, 30f, muted)
        else {
            val now = LocalDateTime.now()
            val night = w.sunrise != null && w.sunset != null && (now.isBefore(w.sunrise) || now.isAfter(w.sunset))
            c.drawBitmap(WeatherGlyph.draw(w.sky, night, 170), 45f, 125f, null)
            text(Fmt.deg(w.temp), 245f, 240f, 120f, white, bold)
            text(w.text, 245f, 292f, 32f, muted, med, 340f)
            w.days.take(4).forEachIndexed { i, d ->
                val y = 405f + i * 82f
                text(day(d.date), 50f, y, 30f, white, med, 170f)
                c.drawBitmap(WeatherGlyph.draw(d.sky, false, 58), 225f, y - 42f, null)
                text("${Fmt.deg(d.max)} / ${Fmt.deg(d.min)}", 310f, y, 30f, white, bold)
                d.rainChance?.let { text("$it %", 490f, y, 28f, 0xFF9CC7FF.toInt()) }
            }
        }
        // right: appointments, shifts, collection
        val x = 660f; val right = W - x - 50f; var y = 80f
        fun head(s: String) { text(s, x, y, 30f, accent, bold, right); y += 46f }
        fun row(a: String, t: String) { text(a, x, y, 27f, muted, med, 185f); text(t, x + 200f, y, 29f, white, med, right - 200f); y += 43f }
        val ag = Agenda.state.value
        if (ag.configured) {
            head("Termine")
            val ev = Agenda.upcoming(7, ag).take(if (teams.any { it.state().game != null }) 3 else 4)
            if (ev.isEmpty()) row("7 Tage", "keine Termine")
            ev.forEach { e -> val d = maxOf(e.start.toLocalDate(), today); row(day(d) + if (e.allDay) "" else " " + Fmt.time(e.start), e.title) }
            y += 24f
            if (Agenda.hasShifts()) {
                head(Agenda.shiftName().substringBefore(" [").trim())
                (0L..3L).map { today.plusDays(it) }.forEach { d ->
                    val e = Agenda.shiftsOn(d, ag).firstOrNull()
                    row(day(d), if (e == null) "frei" else e.title + if (e.allDay) "" else "  " + Agenda.timeText(e))
                }
                y += 24f
            }
        }
        val games = teams.map { it.state() }.filter { it.game != null }
        games.forEachIndexed { i, st -> st.game?.let { g ->
            if (i == 0) head(if (games.size > 1) "Hockey" else listOfNotNull(st.team?.name ?: "Hockey", st.rank?.let { "$it. Rang" }).joinToString(" · "))
            val d = runCatching { LocalDate.parse(g.date) }.getOrNull()
            text(if (g.live) "läuft" else listOfNotNull(d?.let { day(it) }, g.time?.takeIf { !g.finished }).joinToString(" "), x, y, 27f, muted, med, 185f)
            var lx = x + 200f
            fun logo(t: HTeam) { Logos.sharp(t.logo, SMALL)?.let { c.drawBitmap(it, lx, y - 30f, null); lx += SMALL + 12f } }
            val p = TextPaint().apply { textSize = 29f; typeface = med }
            fun word(s: String) { text(s, lx, y, 29f); lx += p.measureText(s) + 12f }
            logo(g.home.team); word(g.home.team.abbr); word(g.score?.takeIf { g.live || g.finished } ?: "–"); word(g.away.team.abbr); logo(g.away.team)
            if (g.live) text(if (g.status == "intermission") "Pause" else g.period.orEmpty(), lx + 6f, y, 25f, accent)
            y += if (i < games.size - 1) 46f else 64f
        } }
        Waste.upcoming(1).firstOrNull()?.takeIf { y < H - 75f }?.let { p -> head("Abfuhr"); row(day(p.date), p.kinds.joinToString(", ") { it.name }) }
        text("Hauszentrale · Stand " + Fmt.dateTime(LocalDateTime.now()), 50f, H - 22f, 20f, 0xFF7D8796.toInt())
        return b
    }

    /** A running game on the whole screen: logos, score, period, shots and the goals (newest first). */
    internal fun renderMatch(ctx: Context, g: HGame): Bitmap {
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        val bold = ResourcesCompat.getFont(ctx, R.font.barlow_bold) ?: Typeface.DEFAULT_BOLD
        val med = ResourcesCompat.getFont(ctx, R.font.barlow_medium) ?: Typeface.DEFAULT
        val white = 0xFFEEF1F5.toInt(); val muted = 0xFFA9B2BE.toInt(); val accent = 0xFFF2A541.toInt(); val red = 0xFFE5484D.toInt()
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, H.toFloat(), 0xFF17304F.toInt(), 0xFF07090D.toInt(), Shader.TileMode.CLAMP) })
        fun text(s: String, x: Float, y: Float, size: Float, color: Int = white, f: Typeface = med, width: Float = 1200f, align: Paint.Align = Paint.Align.CENTER) {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = f; textAlign = align }
            c.drawText(TextUtils.ellipsize(s, p, width, TextUtils.TruncateAt.END).toString(), x, y, p)
        }
        val mid = W / 2f
        val end = when (g.decision) { "overtime" -> " nach Verlängerung"; "shootout" -> " nach Penaltyschiessen"; else -> "" }
        val label = when { g.finished -> "Schlussresultat$end"; g.status == "intermission" -> "Pause"; else -> g.period ?: "Läuft" }
        text(label, mid, 78f, 44f, if (g.finished) white else accent, bold)
        if (g.live) {
            val w = TextPaint().apply { textSize = 44f; typeface = bold }.measureText(label)
            c.drawCircle(mid - w / 2 - 32f, 63f, 11f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = red })
        }
        fun side(s: HSide, x: Float) {
            val l = Logos.sharp(s.team.logo, LOGO)
            if (l != null) c.drawBitmap(l, x - LOGO / 2f, 115f, null)
            else {
                c.drawCircle(x, 115f + LOGO / 2f, LOGO / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.team.color?.toInt() ?: 0x22FFFFFF })
                text(s.team.abbr, x, 115f + LOGO / 2f + 20f, 56f, white, bold)
            }
            val w = TextPaint().apply { textSize = 34f; typeface = bold }.measureText(s.team.name)
            text(s.team.name, x, 375f, if (w > 370f) maxOf(24f, 34f * 370f / w) else 34f, white, bold, 375f)
        }
        side(g.home, 215f); side(g.away, W - 215f)
        text(g.score ?: "0:0", mid, 285f, 190f, white, bold, 460f)
        if (g.periods.isNotEmpty()) text(g.periods.joinToString("   ") { "${it.first}:${it.second}" }, mid, 345f, 36f, muted)
        val shots = if (g.home.shots != null && g.away.shots != null) "Schüsse ${g.home.shots}:${g.away.shots}" else null
        text(g.powerplay ?: shots.orEmpty(), mid, 398f, 30f, if (g.powerplay != null) accent else muted, med, 440f)
        c.drawRect(50f, 425f, W - 50f, 427f, Paint().apply { color = 0x22FFFFFF })
        val goals = goals(g)
        if (goals.isEmpty()) text(if (g.score == "0:0" || g.score == null) "Noch keine Tore" else g.lastEvent?.player?.let { "Letztes Tor: $it" }.orEmpty(), mid, 540f, 32f, muted)
        goals.take(5).forEachIndexed { i, e ->
            val y = 477f + i * 47f
            val ours = e.teamId == (if (g.isHome) g.home.team.id else g.away.team.id)
            text("${e.home}:${e.away}", 60f, y, 34f, if (ours) accent else white, bold, 100f, Paint.Align.LEFT)
            val t = if (e.teamId == g.home.team.id) g.home.team.abbr else if (e.teamId == g.away.team.id) g.away.team.abbr else ""
            text(t, 160f, y, 30f, muted, bold, 110f, Paint.Align.LEFT)
            text(e.player.orEmpty() + if (e.assists.isEmpty()) "" else e.assists.joinToString(", ", " (", ")"), 280f, y, 32f, white, med, 640f, Paint.Align.LEFT)
            text(listOfNotNull(HockeyDetail.periodName(e.period), e.time).joinToString(" · "), W - 50f, y, 28f, muted, med, 290f, Paint.Align.RIGHT)
        }
        text("Stand " + Fmt.dateTime(LocalDateTime.now()), 50f, H - 18f, 20f, 0xFF7D8796.toInt(), med, 500f, Paint.Align.LEFT)
        return b
    }
}
