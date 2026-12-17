package ch.rolfwalker.hauszentrale.apps

import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.system.Device
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

data class TvApp(
    val packageName: String,
    val activity: ComponentName,
    val label: String,
    /** 16:9 banner, or the icon centred on a tinted tile when the app has no banner. */
    val banner: ImageBitmap,
    val hasBanner: Boolean,
    /** Glow colour taken from the banner (ARGB). */
    val color: Int,
    val lastUsed: Long?,
)

/** Installed apps for the launcher. TV: LEANBACK_LAUNCHER; elsewhere: LAUNCHER. */
object AppRepo {
    private val _apps = MutableStateFlow<List<TvApp>>(emptyList())
    val apps: StateFlow<List<TvApp>> = _apps

    suspend fun load(ctx: Context) = withContext(Dispatchers.IO) {
        val pm = ctx.packageManager
        val category = if (Device.isTv(ctx)) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER
        val infos = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), PackageManager.MATCH_ALL)
        val usage = lastUsed(ctx)
        val list = infos.filter { it.activityInfo.packageName != ctx.packageName }
            .distinctBy { it.activityInfo.packageName }
            .map { ri ->
                val ai = ri.activityInfo
                val banner = ai.loadBanner(pm) ?: ai.applicationInfo.loadBanner(pm)
                val bmp = if (banner != null) render(banner, 320, 180) else iconTile(ai.loadIcon(pm))
                TvApp(
                    packageName = ai.packageName,
                    activity = ComponentName(ai.packageName, ai.name),
                    label = ri.loadLabel(pm).toString(),
                    banner = bmp.asImageBitmap(),
                    hasBanner = banner != null,
                    color = dominant(bmp),
                    lastUsed = usage[ai.packageName],
                )
            }
            .sortedBy { it.label.lowercase() }
        _apps.value = list
        if (Settings.favorites.isEmpty() && list.isNotEmpty()) Settings.favorites = defaultFavorites(list)
    }

    /** First start: the six most recently used apps if usage access is granted, otherwise the first six alphabetically. */
    private fun defaultFavorites(list: List<TvApp>): List<String> {
        val used = list.filter { it.lastUsed != null }.sortedByDescending { it.lastUsed }
        return (used + list).map { it.packageName }.distinct().take(6)
    }

    fun favorites(all: List<TvApp>): List<TvApp> {
        val byPkg = all.associateBy { it.packageName }
        return Settings.favorites.mapNotNull { byPkg[it] }
    }

    fun toggleFavorite(pkg: String) {
        Settings.favorites = if (pkg in Settings.favorites) Settings.favorites - pkg else Settings.favorites + pkg
    }

    fun move(pkg: String, by: Int) {
        val l = Settings.favorites.toMutableList()
        val i = l.indexOf(pkg)
        val j = (i + by).coerceIn(0, l.lastIndex)
        if (i < 0 || i == j) return
        l.removeAt(i); l.add(j, pkg)
        Settings.favorites = l
    }

    fun toggleHidden(pkg: String) {
        Settings.hiddenApps = if (pkg in Settings.hiddenApps) Settings.hiddenApps - pkg else Settings.hiddenApps + pkg
    }

    fun launch(ctx: Context, app: TvApp) {
        val i = Intent(Intent.ACTION_MAIN).addCategory(if (Device.isTv(ctx)) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER)
            .setComponent(app.activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        runCatching { ctx.startActivity(i) }.onFailure {
            ctx.packageManager.getLaunchIntentForPackage(app.packageName)?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    fun openInfo(ctx: Context, pkg: String) {
        runCatching {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun lastUsed(ctx: Context): Map<String, Long> {
        if (!Device.hasUsageAccess(ctx)) return emptyMap()
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return emptyMap()
        val now = System.currentTimeMillis()
        return runCatching {
            usm.queryAndAggregateUsageStats(now - 60L * 24 * 3600_000, now)
                .filterValues { it.lastTimeUsed > 0 && it.totalTimeInForeground > 0 }
                .mapValues { it.value.lastTimeUsed }
        }.getOrDefault(emptyMap())
    }

    private fun render(d: Drawable, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, w, h)
        d.draw(c)
        return bmp
    }

    private fun iconTile(icon: Drawable): Bitmap {
        val bmp = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val probe = render(icon, 24, 24)
        val tint = dominant(probe)
        c.drawColor(Color.rgb(Color.red(tint) / 3, Color.green(tint) / 3, Color.blue(tint) / 3))
        icon.setBounds(110, 40, 210, 140)
        icon.draw(c)
        return bmp
    }

    /** Average of the saturated pixels, brightened a bit: the glow behind the home screen. */
    private fun dominant(bmp: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(bmp, 32, 18, true)
        var r = 0L; var g = 0L; var b = 0L; var n = 0L
        val hsv = FloatArray(3)
        for (x in 0 until small.width) for (y in 0 until small.height) {
            val p = small.getPixel(x, y)
            if (Color.alpha(p) < 128) continue
            Color.colorToHSV(p, hsv)
            val weight = if (hsv[1] > 0.25f && hsv[2] > 0.2f) 4 else 1
            r += Color.red(p) * weight; g += Color.green(p) * weight; b += Color.blue(p) * weight; n += weight
        }
        if (n == 0L) return Color.rgb(47, 107, 255)
        Color.colorToHSV(Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt()), hsv)
        if (hsv[1] < 0.15f) return Color.rgb(70, 90, 130) // grey banners: a calm blue instead of grey fog
        hsv[1] = (hsv[1] * 1.3f).coerceAtMost(0.9f)
        hsv[2] = hsv[2].coerceIn(0.55f, 0.95f)
        return Color.HSVToColor(hsv)
    }
}
