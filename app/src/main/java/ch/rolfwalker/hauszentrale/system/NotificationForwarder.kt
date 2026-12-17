package ch.rolfwalker.hauszentrale.system

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.sync.Notify

/** Phone: passes notifications of the chosen apps to the paired TV. Needs the user's "notification access". */
class NotificationForwarder : NotificationListenerService() {
    private val recent = LinkedHashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!Settings.forwardEnabled || Settings.notifyHost.isBlank() && Settings.notifyDeviceId.isBlank()) return
        if (sbn.packageName == packageName || sbn.packageName !in Settings.forwardApps) return
        val n = sbn.notification
        if (sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val e = n.extras
        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        // the same message often comes several times (updates, wearables): pass it on once per 30 seconds
        val sig = "${sbn.packageName}|$title|$text"; val now = System.currentTimeMillis()
        if ((recent[sig] ?: 0) > now - 30_000) return
        recent[sig] = now; if (recent.size > 50) recent.remove(recent.keys.first())
        val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
        if (Settings.forwardPrivate) Notify.send(this, app, title.ifBlank { "Neue Mitteilung" }, "")
        else Notify.send(this, app, title, text)
    }

    companion object {
        fun granted(ctx: Context) = ctx.packageName in NotificationManagerCompat.getEnabledListenerPackages(ctx)
        fun component(ctx: Context) = ComponentName(ctx, NotificationForwarder::class.java)
    }
}
