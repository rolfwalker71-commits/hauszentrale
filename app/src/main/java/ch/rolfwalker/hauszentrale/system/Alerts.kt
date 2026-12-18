package ch.rolfwalker.hauszentrale.system

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import ch.rolfwalker.hauszentrale.MainActivity
import ch.rolfwalker.hauszentrale.R
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Alert

/** New warnings: card over the running app on the TV, notification on phones; sound and vibration by the global switches. */
object Alerts {
    const val CHANNEL_WARN = "warnings"
    const val CHANNEL_MONITOR = "monitor"

    /** Set by MainActivity: while the launcher is on screen it shows warnings itself. */
    @Volatile var launcherVisible = false
        set(v) { field = v; StatusOverlay.refresh() }
    @Volatile var screensaverVisible = false
        set(v) { field = v; StatusOverlay.refresh() }

    fun init(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        // silent channel: the app plays its own sound, so the switch in the app settings decides
        nm.createNotificationChannel(NotificationChannel(CHANNEL_WARN, "Warnungen", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false)
        })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_MONITOR, "Überwachung", NotificationManager.IMPORTANCE_MIN))
    }

    fun show(ctx: Context, alerts: List<Alert>) {
        if (alerts.isEmpty()) return
        val tv = Device.isTv(ctx)
        if (tv && Settings.overlay && !launcherVisible && Device.canDrawOverlays(ctx)) WarningOverlay.show(ctx, alerts)
        if (!tv && Settings.notifications) notify(ctx, alerts)
        if (!launcherVisible || !tv) feedback(ctx)
    }

    private fun notify(ctx: Context, alerts: List<Alert>) {
        if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).putExtra("screen", "alerts"), PendingIntent.FLAG_IMMUTABLE)
        alerts.forEach { a ->
            nm.notify(a.key.hashCode(), NotificationCompat.Builder(ctx, CHANNEL_WARN)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(a.title)
                .setContentText(a.detail)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build())
        }
    }

    fun feedback(ctx: Context) {
        if (Settings.sound) runCatching {
            RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.apply {
                audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build()
                play()
            }
        }
        if (Settings.vibration) runCatching {
            val vm = ctx.getSystemService(VibratorManager::class.java)
            vm?.defaultVibrator?.takeIf { it.hasVibrator() }?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 120, 80, 120), -1))
        }
    }
}
