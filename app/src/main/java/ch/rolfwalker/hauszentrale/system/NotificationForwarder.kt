package ch.rolfwalker.hauszentrale.system

import android.app.AlarmManager
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.sync.Notify

/**
 * Phone: passes notifications of the chosen apps to the paired TVs. Needs the user's "notification access".
 * Also, each with its own switch: incoming calls (from the call notification, so no phone permission is needed),
 * low battery and the next alarm. The service lives as long as the access is granted, so it carries those too.
 */
class NotificationForwarder : NotificationListenerService() {
    private val recent = LinkedHashMap<String, Long>()
    private var receiver: BroadcastReceiver? = null
    private var lowSent = -1          // last percentage reported as low, -1: not low
    private var lastAlarm = -1L; private var alarmSentAt = 0L

    override fun onListenerConnected() {
        if (receiver != null) return
        receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == Intent.ACTION_BATTERY_CHANGED) battery(i)
                alarm(i.action == AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
            }
        }
        val f = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply { addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED) }
        ContextCompat.registerReceiver(this, receiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        alarm(true)
    }

    override fun onListenerDisconnected() {
        receiver?.let { runCatching { unregisterReceiver(it) } }; receiver = null
    }

    /** Low: once when it falls below the threshold, again every 5 %; "ok" as soon as it charges. */
    private fun battery(i: Intent) {
        if (!Settings.forwardBattery || Notify.tvs().isEmpty()) return
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return
        val pct = level * 100 / scale
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val low = !plugged && pct <= Settings.forwardBatteryAt
        if (low && (lowSent < 0 || pct <= lowSent - 5)) { lowSent = pct; Notify.send(this, "Akku", "low", pct.toString(), kind = "battery") }
        else if (!low && lowSent >= 0) { lowSent = -1; Notify.send(this, "Akku", "ok", pct.toString(), kind = "battery") }
    }

    /** The next alarm: on every change, otherwise at most every 30 minutes (the TV may have missed it). */
    private fun alarm(changed: Boolean) {
        if (!Settings.forwardAlarm || Notify.tvs().isEmpty()) return
        val ms = getSystemService(AlarmManager::class.java)?.nextAlarmClock
            ?.takeIf { ch.rolfwalker.hauszentrale.home.HomeAssistant.isClockApp(it.showIntent?.creatorPackage) }?.triggerTime ?: 0L
        val now = System.currentTimeMillis()
        if (!changed && ms == lastAlarm && now - alarmSentAt < 30 * 60_000L) return
        lastAlarm = ms; alarmSentAt = now
        Notify.send(this, "Wecker", "", ms.toString(), kind = "alarm")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || Notify.tvs().isEmpty()) return
        val n = sbn.notification
        val e = n.extras
        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        if (n.category == Notification.CATEGORY_CALL) {
            // incoming: CallStyle says so (type 1); older dialers only have the full-screen ringing screen
            val type = e.getInt("android.callType", 0)
            val incoming = type == 1 || (type == 0 && n.fullScreenIntent != null)
            if (incoming && Settings.forwardCalls && seenRecently("call|${sbn.key}", 60_000)) return
            if (incoming && Settings.forwardCalls) Notify.send(this, label(sbn.packageName), title.ifBlank { "Unbekannt" }, "", kind = "call")
            return
        }
        if (!Settings.forwardEnabled || sbn.packageName !in Settings.forwardApps) return
        if (sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val text = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        // the same message often comes several times (updates, wearables): pass it on once per 30 seconds
        if (seenRecently("${sbn.packageName}|$title|$text", 30_000)) return
        val app = label(sbn.packageName)
        if (Settings.forwardPrivate) Notify.send(this, app, title.ifBlank { "Neue Mitteilung" }, "")
        else Notify.send(this, app, title, text)
    }

    /** True if [sig] was passed on within [ms]; otherwise remembers it now. */
    private fun seenRecently(sig: String, ms: Long): Boolean {
        val now = System.currentTimeMillis()
        if ((recent[sig] ?: 0) > now - ms) return true
        recent[sig] = now; if (recent.size > 50) recent.remove(recent.keys.first())
        return false
    }

    private fun label(pkg: String) = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    companion object {
        fun granted(ctx: Context) = ctx.packageName in NotificationManagerCompat.getEnabledListenerPackages(ctx)
        fun component(ctx: Context) = ComponentName(ctx, NotificationForwarder::class.java)
    }
}
