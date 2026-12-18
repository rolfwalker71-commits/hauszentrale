package ch.rolfwalker.hauszentrale.system

import android.app.AppOpsManager
import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Process
import android.provider.Settings as AndroidSettings

object Device {
    private var appCtx: Context? = null
    fun init(ctx: Context) { appCtx = ctx.applicationContext }

    /** The name the user gave this device (Google TV: Einstellungen → System → Info → Gerätename), else the model. */
    fun name(ctx: Context? = appCtx): String = runCatching {
        ctx?.let { AndroidSettings.Global.getString(it.contentResolver, AndroidSettings.Global.DEVICE_NAME) }
    }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.replace(Regex("[\\s|,]+"), " ")?.take(40) ?: android.os.Build.MODEL

    /** Debug builds only: the TV layout on a tablet emulator (`am start … --ez forceTv true`). */
    @Volatile var forceTv = false

    fun isTv(ctx: Context): Boolean = forceTv ||
        (ctx.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    fun canDrawOverlays(ctx: Context) = AndroidSettings.canDrawOverlays(ctx)

    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    }

    fun homeServiceEnabled(ctx: Context): Boolean {
        val enabled = AndroidSettings.Secure.getString(ctx.contentResolver, AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val me = ComponentName(ctx, HomeButtonService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /** Animations off in the developer settings count as "reduce motion". */
    fun reduceMotion(ctx: Context) = AndroidSettings.Global.getFloat(ctx.contentResolver, AndroidSettings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}
