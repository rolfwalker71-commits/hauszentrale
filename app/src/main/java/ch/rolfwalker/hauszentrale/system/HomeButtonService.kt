package ch.rolfwalker.hauszentrale.system

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import ch.rolfwalker.hauszentrale.MainActivity
import ch.rolfwalker.hauszentrale.data.Settings

/**
 * Google TV offers no setting for the default launcher. When the Google home screen comes to the front
 * (Home button, end of an app, after boot), this service opens the Hauszentrale instead.
 * It only looks at the package name of the window that comes to the front, never at its content, and of the
 * keys only at Back while one of our cards is shown (to close it early).
 */
class HomeButtonService : AccessibilityService() {
    override fun onServiceConnected() { super.onServiceConnected(); running = this }
    override fun onDestroy() { if (running === this) running = null; super.onDestroy() }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg != GOOGLE_HOME) {
            // leaving the Google home screen ends the "opened on purpose" exception
            if (pkg != packageName && pkg != "com.android.systemui") googleOnPurpose = false
            return
        }
        if (!Settings.homeOverride || googleOnPurpose) return
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private var backTaken = false

    /**
     * Only the Back key, and only while a Hauszentrale card is on screen: closes the card and keeps that one press
     * from the app below. Every other key, and Back without a card, goes on unchanged.
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return false
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) backTaken = WarningOverlay.showing
                backTaken
            }
            KeyEvent.ACTION_UP -> {
                if (!backTaken) return false
                backTaken = false
                WarningOverlay.dismiss(this)
                true
            }
            else -> false
        }
    }

    override fun onInterrupt() {}

    companion object {
        const val GOOGLE_HOME = "com.google.android.apps.tv.launcherx"

        /** Set when the user opens the Google home screen on purpose from the settings. */
        @Volatile var googleOnPurpose = false

        @Volatile private var running: HomeButtonService? = null

        /** Puts the box to sleep (as the power key would); false when the service is not switched on. */
        fun sleep(): Boolean = running?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) ?: false
    }
}
