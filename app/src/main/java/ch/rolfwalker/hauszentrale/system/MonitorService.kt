package ch.rolfwalker.hauszentrale.system

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import ch.rolfwalker.hauszentrale.MainActivity
import ch.rolfwalker.hauszentrale.R
import ch.rolfwalker.hauszentrale.home.HouseMonitor

/** Keeps the monitor running while other apps are in front (TV: always; phone: if switched on). */
class MonitorService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, Alerts.CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Hauszentrale überwacht dein Homelab")
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        HouseMonitor.acquire()
        ch.rolfwalker.hauszentrale.home.Flights.acquire()
        ch.rolfwalker.hauszentrale.home.Travel.acquire()
        if (Device.isTv(this)) { ch.rolfwalker.hauszentrale.home.Hockey.acquire(); ch.rolfwalker.hauszentrale.home.Nhl.acquire(); ch.rolfwalker.hauszentrale.home.Poschte.acquire(); ch.rolfwalker.hauszentrale.home.HomeAssistant.acquire(); ch.rolfwalker.hauszentrale.home.Paperless.acquire() }
        if (Device.isTv(this)) ch.rolfwalker.hauszentrale.sync.Notify.listen(this)
        if (Device.isTv(this)) StatusOverlay.start(this)
        if (Device.isTv(this)) LampAuto.start(this)
        if (Device.isTv(this)) { ch.rolfwalker.hauszentrale.home.HaCommands.start(this); ch.rolfwalker.hauszentrale.home.HubScreen.start(this) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        HouseMonitor.release()
        ch.rolfwalker.hauszentrale.home.Flights.release()
        ch.rolfwalker.hauszentrale.home.Travel.release()
        if (Device.isTv(this)) { ch.rolfwalker.hauszentrale.home.Hockey.release(); ch.rolfwalker.hauszentrale.home.Nhl.release(); ch.rolfwalker.hauszentrale.home.Poschte.release() }
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) {
            runCatching { ctx.startForegroundService(Intent(ctx, MonitorService::class.java)) }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, MonitorService::class.java))
        }
    }
}
