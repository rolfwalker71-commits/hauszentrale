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
import androidx.core.content.res.ResourcesCompat
import ch.rolfwalker.hauszentrale.R
import ch.rolfwalker.hauszentrale.home.Alert
import ch.rolfwalker.hauszentrale.home.Source
import java.time.format.DateTimeFormatter

/**
 * Warning card at the bottom right over whatever runs on the TV. Plain views (no Compose in a service window),
 * not focusable, so the remote keeps controlling the film. Disappears by itself after 12 seconds.
 */
object WarningOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var current: View? = null

    fun show(ctx: Context, alerts: List<Alert>) = main.post {
        val wm = ctx.getSystemService(WindowManager::class.java)
        current?.let { runCatching { wm.removeView(it) } }
        val view = build(ctx, alerts)
        val lp = WindowManager.LayoutParams(
            dp(ctx, 330), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // no FLAG_NOT_TOUCHABLE: Android caps pass-through overlays at 80 % opacity, and a TV has no touches anyway
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = dp(ctx, 48); y = dp(ctx, 36)
        }
        runCatching { wm.addView(view, lp); current = view }
        main.postDelayed({ if (current === view) { runCatching { wm.removeView(view) }; current = null } }, 12_000)
    }

    private fun sourceName(a: Alert) = when (a.source) {
        Source.PROXMOX -> "PROXMOX"; Source.SYNOLOGY -> "SYNOLOGY"; Source.NETWORK -> "NETZWERK"; Source.ROBOT -> "WISCHROBOTER"
    }

    private fun build(ctx: Context, alerts: List<Alert>): View {
        val a = alerts.first()
        val grotesk = ResourcesCompat.getFont(ctx, R.font.space_grotesk) ?: Typeface.DEFAULT_BOLD
        val inter = ResourcesCompat.getFont(ctx, R.font.inter) ?: Typeface.DEFAULT
        val warn = Color.rgb(255, 138, 61); val warnText = Color.rgb(255, 190, 140)
        val text = Color.rgb(238, 241, 245); val muted = Color.rgb(169, 178, 190); val faint = Color.rgb(125, 135, 150)
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(30, 26, 24), Color.rgb(14, 18, 25))).apply {
                cornerRadius = dp(ctx, 14).toFloat(); setStroke(dp(ctx, 1), Color.argb(90, 255, 138, 61))
            }
            elevation = dp(ctx, 16).toFloat()
        }
        // header: dot + source, time on the right
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(warn) } }, LinearLayout.LayoutParams(dp(ctx, 7), dp(ctx, 7)).apply { marginEnd = dp(ctx, 8) })
        head.addView(TextView(ctx).apply {
            this.text = sourceName(a); setTextColor(warnText); typeface = inter; fontVariationSettings = "'wght' 650"; letterSpacing = 0.12f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(TextView(ctx).apply {
            this.text = a.since.format(DateTimeFormatter.ofPattern("HH:mm")); setTextColor(faint); typeface = inter; setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        })
        card.addView(head)
        card.addView(TextView(ctx).apply {
            this.text = a.title; setTextColor(text); typeface = grotesk; fontVariationSettings = "'wght' 700"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            maxLines = 2; setPadding(0, dp(ctx, 7), 0, dp(ctx, 2))
        })
        val more = if (alerts.size > 1) " · ${alerts.size - 1} weitere Warnung" + (if (alerts.size > 2) "en" else "") else ""
        card.addView(TextView(ctx).apply {
            this.text = a.detail + more; setTextColor(muted); typeface = inter; setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f); maxLines = 2
        })
        card.addView(TextView(ctx).apply {
            this.text = "Details: Home-Taste → Hauszentrale"; setTextColor(faint); typeface = inter; setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(0, dp(ctx, 10), 0, dp(ctx, 8))
        })
        val track = FrameLayout(ctx).apply { background = GradientDrawable().apply { cornerRadius = dp(ctx, 2).toFloat(); setColor(Color.argb(40, 255, 255, 255)) } }
        val bar = View(ctx).apply { background = GradientDrawable().apply { cornerRadius = dp(ctx, 2).toFloat(); setColor(warn) } }
        track.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(ctx, 3)))
        card.addView(track, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 3)))
        bar.pivotX = 0f
        ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 12_000; interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { bar.scaleX = it.animatedValue as Float }
            start()
        }
        // slide in from the right
        card.translationX = dp(ctx, 60).toFloat(); card.alpha = 0f
        card.animate().translationX(0f).alpha(1f).setDuration(380).setInterpolator(DecelerateInterpolator(1.6f)).start()
        return card
    }

    /** A sample warning to try the card over a film (from the settings, shown after a delay). */
    fun test(ctx: Context, delayMs: Long) = main.postDelayed({
        show(ctx, listOf(Alert("test", Source.ROBOT, "Test: So sieht eine Warnung aus", "Einblendung über laufenden Apps", java.time.LocalDateTime.now())))
    }, delayMs)

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
}
