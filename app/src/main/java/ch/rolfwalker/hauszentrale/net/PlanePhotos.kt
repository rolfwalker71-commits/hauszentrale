package ch.rolfwalker.hauszentrale.net

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import ch.rolfwalker.hauszentrale.BuildConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Aircraft photos from planespotters.net (free photo API). Only the aircraft's ICAO hex code (or registration) is
 * sent; the API asks for a contact address in the User-Agent, so the public repository of the app is named there.
 * One request per card, the last 12 photos stay in memory.
 */
object PlanePhotos {
    data class Photo(val bitmap: Bitmap, val credit: String)

    private const val AGENT = "Hauszentrale/" + BuildConfig.VERSION_NAME + " (+https://github.com/rolfwalker71-commits/hauszentrale)"
    private val client by lazy { Http.client.newBuilder().callTimeout(6, TimeUnit.SECONDS).build() }
    private val cache = LruCache<String, Photo>(12)
    private val json = Json { ignoreUnknownKeys = true }

    /** Blocking; call off the main thread. Null when there is no photo or the service does not answer. */
    fun fetch(hex: String, reg: String?): Photo? {
        cache.get(hex)?.let { return it }
        val keys = listOfNotNull("hex/" + hex.lowercase(), reg?.takeIf { it.isNotBlank() }?.let { "reg/" + it.uppercase() })
        for (k in keys) {
            val p = runCatching { one(k) }.getOrNull() ?: continue
            cache.put(hex, p)
            return p
        }
        return null
    }

    private fun one(key: String): Photo? {
        val body = client.newCall(Request.Builder().url("https://api.planespotters.net/pub/photos/$key").header("User-Agent", AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            r.body.string()
        }
        val ph = json.parseToJsonElement(body).jsonObject["photos"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        val src = ph["thumbnail_large"]?.jsonObject?.get("src")?.jsonPrimitive?.content ?: ph["thumbnail"]?.jsonObject?.get("src")?.jsonPrimitive?.content ?: return null
        if (!src.startsWith("https://")) return null
        val who = ph["photographer"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        val bytes = client.newCall(Request.Builder().url(src).header("User-Agent", AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            r.body.bytes().takeIf { it.size < 1_000_000 }
        } ?: return null
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }) ?: return null
        return Photo(bmp, "Foto: " + (who?.let { "$it / " } ?: "") + "planespotters.net")
    }
}
