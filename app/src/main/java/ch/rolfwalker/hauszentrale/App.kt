package ch.rolfwalker.hauszentrale

import android.app.Application
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.system.Alerts
import ch.rolfwalker.hauszentrale.system.Device
import ch.rolfwalker.hauszentrale.system.MonitorService

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Device.init(this)
        ch.rolfwalker.hauszentrale.system.MemWatch.start()
        Settings.init(this)
        Secrets.init(this)
        Alerts.init(this)
        HouseMonitor.init(this)
        ch.rolfwalker.hauszentrale.home.History.init(this)
        ch.rolfwalker.hauszentrale.home.Eufy.init(this)
        ch.rolfwalker.hauszentrale.home.Flights.init(this)
        ch.rolfwalker.hauszentrale.home.Travel.init(this)
        ch.rolfwalker.hauszentrale.home.Hockey.init(this)
        ch.rolfwalker.hauszentrale.home.Nhl.init(this)
        ch.rolfwalker.hauszentrale.home.Poschte.init(this)
        ch.rolfwalker.hauszentrale.home.HomeAssistant.init(this)
        ch.rolfwalker.hauszentrale.home.Paperless.init(this)
        ch.rolfwalker.hauszentrale.net.Logos.init(this)
        ch.rolfwalker.hauszentrale.home.ShiftArt.init(this)
        ch.rolfwalker.hauszentrale.home.RobotMaps.init(this)
        // On the TV the monitor runs all the time (warning card over films); on phones only if switched on.
        if (Device.isTv(this) || Settings.monitorInBackground) MonitorService.start(this)
    }
}
