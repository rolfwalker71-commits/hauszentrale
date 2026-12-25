package ch.rolfwalker.hauszentrale

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import ch.rolfwalker.hauszentrale.apps.AppRepo
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.system.Alerts
import ch.rolfwalker.hauszentrale.system.Device
import ch.rolfwalker.hauszentrale.ui.AlertsScreen
import ch.rolfwalker.hauszentrale.ui.AllAppsScreen
import ch.rolfwalker.hauszentrale.ui.Launcher
import ch.rolfwalker.hauszentrale.ui.NetworkScreen
import ch.rolfwalker.hauszentrale.ui.RobotScreen
import ch.rolfwalker.hauszentrale.ui.PhoneHome
import ch.rolfwalker.hauszentrale.ui.ProxmoxScreen
import ch.rolfwalker.hauszentrale.ui.Screen
import ch.rolfwalker.hauszentrale.ui.SettingsScreen
import ch.rolfwalker.hauszentrale.ui.SynologyScreen
import ch.rolfwalker.hauszentrale.ui.theme.HauszentraleTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val stack = mutableStateListOf(Screen.Home)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("forceTv", false) == true) { Device.forceTv = true; ch.rolfwalker.hauszentrale.system.MonitorService.start(this) }
        if (BuildConfig.DEBUG) intent?.getIntExtra("demoTimer", 0)?.takeIf { it > 0 }?.let { ch.rolfwalker.hauszentrale.home.KitchenTimer.start(this, it, "Pizza") }
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("demoBirthdays", false) == true) ch.rolfwalker.hauszentrale.home.Birthdays.demo()
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("demoAgenda", false) == true) ch.rolfwalker.hauszentrale.home.Agenda.demo()
        val tv = Device.isTv(this)
        if (intent?.getStringExtra("screen") == "alerts") stack.add(Screen.Alerts)
        if (BuildConfig.DEBUG) intent?.getStringExtra("importShiftArt")?.let { n -> runCatching { ch.rolfwalker.hauszentrale.home.ShiftArt.importBackup(java.io.File(filesDir, n).readText()) } }
        if (BuildConfig.DEBUG) ch.rolfwalker.hauszentrale.ui.debugSky = ch.rolfwalker.hauszentrale.home.Sky.entries.firstOrNull { it.name == intent?.getStringExtra("debugSky") }
        if (BuildConfig.DEBUG) intent?.getStringExtra("debugScreen")?.let { n -> Screen.entries.firstOrNull { it.name == n }?.let { stack.add(it) } }
        lifecycleScope.launch { AppRepo.load(this@MainActivity) }
        // debug: both Hub pages as files, without a Hub
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("debugHub", false) == true) lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.delay(7_000); runCatching { ch.rolfwalker.hauszentrale.home.HubScreen.debug(this@MainActivity) }
        }
        setContent {
            HauszentraleTheme {
                val house by HouseMonitor.state.collectAsStateWithLifecycle()
                val apps by AppRepo.apps.collectAsStateWithLifecycle()
                LifecycleResumeEffect(Unit) {
                    HouseMonitor.acquire()
                    ch.rolfwalker.hauszentrale.home.Travel.acquireView()
                    ch.rolfwalker.hauszentrale.home.Hockey.acquire(); ch.rolfwalker.hauszentrale.home.Nhl.acquire(); ch.rolfwalker.hauszentrale.home.Poschte.acquire(); ch.rolfwalker.hauszentrale.home.Lamps.acquire(); ch.rolfwalker.hauszentrale.home.HomeAssistant.acquire(); ch.rolfwalker.hauszentrale.home.Paperless.acquire()
                    Alerts.launcherVisible = true
                    onPauseOrDispose { HouseMonitor.release(); ch.rolfwalker.hauszentrale.home.Travel.releaseView(); ch.rolfwalker.hauszentrale.home.Hockey.release(); ch.rolfwalker.hauszentrale.home.Nhl.release(); ch.rolfwalker.hauszentrale.home.Poschte.release(); ch.rolfwalker.hauszentrale.home.Lamps.release(); ch.rolfwalker.hauszentrale.home.HomeAssistant.release(); ch.rolfwalker.hauszentrale.home.Paperless.release(); Alerts.launcherVisible = false }
                }
                val favorites = remember(apps, Settings.favorites) { AppRepo.favorites(apps) }
                val nav: (Screen) -> Unit = { stack.add(it) }
                val back: () -> Unit = { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
                // the home screen of a launcher has nowhere to go back to
                BackHandler(enabled = stack.size > 1 || tv) { back() }
                when (stack.last()) {
                    Screen.Home -> if (tv) Launcher(house, apps, favorites, nav) else PhoneHome(house, nav)
                    Screen.AllApps -> AllAppsScreen(apps, back)
                    Screen.Settings -> SettingsScreen(tv, back)
                    Screen.Proxmox -> ProxmoxScreen(house, tv, back)
                    Screen.Synology -> SynologyScreen(house, tv, back)
                    Screen.Alerts -> AlertsScreen(house, tv, back)
                    Screen.Network -> NetworkScreen(house, tv, back)
                    Screen.Robot -> RobotScreen(house, tv, back)
                    Screen.Weather -> ch.rolfwalker.hauszentrale.ui.WeatherScreen(house, tv, back)
                    Screen.Flights -> ch.rolfwalker.hauszentrale.ui.FlightScreen(tv, back)
                    Screen.Travel -> ch.rolfwalker.hauszentrale.ui.TravelScreen(tv, back)
                    Screen.Hockey -> ch.rolfwalker.hauszentrale.ui.HockeyScreen(tv, back)
                    Screen.Nhl -> ch.rolfwalker.hauszentrale.ui.HockeyScreen(tv, back, nhl = true)
                    Screen.Shopping -> ch.rolfwalker.hauszentrale.ui.ShoppingScreen(tv, back)
                    Screen.Birthdays -> ch.rolfwalker.hauszentrale.ui.BirthdayScreen(tv, back)
                    Screen.Agenda -> ch.rolfwalker.hauszentrale.ui.AgendaScreen(tv, back)
                    Screen.Phones -> ch.rolfwalker.hauszentrale.ui.PhonesScreen(tv, back)
                    Screen.Paperless -> ch.rolfwalker.hauszentrale.ui.PaperlessScreen(tv, back)
                    Screen.Speakers -> ch.rolfwalker.hauszentrale.ui.SpeakerScreen(tv, back)
                    Screen.Lights -> ch.rolfwalker.hauszentrale.ui.LightScreen(tv, back)
                }
                LaunchedEffect(Unit) { HouseMonitor.refreshNow() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home button: back to the start screen; from a notification: straight to the warnings
        stack.clear(); stack.add(Screen.Home)
        if (intent.getStringExtra("screen") == "alerts") stack.add(Screen.Alerts)
        lifecycleScope.launch { AppRepo.load(this@MainActivity) }
    }
}
