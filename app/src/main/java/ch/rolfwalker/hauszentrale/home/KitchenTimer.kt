package ch.rolfwalker.hauszentrale.home

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import ch.rolfwalker.hauszentrale.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Kitchen timer. Started on the phone, it runs on every paired TV (the phone sends the duration, not a clock time,
 * so clocks that differ a little do not matter). The TV shows it in the status bar and, at the end, a card and
 * three beeps (if sounds are on). The phone keeps its own copy to show the countdown.
 */
object KitchenTimer {
    data class Timer(val endAt: Long, val label: String, val totalSec: Int) {
        fun leftSec(now: Long = System.currentTimeMillis()) = ((endAt - now + 999) / 1000).toInt()
    }

    private val _state = MutableStateFlow<Timer?>(null)
    val state: StateFlow<Timer?> = _state
    private val main = Handler(Looper.getMainLooper())
    private var endTask: Runnable? = null
    private var loaded = false
    private var lock: android.os.PowerManager.WakeLock? = null
    private fun releaseLock() { lock?.let { if (it.isHeld) it.release() }; lock = null }

    /** Restores a running timer after a restart of the app. */
    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = ctx.getSharedPreferences("timer", Context.MODE_PRIVATE)
        val end = p.getLong("end", 0)
        if (end > System.currentTimeMillis()) set(ctx, Timer(end, p.getString("label", "")!!, p.getInt("total", 0)))
        else p.edit().clear().apply()
    }

    fun start(ctx: Context, seconds: Int, label: String) {
        if (seconds <= 0) return
        set(ctx, Timer(System.currentTimeMillis() + seconds * 1000L, label.trim().take(30), seconds))
    }

    fun stop(ctx: Context) {
        endTask?.let { main.removeCallbacks(it) }; endTask = null
        _state.value = null
        releaseLock()
        ctx.getSharedPreferences("timer", Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun set(ctx: Context, t: Timer) {
        endTask?.let { main.removeCallbacks(it) }
        _state.value = t
        ctx.getSharedPreferences("timer", Context.MODE_PRIVATE).edit().putLong("end", t.endAt).putString("label", t.label).putInt("total", t.totalSec).apply()
        val app = ctx.applicationContext
        // a sleeping box would miss the end: stay awake for a timer that is to be spoken
        releaseLock()
        if (ch.rolfwalker.hauszentrale.system.Device.isTv(app) && Speakers.blocked(Speakers.Kind.TIMER) == null) lock =
            app.getSystemService(android.os.PowerManager::class.java).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "hauszentrale:timer")
                .apply { setReferenceCounted(false); acquire((t.endAt - System.currentTimeMillis()).coerceAtLeast(0) + 10_000) }
        endTask = Runnable { finished(app, t) }.also { main.postDelayed(it, (t.endAt - System.currentTimeMillis()).coerceAtLeast(0)) }
    }

    /** Just ended (for a minute the status bar keeps showing 0:00). */
    var endedAt = 0L
        private set

    private fun finished(ctx: Context, t: Timer) {
        if (_state.value != t) return
        endedAt = System.currentTimeMillis()
        _state.value = null
        ctx.getSharedPreferences("timer", Context.MODE_PRIVATE).edit().clear().apply()
        if (!ch.rolfwalker.hauszentrale.system.Device.isTv(ctx)) return
        ch.rolfwalker.hauszentrale.system.WarningOverlay.timer(ctx, t.label, t.totalSec)
        Speakers.say(ctx, Speakers.Kind.TIMER, t.label.ifBlank { "Essen" } + " ist fertig")
        if (Settings.sound) runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 90)
            var n = 0
            val beep = object : Runnable { override fun run() { tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 400); if (++n < 3) main.postDelayed(this, 900) else main.postDelayed({ tg.release() }, 800) } }
            main.post(beep)
        }
    }

    /** "4:05", "1:02:00". */
    fun format(sec: Int): String {
        val s = sec.coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
