package ch.rolfwalker.hauszentrale.system

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.res.ResourcesCompat
import ch.rolfwalker.hauszentrale.R
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Hockey
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.home.KitchenTimer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.LocalTime

/**
 * A small bar that stays on screen over every app (TV only): clock, live hockey score, a red dot for homelab
 * warnings and the kitchen timer. Everything but the clock only appears when it matters. Only over other apps:
 * on the Hauszentrale itself and its screensaver it is hidden. It drifts a few pixels every
 * two minutes so nothing burns into the screen.
 */
object StatusOverlay {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var app: Context
    private var view: LinearLayout? = null
    private var corner = -1
    private var started = false
    private var lastSignature = ""

    /** True while the bar sits at the top right, so the cards move a little lower. */
    @Volatile var occupiesTopRight = false
    /** Height (dp) the bar takes at the top edge, so warning cards go below it. */
    @Volatile var topReserve = 0
    /** Room the bar takes at the bottom (dp), so cards at the bottom right sit above it. */
    @Volatile var bottomReserve = 0
    /** Chips in the band have no frame and no own background: they sit straight on the dark band. */
    private var inBand = false
        private set

    fun start(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        KitchenTimer.init(app)
        scope.launch { combine(HouseMonitor.state, Hockey.state, ch.rolfwalker.hauszentrale.home.Nhl.state, KitchenTimer.state, ch.rolfwalker.hauszentrale.home.Travel.state) { _, _, _, _, _ -> }.collect { refresh() } }
        tick()
    }

    /** Settings changed, own UI appeared or went away: draw again now. */
    fun refresh() { if (started) main.post { render() } }

    private val ticker = Runnable { tick() }
    private fun tick() {
        render()
        main.removeCallbacks(ticker)
        // every second while a timer runs, else on the next full minute (for the clock)
        val timer = KitchenTimer.state.value != null || System.currentTimeMillis() - KitchenTimer.endedAt < 60_000
        main.postDelayed(ticker, if (timer) 1000 else 60_000L - System.currentTimeMillis() % 60_000L + 50)
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, app.resources.displayMetrics).toInt()

    private fun render() {
        // an Alertswiss message for the canton stays on screen over every app, even with the bar switched off
        val civil = ch.rolfwalker.hauszentrale.home.Travel.state.value.civil.firstOrNull { !it.allClear }?.takeIf { Settings.civilChip }
        if (!Device.isTv(app) || !Device.canDrawOverlays(app) || (!Settings.statusBar && civil == null)) { remove(); return }
        // only over other apps (Zattoo, YouTube …): the start page and the screensaver show all of it themselves
        if (Alerts.launcherVisible || Alerts.screensaverVisible) { remove(); return }
        val own = !Settings.statusBar   // bar off: only the Alertswiss chip
        // 0–3 corners; 4 band along the top edge, 5 band along the bottom edge
        val band = Settings.statusCorner >= 4 && !own
        inBand = band
        var bandClock: View? = null
        var bandWeather: View? = null
        var bandMoon: View? = null
        val items = mutableListOf<View>()
        val sig = StringBuilder()

        // Alertswiss: red chip as long as the message is active
        if (civil != null) {
            val red = Color.rgb(255, 80, 80)
            items += pill(red) {
                background = GradientDrawable().apply { cornerRadius = dp(14f).toFloat(); setColor(Color.argb(245, 150, 28, 28)); setStroke(dp(1f), Color.rgb(255, 150, 140)) }
                if (inBand) setPadding(dp(10f), dp(2f), dp(10f), dp(2f))
                addView(text("⚠ ALERTSWISS  ", 12f, Color.rgb(255, 215, 210), bold = true))
                addView(text(civil.title.take(40), 14f, Color.WHITE, bold = true))
            }
            sig.append("a${civil.id}${civil.title}")
        }

        // warnings: a red dot with the number
        val alerts = HouseMonitor.shown(HouseMonitor.state.value.alerts).size
        if (!own && Settings.statusWarn && alerts > 0) {
            items += pill(Color.rgb(255, 90, 80)) {
                addView(View(app).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(255, 90, 80)) } }, LinearLayout.LayoutParams(dp(9f), dp(9f)))
                addView(text(" $alerts", 13f, Color.rgb(255, 190, 180), bold = true))
            }
            sig.append("w$alerts")
        }

        // live hockey: logos, score, period and clock
        val g = Hockey.state.value.game?.takeIf { it.live } ?: ch.rolfwalker.hauszentrale.home.Nhl.state.value.game
        if (!own && Settings.statusHockey && g != null && g.live) {
            items += pill(Color.rgb(242, 165, 65)) {
                logo(g.home.team.logo)?.let { addView(it) }
                addView(text(" ${g.home.team.abbr} ${g.score ?: "0:0"} ${g.away.team.abbr} ", 14f, Color.WHITE, bold = true))
                logo(g.away.team.logo)?.let { addView(it) }
                // period as a small green badge with black text (no game clock)
                val when_ = if (g.status == "intermission") "Pause" else (g.periodShort ?: g.period).orEmpty().let { p -> p.filter { it.isDigit() }.ifBlank { p.trim().trimEnd('.') } }
                if (when_.isNotBlank()) addView(text(when_, 12f, Color.BLACK, bold = true).apply {
                    setShadowLayer(0f, 0f, 0f, 0)
                    setPadding(dp(6f), dp(1f), dp(6f), dp(1f))
                    background = GradientDrawable().apply { cornerRadius = dp(6f).toFloat(); setColor(Color.rgb(74, 210, 140)) }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6f) })
            }
            sig.append("h${g.id}${g.score}${g.periodShort}${g.status}${ch.rolfwalker.hauszentrale.net.Logos.version.value}")
        }

        // kitchen timer
        val t = KitchenTimer.state.value.takeIf { !own }
        val justEnded = !own && t == null && System.currentTimeMillis() - KitchenTimer.endedAt < 60_000
        if (Settings.statusTimer && (t != null || justEnded)) {
            val left = t?.leftSec() ?: 0
            val c = if (t == null || left <= 10) Color.rgb(236, 110, 160) else Color.rgb(250, 185, 210)
            items += pill(c) {
                addView(text("⏱ ", 13f, Color.WHITE))
                addView(text(KitchenTimer.format(left), 15f, if (t == null && (System.currentTimeMillis() / 1000) % 2 == 0L) Color.TRANSPARENT else Color.WHITE, bold = true))
                (t?.label ?: "").takeIf { it.isNotBlank() }?.let { addView(text("  $it", 11f, Color.rgb(250, 205, 225))) }
            }
            sig.append("t$left")
        }

        // rain on the way within the hour
        val rain = if (!own && Settings.statusRain) HouseMonitor.state.value.weather?.rainSoon() else null
        if (rain != null) {
            items += pill(Color.rgb(110, 170, 255)) {
                addView(text((if (rain.second) "❄ Schnee" else "☂ Regen") + " in ${rain.first} Min", 13f, Color.WHITE, bold = true))
            }
            sig.append("r${rain.first}${rain.second}")
        }

        // föhn now or within 12 hours
        val foehn = if (!own && Settings.statusFoehn) HouseMonitor.state.value.weather?.foehn?.soon() else null
        if (foehn != null) {
            val (start, lvl, gust) = foehn
            items += pill(if (lvl >= 3) Color.rgb(255, 120, 90) else Color.rgb(242, 165, 65)) {
                val what = if (lvl >= 3) "Starker Föhn" else "Föhn"
                addView(text("≋ " + what + (start?.let { " ab " + (if (it.toLocalDate() != java.time.LocalDate.now()) "morgen " else "") + "%02d:%02d".format(it.hour, it.minute) } ?: ""), 13f, Color.WHITE, bold = true))
                gust?.takeIf { it >= 40 }?.let { addView(text("  Böen bis ${Math.round(it)} km/h", 12f, Color.rgb(255, 215, 170), bold = true)) }
            }
            sig.append("f${start}${lvl}${gust?.let { Math.round(it) }}")
        }

        // paired phones running low
        val low = if (!own) ch.rolfwalker.hauszentrale.sync.PhoneInfo.lowBatteries() else emptyList()
        low.take(2).forEach { b ->
            items += pill(Color.rgb(242, 165, 65)) {
                addView(text("▮ ${b.name.take(18)} ${b.pct} %", 13f, Color.WHITE, bold = true))
            }
            sig.append("b${b.name}${b.pct}")
        }

        // tomorrow's collection and the moon: only on the start page (chips), not over running apps

        // clock
        // clock: big time, weekday and date below, then the weather at home
        if (band && Settings.statusClock) {
            val now = java.time.LocalDateTime.now()
            bandClock = LinearLayout(app).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP
                addView(text("%02d:%02d".format(now.hour, now.minute), 28f, Color.WHITE, bold = true))
                addView(text("   " + DAYS[now.dayOfWeek.value - 1] + " %02d.%02d.%d".format(now.dayOfMonth, now.monthValue, now.year), 16f, Color.rgb(225, 229, 235), bold = true))
                baselineAlignedChildIndex = 0   // only once the child is there
            }
            sig.append("c${now.hour}${now.minute}${now.dayOfMonth}")
            HouseMonitor.state.value.weather?.let { w ->
                val night = w.sunrise != null && w.sunset != null && (now.isBefore(w.sunrise) || now.isAfter(w.sunset))
                bandWeather = LinearLayout(app).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP
                    addView(ImageView(app).apply { setImageBitmap(WeatherGlyph.draw(w.sky, night, dp(26f))) }, LinearLayout.LayoutParams(dp(26f), dp(26f)).apply { gravity = Gravity.CENTER_VERTICAL })
                    addView(text(" " + Math.round(w.temp) + "°", 26f, Color.WHITE, bold = true))
                    addView(text("  " + Settings.weatherName, 16f, Color.rgb(200, 206, 215), bold = true))
                    baselineAlignedChildIndex = 1
                }
                sig.append("w${w.sky}${Math.round(w.temp)}$night")
            }
        }
        if (!band && !own && Settings.statusClock) {
            val now = java.time.LocalDateTime.now()
            val w = HouseMonitor.state.value.weather
            items += pill(null, big = true) {
                addView(LinearLayout(app).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                    // own width (in a vertical layout the default would be the width of the shorter date line)
                    addView(text("%02d:%02d".format(now.hour, now.minute), 29f, Color.WHITE, bold = true, heavy = true),
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                    addView(text(DAYS[now.dayOfWeek.value - 1] + " %02d.%02d.".format(now.dayOfMonth, now.monthValue), 12f, Color.rgb(225, 229, 235), bold = true),
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2f) })
                })
                if (w != null) {
                    addView(View(app).apply { setBackgroundColor(Color.argb(60, 255, 255, 255)) },
                        LinearLayout.LayoutParams(dp(1f), dp(30f)).apply { marginStart = dp(10f); marginEnd = dp(9f) })
                    val night = w.sunrise != null && w.sunset != null && (now.isBefore(w.sunrise) || now.isAfter(w.sunset))
                    addView(LinearLayout(app).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                        addView(ImageView(app).apply { setImageBitmap(WeatherGlyph.draw(w.sky, night, dp(20f))) }, LinearLayout.LayoutParams(dp(20f), dp(20f)))
                        addView(text(Math.round(w.temp).toString() + "°", 16f, Color.WHITE, bold = true, heavy = true),
                            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(1f) })
                    })
                    sig.append("w${w.sky}${Math.round(w.temp)}$night")
                }
            }
            sig.append("c${now.hour}${now.minute}${now.dayOfMonth}")
        }

        if (items.isEmpty() && bandClock == null && bandWeather == null) { remove(); return }
        val drift = ((System.currentTimeMillis() / 120_000) % 5).toInt()
        val signature = sig.toString() + "|" + Settings.statusCorner + Settings.statusDim + drift
        if (signature == lastSignature && view != null) return
        lastSignature = signature

        val wm = app.getSystemService(WindowManager::class.java)
        val root = view ?: LinearLayout(app).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        root.removeAllViews()
        val cn = Settings.statusCorner
        val top = cn == 4
        if (band) {
            // dark, half transparent band over the whole width; the content sits inside the TV safe area (overscan)
            root.setBackgroundColor(Color.argb(150, 0, 0, 0))
            val shift = dp(listOf(0f, 4f, 8f, 4f, 0f)[drift])
            root.setPadding(dp(48f) + shift, dp(if (top) 5f else 1f), dp(48f) - shift, dp(if (top) 1f else 5f))
            // clock/date on the left and temperature/place on the right stand on the same baseline
            bandClock?.let { root.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.TOP }) }
            root.addView(LinearLayout(app).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                items.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (i > 0) marginStart = dp(8f) }) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12f); marginEnd = dp(12f) })
            bandMoon?.let { root.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(18f) }) }
            bandWeather?.let { root.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.TOP }) }
        } else {
            root.background = null; root.setPadding(0, 0, 0, 0)
            items.forEachIndexed { i, v -> root.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (i > 0) marginStart = dp(6f) }) }
        }
        // dimming softens only the content; the milky background stays, so nothing behind shines through
        val dim = when (Settings.statusDim) { 0 -> 1f; 2 -> 0.78f; else -> 0.9f }
        root.alpha = 1f
        (items.drop(if (civil != null) 1 else 0) + listOfNotNull(bandClock, bandMoon, bandWeather)).forEach { p -> (p as? android.view.ViewGroup)?.let { g -> for (i in 0 until g.childCount) g.getChildAt(i).alpha = dim } }
        val dx = dp(listOf(0f, 3f, 6f, 3f, 0f)[drift]); val dy = dp(listOf(0f, 2f, 4f, 6f, 2f)[drift])
        val lp = WindowManager.LayoutParams(
            if (band) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // no FLAG_NOT_TOUCHABLE: Android caps pass-through overlays at 80 % opacity (the clock looked see-through), and a TV has no touches
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            if (band) { gravity = (if (top) Gravity.TOP else Gravity.BOTTOM) or Gravity.START; x = 0; y = 0 }
            else {
                gravity = (if (cn >= 2) Gravity.BOTTOM else Gravity.TOP) or (if (cn % 2 == 0) Gravity.END else Gravity.START)
                x = dp(28f) + dx; y = dp(14f) + dy
            }
        }
        if (view == null || corner != cn) {
            view?.let { runCatching { wm.removeView(it) } }
            runCatching { wm.addView(root, lp); view = root }
            corner = cn
        } else runCatching { wm.updateViewLayout(root, lp) }
        occupiesTopRight = cn == 0
        topReserve = if (band && top) 44 else if (cn == 0) 62 else 0
        bottomReserve = if (band && !top) 44 else if (cn == 2) 62 else 0
    }

    private fun remove() {
        view?.let { v -> runCatching { app.getSystemService(WindowManager::class.java).removeView(v) } }
        view = null; lastSignature = ""; occupiesTopRight = false; topReserve = 0; bottomReserve = 0
    }

    private val DAYS = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")

    private var moonKey = ""
    private var moonCache: Pair<ch.rolfwalker.hauszentrale.home.Moon.Now, String>? = null

    /** Phase and percentage, then the next full/new moon within 3 days, else the moonrise of today (worked out on the box, every 10 minutes). */
    /** Moon now and a short line (phase, lit share, next full/new moon or moonrise), shared with the start page. */
    fun moonLine(): Pair<ch.rolfwalker.hauszentrale.home.Moon.Now, String>? = runCatching {
        val now = java.time.Instant.now()
        val key = (now.epochSecond / 600).toString()
        if (key == moonKey) return@runCatching moonCache
        val M = ch.rolfwalker.hauszentrale.home.Moon
        val lat = Settings.weatherLat; val lon = Settings.weatherLon
        val m = M.now(now, lat, lon)
        val zone = java.time.ZoneId.systemDefault()
        val today = java.time.LocalDate.now()
        val ev = listOf(M.next(now, true), M.next(now, false)).minByOrNull { it.at }!!
        val evDay = ev.at.atZone(zone).toLocalDate()
        val days = java.time.temporal.ChronoUnit.DAYS.between(today, evDay)
        val evName = if (ev.full) (if (ev.superMoon) "Supermond" else "Vollmond") else "Neumond"
        val extra = when {
            days == 0L -> "$evName heute " + ev.at.atZone(zone).toLocalTime().let { "%02d:%02d".format(it.hour, it.minute) }
            days in 1..3 -> "$evName " + (if (days == 1L) "morgen" else DAYS[evDay.dayOfWeek.value - 1])
            else -> M.riseSet(today, lat, lon).first?.takeIf { it.isAfter(now) && m.alt < 0 }?.atZone(zone)?.toLocalTime()?.let { "Aufgang %02d:%02d".format(it.hour, it.minute) }
        }
        val line = listOfNotNull(M.phaseName(m.illum, m.waxing) + " " + Math.round(m.illum * 100) + " %", extra).joinToString(" · ")
        (m to line).also { moonKey = key; moonCache = it }
    }.getOrNull()

    /** Small moon: dark disc, lit part with the terminator as a half ellipse (lit on the right while waxing). */
    private fun moonGlyph(illum: Double, waxing: Boolean, px: Int): android.graphics.Bitmap {
        val b = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        val r = px / 2f - 0.5f; val cx = px / 2f; val cy = px / 2f
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.color = Color.rgb(70, 76, 88); c.drawCircle(cx, cy, r, p)
        val disc = android.graphics.RectF(cx - r, cy - r, cx + r, cy + r)
        val half = android.graphics.Path().apply { addArc(disc, if (waxing) -90f else 90f, 180f); close() }
        val w = (r * kotlin.math.abs(1 - 2 * illum)).toFloat()
        val ell = android.graphics.Path().apply { addOval(android.graphics.RectF(cx - w, cy - r, cx + w, cy + r), android.graphics.Path.Direction.CW) }
        val lit = android.graphics.Path(half).apply { op(ell, if (illum < 0.5) android.graphics.Path.Op.DIFFERENCE else android.graphics.Path.Op.UNION) }
        val clip = android.graphics.Path().apply { addCircle(cx, cy, r, android.graphics.Path.Direction.CW) }
        lit.op(clip, android.graphics.Path.Op.INTERSECT)
        p.color = Color.rgb(236, 230, 210); c.drawPath(lit, p)
        return b
    }

    private fun pill(accent: Int?, big: Boolean = false, content: LinearLayout.() -> Unit) = LinearLayout(app).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        if (inBand) { setPadding(dp(4f), 0, dp(4f), 0); content(); return@apply }
        if (big) setPadding(dp(12f), dp(6f), dp(12f), dp(6f)) else setPadding(dp(10f), dp(4f), dp(11f), dp(4f))
        background = GradientDrawable().apply {
            cornerRadius = dp(if (big) 16f else 14f).toFloat(); setColor(Color.argb(250, 44, 50, 60))
            setStroke(dp(1f), if (accent != null) Color.argb(170, Color.red(accent), Color.green(accent), Color.blue(accent)) else Color.argb(90, 255, 255, 255))
        }
        content()
    }

    /** In the band everything is set in Teko: tall and narrow, so it needs a larger size for the same presence. */
    private const val TEKO_SCALE = 1.45f

    /** Teko brings a lot of empty room below the letters: line only as high as the digits plus [room] (share of the size) above and below. */
    private class TightLine(private val paint: android.graphics.Paint, private val room: Float) : android.text.style.LineHeightSpan {
        override fun chooseHeight(t: CharSequence?, start: Int, end: Int, spanstartv: Int, lineHeight: Int, fm: android.graphics.Paint.FontMetricsInt) {
            val r = android.graphics.Rect(); paint.getTextBounds("0", 0, 1, r)
            val d = (paint.textSize * room).toInt()
            fm.ascent = r.top - d; fm.top = fm.ascent; fm.descent = d; fm.bottom = d
        }
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false, heavy: Boolean = false) = TextView(app).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, if (inBand) size * TEKO_SCALE else size); setTextColor(color); includeFontPadding = false
        // one line, never broken at the colon of the time
        isSingleLine = true; maxLines = 1
        typeface = ResourcesCompat.getFont(app, if (inBand) R.font.teko_medium else if (bold) R.font.barlow_bold else R.font.barlow_medium)
        if (inBand) {
            // clock and temperature have only digits; other texts need room for g, p and y
            isFallbackLineSpacing = false
            text = android.text.SpannableString(s).apply { setSpan(TightLine(paint, if (size > 20f) 0.05f else 0.2f), 0, length, 0) }
        }
        // heavier than the bold font: for the clock and temperature over bright films
        if (heavy) paint.isFakeBoldText = true
        setShadowLayer(4f, 0f, 1f, Color.argb(160, 0, 0, 0))
    }

    private fun logo(url: String?): ImageView? {
        val bmp = ch.rolfwalker.hauszentrale.net.Logos.sharp(url, dp(22f)) ?: return null
        return ImageView(app).apply { setImageBitmap(bmp); layoutParams = LinearLayout.LayoutParams(dp(22f), dp(22f)) }
    }
}
