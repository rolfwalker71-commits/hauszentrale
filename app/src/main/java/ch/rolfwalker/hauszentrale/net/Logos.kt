package ch.rolfwalker.hauszentrale.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * Airline logos (links from the Überflug server: Soaring Symbols, airline-logos on GitHub, data URIs), scaled to
 * 128 × 128 px (sharp on the TV start page as well): kept in memory (48, about 3 MB) and on disk in the cache folder, so each is fetched only once.
 */
object Logos {
    private const val PX = 128
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val memory = LruCache<String, ImageBitmap>(48)
    private val busy = mutableSetOf<String>()
    private val failed = mutableMapOf<String, Long>()
    private val _version = MutableStateFlow(0)
    /** Goes up whenever a logo arrived, so drawings that use [get] redraw. */
    val version: StateFlow<Int> = _version
    private lateinit var dir: File

    fun init(ctx: Context) { dir = File(ctx.cacheDir, "logos").apply { mkdirs() } }

    private val exact = LruCache<String, Bitmap>(16)

    /**
     * Hockey and other small logos for views: loaded at 256 px and scaled to exactly [px] in halving steps
     * (one big step with bilinear filtering makes small logos grainy).
     */
    fun sharp(url: String?, px: Int): Bitmap? {
        if (url.isNullOrBlank() || px <= 0) return null
        val key = "$url@$px"
        exact.get(key)?.let { return it }
        var b = get(url, 256)?.asAndroidBitmap() ?: return null
        while (b.width / 2 >= px) b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
        if (b.width != px) b = Bitmap.createScaledBitmap(b, px, px, true)
        exact.put(key, b)
        return b
    }

    /** The logo if it is ready; otherwise starts loading it and returns null. */
    fun get(url: String?, px: Int = PX): ImageBitmap? {
        if (url.isNullOrBlank()) return null
        memory.get("$url@$px")?.let { return it }
        request(url, px)
        return null
    }

    @Synchronized private fun request(url: String, px: Int) {
        if ("$url@$px" in busy || (failed[url]?.let { System.currentTimeMillis() - it < 30 * 60_000 } == true) || !::dir.isInitialized) return
        busy += "$url@$px"
        scope.launch {
            val bmp = runCatching { load(url, px) }.getOrNull()
            synchronized(this@Logos) {
                busy -= "$url@$px"
                if (bmp != null) memory.put("$url@$px", bmp.asImageBitmap()) else failed[url] = System.currentTimeMillis()
            }
            if (bmp != null) _version.value++
        }
    }

    private fun load(url: String, PX: Int): Bitmap? {
        val file = File(dir, MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) } + "-$PX.png")
        if (file.exists()) BitmapFactory.decodeFile(file.path)?.let { return it }
        val bytes = when {
            url.startsWith("data:") -> Base64.decode(url.substringAfter("base64,"), Base64.DEFAULT)
            url.startsWith("https://") -> Http.client.newCall(Request.Builder().url(url).header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
                if (!r.isSuccessful) return null
                r.body.bytes().takeIf { it.size < 2_000_000 }
            }
            else -> null
        } ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= PX && bounds.outHeight / (sample * 2) >= PX) sample *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        // fit into a square, keeping the proportions
        val k = PX.toFloat() / maxOf(raw.width, raw.height)
        val out = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(out).drawBitmap(
            raw, null,
            android.graphics.RectF((PX - raw.width * k) / 2, (PX - raw.height * k) / 2, (PX + raw.width * k) / 2, (PX + raw.height * k) / 2),
            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
        )
        if (raw !== out) raw.recycle()
        runCatching { file.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        return out
    }
}
