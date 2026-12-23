package ch.rolfwalker.hauszentrale.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Astro
import ch.rolfwalker.hauszentrale.home.Lamps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * TV box only: switches the chosen lamp on once per "TV session" when it is dark.
 * The box wakes with the TV (HDMI-CEC) and sleeps with it, so "screen on" = "TV runs".
 * Once switched on (or tried 5 times), nothing more happens until the TV is off again:
 * a lamp turned off by hand stays off.
 */
object LampAuto {
    private const val TAG = "HzLampAuto"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var done = false
    @Volatile private var tries = 0
    private var started = false

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) }
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == Intent.ACTION_SCREEN_ON) session("Fernseher ein") else stop()
            }
        }, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        if ((app.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) session("Start")
    }

    private fun stop() { job?.cancel(); job = null; done = false; tries = 0 }

    private fun session(why: String) {
        stop()
        job = scope.launch {
            delay(5_000)
            while (!done) {
                check(why)
                delay(60_000)
            }
        }
    }

    /** Sun below the horizon (standard sunset: −0,833°). */
    fun dark(t: Instant = Instant.now()) = Astro.sun(t, Settings.weatherLat, Settings.weatherLon).second < -0.833

    private suspend fun check(why: String) {
        val did = Settings.lampAutoDid
        if (did.isBlank() || Lamps.load().none { it.did == did }) return
        if (!dark()) return
        val name = Lamps.load().first { it.did == did }.name
        val err = Lamps.power(did, true)
        tries++
        if (err == null) { done = true; Log.i(TAG, "$why: «$name» nach Sonnenuntergang eingeschaltet") }
        else { Log.w(TAG, "$why: «$name» nicht erreichbar ($err), Versuch $tries"); if (tries >= 5) done = true }
    }
}
