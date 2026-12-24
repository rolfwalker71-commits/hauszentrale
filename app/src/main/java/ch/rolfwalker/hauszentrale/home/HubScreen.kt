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
import ch.rolfwalker.hauszentrale.sync.Transfer
import ch.rolfwalker.hauszentrale.system.WeatherGlyph
import ch.rolfwalker.hauszentrale.ui.Fmt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * A page for a Google Hub: weather, appointments, shifts and collections, drawn here as a picture. The Hub fetches it
 * once from this device in the home network under a random address that is valid only while it is shown.
 */
object HubScreen {
    private const val TAG = "HzHub"
    private const val MINUTES = 5
    private const val W = 1280
    private const val H = 750
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: ServerSocket? = null
    private var job: Job? = null

    /** Shows the page on [id] for five minutes; returns an error text or null. */
    suspend fun show(ctx: Context, id: String): String? {
        val host = Transfer.localAddress()
        if (host == "?") return "Kein Heimnetz"
        val png = runCatching { ByteArrayOutputStream().also { render(ctx).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() }
            .getOrElse { Log.w(TAG, "Bild: ${it.message}"); return "Bild konnte nicht erstellt werden" }
        val path = "/" + ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) } + ".png"
        close()
        val srv = runCatching { ServerSocket(0) }.getOrElse { return "Anzeige nicht möglich: ${it.message}" }
        server = srv
        scope.launch { while (!srv.isClosed) { val s = runCatching { srv.accept() }.getOrNull() ?: break; launch { runCatching { serve(s, path, png) } } } }
        val url = "http://$host:${srv.localPort}$path"
        val err = Speakers.image(id, url)
        if (err != null) { close(); return err }
        job = scope.launch {
            delay(MINUTES * 60_000L)
            // back to the photo frame, but only if the page is still what the Hub shows
            if (Speakers.now(id)?.content == url) Speakers.stop(id)
            runCatching { srv.close() }
        }
        return null
    }

    private fun close() { job?.cancel(); job = null; runCatching { server?.close() }; server = null }

    private fun serve(s: Socket, path: String, png: ByteArray) = s.use {
        s.soTimeout = 5_000
        val r = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val req = r.readLine()?.split(' ') ?: return@use
        while (!r.readLine().isNullOrEmpty()) Unit
        val ok = req.size >= 2 && req[1] == path && (req[0] == "GET" || req[0] == "HEAD")
        val out = s.getOutputStream()
        if (!ok) out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        else {
            out.write("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${png.size}\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
            if (req[0] == "GET") { out.write(png); Log.i(TAG, "Seite abgeholt") }
        }
        out.flush()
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
            val ev = Agenda.upcoming(7, ag).take(4)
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
        Waste.upcoming(1).firstOrNull()?.takeIf { y < H - 90f }?.let { p -> head("Abfuhr"); row(day(p.date), p.kinds.joinToString(", ") { it.name }) }
        text("Hauszentrale · Stand " + Fmt.dateTime(LocalDateTime.now()), 50f, H - 22f, 20f, 0xFF7D8796.toInt())
        return b
    }
}
