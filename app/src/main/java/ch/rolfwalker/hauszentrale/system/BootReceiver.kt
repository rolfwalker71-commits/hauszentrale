package ch.rolfwalker.hauszentrale.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ch.rolfwalker.hauszentrale.data.Settings

/** App start after boot or update happens in App.onCreate; this receiver only makes sure the process starts. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Device.isTv(context) || Settings.monitorInBackground) MonitorService.start(context)
    }
}
