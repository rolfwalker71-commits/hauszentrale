package ch.rolfwalker.hauszentrale.system

import android.os.Bundle
import android.service.dreams.DreamService
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.home.Travel
import ch.rolfwalker.hauszentrale.ui.ScreensaverContent
import ch.rolfwalker.hauszentrale.ui.theme.HauszentraleTheme

/** Android screensaver (Daydream): chosen in the TV's settings as screensaver; any key ends it. */
class Screensaver : DreamService(), LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        saved.performRestore(null)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true; isFullscreen = true; isScreenBright = true
        val view = ComposeView(this).apply { setContent { HauszentraleTheme { ScreensaverContent() } } }
        window.decorView.setViewTreeLifecycleOwner(this)
        window.decorView.setViewTreeSavedStateRegistryOwner(this)
        setContentView(view)
    }

    /**
     * Any key ends the screensaver and opens the Hauszentrale: Google TV would otherwise go back to its own home screen.
     * The dream is in front while the key arrives, so it may start the launcher.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && !leaving) {
            leaving = true
            runCatching {
                startActivity(android.content.Intent(this, ch.rolfwalker.hauszentrale.MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
            finish()
        }
        return true
    }
    private var leaving = false

    override fun onDreamingStarted() {
        leaving = false
        super.onDreamingStarted()
        HouseMonitor.acquire(); Travel.acquireView()
        Alerts.screensaverVisible = true
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onDreamingStopped() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        HouseMonitor.release(); Travel.releaseView()
        Alerts.screensaverVisible = false
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDetachedFromWindow()
    }
}

/** The same screensaver as a full-screen page, to try it from the settings; any key closes it. */
class ScreensaverPreview : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { HauszentraleTheme { ScreensaverContent() } }
    }
    override fun onResume() { super.onResume(); HouseMonitor.acquire(); Travel.acquireView(); Alerts.screensaverVisible = true }
    override fun onPause() { HouseMonitor.release(); Travel.releaseView(); Alerts.screensaverVisible = false; super.onPause() }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean { if (event.action == KeyEvent.ACTION_UP) finish(); return true }
}
