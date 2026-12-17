package ch.rolfwalker.hauszentrale.system

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import ch.rolfwalker.hauszentrale.MainActivity
import ch.rolfwalker.hauszentrale.data.Settings

/**
 * Google TV offers no setting for the default launcher. When the Google home screen comes to the front
 * (Home button, end of an app, after boot), this service opens the Hauszentrale instead.
 * It only looks at the package name of the window that comes to the front, never at its content.
 */
class HomeButtonService : AccessibilityService() {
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

    override fun onInterrupt() {}

    companion object {
        const val GOOGLE_HOME = "com.google.android.apps.tv.launcherx"

        /** Set when the user opens the Google home screen on purpose from the settings. */
        @Volatile var googleOnPurpose = false
    }
}
