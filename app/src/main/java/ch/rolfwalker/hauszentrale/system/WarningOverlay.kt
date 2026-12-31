package ch.rolfwalker.hauszentrale.system

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.res.ResourcesCompat
import ch.rolfwalker.hauszentrale.R
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Alert
import ch.rolfwalker.hauszentrale.home.Source
import java.time.format.DateTimeFormatter

/**
 * Warning card at the top right over whatever runs on the TV. Plain views (no Compose in a service window),
 * not focusable, so the remote keeps controlling the film. Disappears by itself after 12 seconds.
 */
object WarningOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var current: View? = null

    fun show(ctx: Context, alerts: List<Alert>) {
        val a = alerts.first()
        val more = if (alerts.size > 1) " · ${alerts.size - 1} weitere Warnung" + (if (alerts.size > 2) "en" else "") else ""
        place(ctx, 12_000) { build(ctx, sourceName(a), a.since.format(DateTimeFormatter.ofPattern("HH:mm")), a.title, a.detail + more, "Details: Home-Taste → Hauszentrale", Color.rgb(255, 138, 61), Color.rgb(255, 190, 140), 12_000) }
    }

    /** A notification from a paired phone: blue card, 9 seconds. */
    fun message(ctx: Context, app: String, title: String, text: String, from: String) {
        if (!Settings.overlay) return
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        place(ctx, 9_000) { build(ctx, app.uppercase(), now, title.ifBlank { app }, text, "vom $from", Color.rgb(90, 160, 255), Color.rgb(160, 200, 255), 9_000) }
    }

    /** A paired phone rings: green card with the caller, 20 seconds. */
    fun call(ctx: Context, caller: String, app: String, from: String) {
        if (!Settings.overlay) return
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        val via = app.takeIf { it.isNotBlank() && !it.contains("Telefon", true) && !it.contains("Phone", true) }?.let { " über $it" }.orEmpty()
        place(ctx, 20_000, top = true) { build(ctx, "ANRUF", now, caller.ifBlank { "Unbekannt" }, "", "auf $from$via", Color.rgb(74, 210, 140), Color.rgb(160, 235, 195), 20_000) }
    }

    /** A paired phone runs low: one card, then the chip in the status bar. */
    fun battery(ctx: Context, from: String, pct: Int) {
        if (!Settings.overlay) return
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        place(ctx, 9_000) { build(ctx, "AKKU", now, "$from: noch $pct %", "Ans Ladegerät", "", Color.rgb(242, 165, 65), Color.rgb(255, 205, 140), 9_000) }
    }

    /** A MeteoSwiss warning: colour by level (yellow 2, orange 3, red 4–5), 15 seconds. */
    fun weather(ctx: Context, w: ch.rolfwalker.hauszentrale.home.WeatherWarning, plz: String) {
        if (!Settings.overlay) return
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        val f = DateTimeFormatter.ofPattern("dd.MM. HH:mm")
        fun t(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).format(f)
        val span = "Gültig " + t(w.from) + (w.to?.let { " bis " + t(it) } ?: "")
        val detail = listOf(span, w.text.lineSequence().map { it.trim().removePrefix("- ") }.filter { it.isNotBlank() }.take(2).joinToString("\n")).filter { it.isNotBlank() }.joinToString("\n")
        val (c, ct) = when {
            w.level >= 4 -> Color.rgb(255, 80, 80) to Color.rgb(255, 170, 160)
            w.level == 3 -> Color.rgb(255, 138, 61) to Color.rgb(255, 190, 140)
            else -> Color.rgb(240, 200, 60) to Color.rgb(250, 225, 140)
        }
        place(ctx, 15_000) { build(ctx, "METEOSCHWEIZ · STUFE ${w.level}", now, "${w.name}-Warnung für $plz", detail, "Details: Home-Taste → Wetter", c, ct, 15_000) }
    }

    /** An Alertswiss message for the canton: red card, 20 seconds. */
    fun civil(ctx: Context, a: ch.rolfwalker.hauszentrale.home.CivilAlert) {
        if (!Settings.overlay) return
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        val detail = listOfNotNull(a.area, a.text.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.firstOrNull()?.take(200)).joinToString("\n")
        place(ctx, 20_000) { build(ctx, "ALERTSWISS" + (a.publisher?.let { " · " + it.uppercase() } ?: ""), now, a.title, detail, "Details: Home-Taste → Unterwegs", Color.rgb(255, 80, 80), Color.rgb(255, 170, 160), 20_000) }
    }

    /** A long queue at the Gotthard: orange card, 12 seconds. */
    fun traffic(ctx: Context, m: ch.rolfwalker.hauszentrale.home.TrafficMsg) {
        if (!Settings.overlay) return
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        val title = listOfNotNull("Gotthard", m.jamKm?.let { ch.rolfwalker.hauszentrale.ui.Fmt.km(it).substringBefore(" (") + " Stau" }, m.delayMin?.let { ch.rolfwalker.hauszentrale.ui.Fmt.minutes(it) }).joinToString(" · ")
        place(ctx, 12_000) { build(ctx, "VERKEHR", now, title, m.text.take(220), "Details: Home-Taste → Unterwegs", Color.rgb(255, 138, 61), Color.rgb(255, 190, 140), 12_000) }
    }

    /** The robot does something new: blue card (red for a fault), 8 seconds. */
    fun robot(ctx: Context, name: String, state: String, detail: String, fault: Boolean) {
        if (!Settings.overlay) return
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        val c = if (fault) Color.rgb(255, 90, 80) else Color.rgb(96, 165, 250)
        val ct = if (fault) Color.rgb(255, 170, 160) else Color.rgb(170, 205, 255)
        place(ctx, 8_000) { build(ctx, "WISCHROBOTER", now, "$name: $state", detail, "Details: Home-Taste → Wischroboter", c, ct, 8_000) }
    }

    /** Someone came home (their phone is back in the WLAN): green card, 8 seconds. */
    fun presence(ctx: Context, name: String) {
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        place(ctx, 8_000) { build(ctx, "ZUHAUSE", now, "$name ist heimgekommen", "", "Wer daheim ist: Home-Taste → Netzwerk", Color.rgb(74, 210, 140), Color.rgb(160, 235, 195), 8_000) }
    }

    /** The evening before a collection: green card, 15 seconds. */
    fun waste(ctx: Context, kinds: String, area: String) {
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        place(ctx, 15_000) { build(ctx, "ABFUHR MORGEN", now, kinds, "Sammelkalender ZAKU · $area", "Alle Termine: Home-Taste → Abfuhr oben", Color.rgb(120, 200, 110), Color.rgb(185, 230, 175), 15_000) }
    }

    /** Homelab week report (Sunday evening): teal card, or orange when something needs a look, 25 seconds. */
    fun weekReport(ctx: Context, title: String, lines: List<String>, issues: Boolean) {
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        val (c, t) = if (issues) Color.rgb(255, 138, 61) to Color.rgb(255, 190, 140) else Color.rgb(90, 200, 200) to Color.rgb(170, 230, 230)
        place(ctx, 25_000, width = 420) { build(ctx, "WOCHENBERICHT HOMELAB", now, title, lines.take(9).joinToString("\n"), "Verlauf: Home-Taste → Synology / Proxmox", c, t, 25_000) }
    }

    /** Birthday today (or tomorrow): pink card, 15 seconds. */
    fun birthday(ctx: Context, label: String, names: List<String>) {
        if (!Settings.overlay) return
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        val title = "🎂 " + names.first()
        val detail = names.drop(1).joinToString("\n").ifBlank { "Aus deinem Adressbuch" }
        place(ctx, 15_000) { build(ctx, label, now, title, detail, "Alle Geburtstage: Einstellungen → Geburtstage", Color.rgb(236, 110, 160), Color.rgb(250, 185, 210), 15_000) }
    }

    /** Kitchen timer ran out: pink card, 30 seconds. */
    fun timer(ctx: Context, label: String, totalSec: Int) {
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        val title = "⏱ " + label.ifBlank { "Küchentimer" }
        place(ctx, 30_000) { build(ctx, "TIMER ABGELAUFEN", now, title, "nach " + ch.rolfwalker.hauszentrale.home.KitchenTimer.format(totalSec), "Zurück schliesst die Karte", Color.rgb(236, 110, 160), Color.rgb(250, 185, 210), 30_000) }
    }

    /** An aircraft worth a look: teal card, 10 seconds. */
    fun flight(ctx: Context, p: ch.rolfwalker.hauszentrale.home.Plane, favorite: Boolean = false, photo: ch.rolfwalker.hauszentrale.net.PlanePhotos.Photo? = null, labelText: String? = null, times: String? = null) {
        if (!Settings.overlay) return
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        val label = labelText ?: if (favorite) "FAVORIT UNTERWEGS" else p.special?.uppercase() ?: "ÜBER DEM HAUS"
        val title = listOfNotNull(p.label, p.airline?.takeIf { it != p.label }).joinToString(" · ")
        val detail = listOfNotNull(
            p.route?.let { r -> listOfNotNull(p.fromName, p.toName).takeIf { it.size == 2 }?.joinToString(" → ") ?: r },
            p.typeName ?: p.type,
            times,
            listOfNotNull(p.altM?.takeIf { !p.onGround }?.let { ch.rolfwalker.hauszentrale.ui.Fmt.altitude(it) }, ch.rolfwalker.hauszentrale.ui.Fmt.km(p.distKm) + " " + ch.rolfwalker.hauszentrale.ui.compassName(p.bearing) + " von zu Hause").joinToString(" · "),
        ).joinToString("\n")
        val ms = if (photo != null) 15_000L else if (favorite) 15_000L else 10_000L
        place(ctx, ms) { build(ctx, label, now, title, detail, listOfNotNull(photo?.credit, "Live: Home-Taste → Flüge").joinToString("\n"), if (favorite) Color.rgb(242, 165, 65) else if (p.alarm) Color.rgb(255, 90, 80) else Color.rgb(79, 209, 197), if (favorite) Color.rgb(255, 205, 140) else if (p.alarm) Color.rgb(255, 170, 160) else Color.rgb(150, 235, 225), ms, photo = photo?.bitmap) }
    }

    /**
     * The favourite hockey team: goal, penalty, face-off, intermission, final score. Team logos on the left,
     * orange for good news (our goal, a win), grey-blue otherwise.
     */
    fun hockey(ctx: Context, label: String, title: String, detail: String, good: Boolean, teams: List<ch.rolfwalker.hauszentrale.home.HTeam>, ms: Long, where: String = "Hockey") {
        if (!Settings.overlay) return
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        val logos = teams.mapNotNull { t -> ch.rolfwalker.hauszentrale.net.Logos.sharp(t.logo, dp(ctx, 40)) }
        val warn = if (good) Color.rgb(242, 165, 65) else Color.rgb(120, 140, 170)
        val text = if (good) Color.rgb(255, 205, 140) else Color.rgb(190, 205, 225)
        place(ctx, ms) { build(ctx, label, now, title, detail, "Details: Home-Taste → $where", warn, text, ms, logos = logos) }
    }

    /**
     * An announcement from a phone («Essen ist fertig»): large card at the top centre, 20 seconds. Shown even when
     * warnings over films are switched off, since someone sent it on purpose.
     */
    fun announce(ctx: Context, text: String, from: String) {
        if (!android.provider.Settings.canDrawOverlays(ctx)) return
        val now = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        place(ctx, 20_000, width = 560, top = true) { build(ctx, "DURCHSAGE", now, text, "", "vom $from", Color.rgb(242, 165, 65), Color.rgb(255, 205, 140), 20_000, big = true) }
    }

    /** A card is on screen right now (main thread). */
    val showing get() = current != null

    /** Takes the card away before its time, from the Back key (see [HomeButtonService]). */
    fun dismiss(ctx: Context) {
        val v = current ?: return
        current = null
        runCatching { ctx.getSystemService(WindowManager::class.java).removeView(v) }
        next()
    }

    private val queue = ArrayDeque<Pair<Long, () -> Unit>>()

    /** Cards come one after the other: a new one waits (up to three) while another is on screen. */
    private fun place(ctx: Context, ms: Long, width: Int = 330, top: Boolean = false, make: () -> View): Boolean = main.post {
        if (current != null && !top) {
            if (queue.size < 3) queue.addLast(ms to { place(ctx, ms, width, false, make) })
            return@post
        }
        val wm = ctx.getSystemService(WindowManager::class.java)
        current?.let { runCatching { wm.removeView(it) } }
        val view = make()
        val lp = WindowManager.LayoutParams(
            dp(ctx, width), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // no FLAG_NOT_TOUCHABLE: Android caps pass-through overlays at 80 % opacity, and a TV has no touches anyway
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // announcements at the top centre, everything else at the top right
            if (top) { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(ctx, 40) }
            else if (Settings.cardBottom) { gravity = Gravity.BOTTOM or Gravity.END; x = dp(ctx, 22); y = dp(ctx, if (StatusOverlay.bottomReserve > 0) StatusOverlay.bottomReserve + 6 else 16) }
            else { gravity = Gravity.TOP or Gravity.END; x = dp(ctx, 48); y = dp(ctx, maxOf(36, StatusOverlay.topReserve)) }
        }
        runCatching { wm.addView(view, lp); current = view }
        main.postDelayed({ if (current === view) { runCatching { wm.removeView(view) }; current = null; next() } }, ms)
    }

    private fun next() { queue.removeFirstOrNull()?.second?.let { main.postDelayed(it, 400) } }

    private fun sourceName(a: Alert) = when (a.source) {
        Source.PROXMOX -> "PROXMOX"; Source.SYNOLOGY -> "SYNOLOGY"; Source.NETWORK -> "NETZWERK"; Source.ROBOT -> "WISCHROBOTER"
    }

    private fun build(ctx: Context, label: String, time: String, title: String, detail: String, footer: String, warn: Int, warnText: Int, ms: Long, big: Boolean = false, logos: List<android.graphics.Bitmap> = emptyList(), photo: android.graphics.Bitmap? = null): View {
        val grotesk = ResourcesCompat.getFont(ctx, R.font.barlow_bold) ?: Typeface.DEFAULT_BOLD
        val inter = ResourcesCompat.getFont(ctx, R.font.barlow_medium) ?: Typeface.DEFAULT
        val text = Color.rgb(238, 241, 245); val muted = Color.rgb(169, 178, 190); val faint = Color.rgb(125, 135, 150)
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(30, 26, 24), Color.rgb(14, 18, 25))).apply {
                cornerRadius = dp(ctx, 14).toFloat(); setStroke(dp(ctx, 1), Color.argb(90, Color.red(warn), Color.green(warn), Color.blue(warn)))
            }
            elevation = dp(ctx, 16).toFloat()
        }
        // header: dot + source, time on the right
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(warn) } }, LinearLayout.LayoutParams(dp(ctx, 7), dp(ctx, 7)).apply { marginEnd = dp(ctx, 8) })
        head.addView(TextView(ctx).apply {
            this.text = label; setTextColor(warnText); typeface = ResourcesCompat.getFont(ctx, R.font.barlow_bold) ?: inter; letterSpacing = 0.12f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(TextView(ctx).apply {
            this.text = time; setTextColor(faint); typeface = inter; setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        })
        card.addView(head)
        photo?.let { b ->
            card.addView(android.widget.ImageView(ctx).apply {
                setImageBitmap(b); scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(ctx, 8).toFloat()) }
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 150)).apply { topMargin = dp(ctx, 8) })
        }
        val titleView = TextView(ctx).apply {
            this.text = title; setTextColor(text); typeface = grotesk; setTextSize(TypedValue.COMPLEX_UNIT_SP, if (big) 30f else 19f)
            maxLines = if (big) 4 else 2; setPadding(0, dp(ctx, 7), 0, dp(ctx, 2))
        }
        if (logos.isEmpty()) card.addView(titleView)
        else card.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(ctx, 6), 0, 0)
            logos.forEach { b ->
                addView(android.widget.ImageView(ctx).apply { setImageBitmap(b); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER },
                    LinearLayout.LayoutParams(dp(ctx, 40), dp(ctx, 40)).apply { marginEnd = dp(ctx, 8) })
            }
            addView(titleView.apply { setPadding(dp(ctx, 2), 0, 0, 0) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        })
        if (detail.isNotBlank()) card.addView(TextView(ctx).apply {
            this.text = detail; setTextColor(muted); typeface = inter; setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); maxLines = 3
        })
        card.addView(TextView(ctx).apply {
            this.text = footer; setTextColor(faint); typeface = inter; setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dp(ctx, 10), 0, dp(ctx, 8))
        })
        val track = FrameLayout(ctx).apply { background = GradientDrawable().apply { cornerRadius = dp(ctx, 2).toFloat(); setColor(Color.argb(40, 255, 255, 255)) } }
        val bar = View(ctx).apply { background = GradientDrawable().apply { cornerRadius = dp(ctx, 2).toFloat(); setColor(warn) } }
        track.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(ctx, 3)))
        card.addView(track, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 3)))
        bar.pivotX = 0f
        ValueAnimator.ofFloat(1f, 0f).apply {
            duration = ms; interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { bar.scaleX = it.animatedValue as Float }
            start()
        }
        // slide in from the right (an announcement drops in from the top)
        if (big) card.translationY = -dp(ctx, 40).toFloat() else card.translationX = dp(ctx, 60).toFloat()
        card.alpha = 0f
        card.animate().translationX(0f).translationY(0f).alpha(1f).setDuration(380).setInterpolator(DecelerateInterpolator(1.6f)).start()
        return card
    }

    /** A sample warning to try the card over a film (from the settings, shown after a delay). */
    fun test(ctx: Context, delayMs: Long) = main.postDelayed({
        show(ctx, listOf(Alert("test", Source.ROBOT, "Test: So sieht eine Warnung aus", "Einblendung über laufenden Apps", java.time.LocalDateTime.now())))
    }, delayMs)

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
}
