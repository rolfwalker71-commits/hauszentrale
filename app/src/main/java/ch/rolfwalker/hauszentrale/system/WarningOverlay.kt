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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = dp(ctx, 48); y = dp(ctx, 36)
            windowAnimations = android.R.style.Animation_Toast
        }
        runCatching { wm.addView(view, lp); current = view }
        main.postDelayed({ if (current === view) { runCatching { wm.removeView(view) }; current = null } }, 12_000)
    }

    private fun build(ctx: Context, alerts: List<Alert>): View {
        val a = alerts.first()
        val grotesk = ResourcesCompat.getFont(ctx, R.font.space_grotesk) ?: Typeface.DEFAULT_BOLD
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 16), dp(ctx, 15), dp(ctx, 16), dp(ctx, 13))
            background = GradientDrawable().apply { cornerRadius = dp(ctx, 12).toFloat(); setColor(Color.argb(242, 22, 27, 35)); setStroke(dp(ctx, 1), Color.argb(60, 255, 138, 61)) }
            elevation = dp(ctx, 12).toFloat()
        }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val badge = TextView(ctx).apply {
            text = "!"; gravity = Gravity.CENTER; setTextColor(Color.rgb(255, 179, 122)); typeface = grotesk
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(58, 35, 16)) }
        }
        row.addView(badge, LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)).apply { marginEnd = dp(ctx, 12) })
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(ctx).apply {
            text = a.title; setTextColor(Color.rgb(238, 241, 245)); typeface = Typeface.create(grotesk, Typeface.BOLD); setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        })
        val more = if (alerts.size > 1) " · +${alerts.size - 1} weitere" else ""
        texts.addView(TextView(ctx).apply {
            text = "${a.detail} · ${a.since.format(DateTimeFormatter.ofPattern("HH:mm"))}$more"; setTextColor(Color.rgb(154, 164, 178)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        })
        row.addView(texts)
        card.addView(row)
        card.addView(TextView(ctx).apply {
            text = "Details in der Hauszentrale (Home-Taste)"; setTextColor(Color.rgb(154, 164, 178)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(0, dp(ctx, 10), 0, dp(ctx, 8))
        })
        val track = FrameLayout(ctx).apply { background = GradientDrawable().apply { cornerRadius = dp(ctx, 2).toFloat(); setColor(Color.rgb(42, 50, 62)) } }
        val bar = View(ctx).apply { background = GradientDrawable().apply { cornerRadius = dp(ctx, 2).toFloat(); setColor(Color.rgb(255, 138, 61)) } }
        track.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(ctx, 3)))
        card.addView(track, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 3)))
        bar.pivotX = 0f
        ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 12_000; interpolator = DecelerateInterpolator(0.6f)
            addUpdateListener { bar.scaleX = it.animatedValue as Float }
            start()
        }
        return card
    }

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
}
