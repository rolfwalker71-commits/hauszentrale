package ch.rolfwalker.hauszentrale.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * The shift types of the Shiftplanner app (code, name, colour, picture), taken from its backup
 * (Mehr → Daten → Backup teilen, «Schichtbilder einschliessen») and shared to the Hauszentrale.
 * The calendar only has "F2 · Frühdienst"; the picture is found again by the code. Pictures are kept
 * small (192 px JPEG) in the files folder and go to the boxes with «Übertragen».
 */
object ShiftArt {
    data class Art(val code: String, val name: String, val color: Long?, val file: String?)

    private const val PX = 192
    private lateinit var dir: File
    private lateinit var appCtx: Context
    private val cache = LruCache<String, ImageBitmap>(24)
    private val _arts = MutableStateFlow<List<Art>>(emptyList())
    val arts: StateFlow<List<Art>> = _arts

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        dir = File(ctx.filesDir, "shiftart").apply { mkdirs() }
        _arts.value = decode(ctx.getSharedPreferences("shiftart", Context.MODE_PRIVATE).getString("list", "") ?: "")
    }

    fun has() = _arts.value.isNotEmpty()

    /** The shift type of a calendar shift: by code, else by name. */
    fun find(code: String?, title: String): Art? {
        val l = _arts.value
        if (!code.isNullOrBlank()) l.firstOrNull { it.code.equals(code.trim(), true) }?.let { return it }
        val t = title.trim()
        return l.firstOrNull { it.name.equals(t, true) || it.code.equals(t, true) || "${it.code} · ${it.name}".equals(t, true) }
    }

    fun image(a: Art?): ImageBitmap? {
        val f = a?.file ?: return null
        cache.get(f)?.let { return it }
        if (!::dir.isInitialized) return null
        val bmp = BitmapFactory.decodeFile(File(dir, f).path)?.asImageBitmap() ?: return null
        cache.put(f, bmp); return bmp
    }

    /** Takes the shift types of a Shiftplanner backup; returns (types, with picture). */
    fun importBackup(text: String): Pair<Int, Int> {
        val root = Json.parseToJsonElement(text) as? JsonObject ?: error("Keine Shiftplanner-Datei")
        val types = root["shiftTypes"] as? JsonArray ?: error("Keine Schichtarten in der Datei (Shiftplanner-Backup wählen)")
        val list = types.mapNotNull { it as? JsonObject }.map { o ->
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            Triple(s("code").orEmpty(), s("name").orEmpty(), s("colorHex")) to s("imageBase64")?.let { b ->
                runCatching { shrink(Base64.decode(b, Base64.DEFAULT)) }.getOrNull()
            }
        }.filter { it.first.first.isNotBlank() || it.first.second.isNotBlank() }
        if (list.isEmpty()) error("Keine Schichtarten in der Datei")
        store(list.map { (t, jpg) -> Triple(t.first, t.second, t.third?.let(::hex)) to jpg })
        return list.size to list.count { it.second != null }
    }

    /** For «Übertragen»: the types with their (small) pictures. */
    fun exportJson(): JsonArray = buildJsonArray {
        _arts.value.forEach { a ->
            add(buildJsonObject {
                put("code", a.code); put("name", a.name); a.color?.let { put("color", it) }
                a.file?.let { f -> runCatching { File(dir, f).readBytes() }.getOrNull()?.let { put("jpg", Base64.encodeToString(it, Base64.NO_WRAP)) } }
            })
        }
    }

    fun importJson(arr: JsonArray) {
        val list = arr.mapNotNull { it as? JsonObject }.map { o ->
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            Triple(s("code").orEmpty(), s("name").orEmpty(), s("color")?.toLongOrNull()) to s("jpg")?.let { runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull() }
        }
        if (list.isNotEmpty()) store(list)
    }

    fun clear() = store(emptyList())

    private fun store(list: List<Pair<Triple<String, String, Long?>, ByteArray?>>) {
        dir.listFiles()?.forEach { it.delete() }
        cache.evictAll()
        val arts = list.mapIndexed { i, (t, jpg) ->
            val name = jpg?.let { "art$i-${System.currentTimeMillis()}.jpg".also { n -> File(dir, n).writeBytes(it) } }
            Art(t.first, t.second, t.third, name)
        }
        _arts.value = arts
        appCtx.getSharedPreferences("shiftart", Context.MODE_PRIVATE).edit().putString("list", encode(arts)).apply()
        Agenda.touch()
    }

    private fun shrink(bytes: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= PX && bounds.outHeight / (sample * 2) >= PX) sample *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val k = PX.toFloat() / maxOf(raw.width, raw.height)
        val scaled = if (k < 1f) Bitmap.createScaledBitmap(raw, (raw.width * k).toInt().coerceAtLeast(1), (raw.height * k).toInt().coerceAtLeast(1), true) else raw
        return ByteArrayOutputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 86, it); it.toByteArray() }
    }

    internal fun hex(s: String): Long? {
        val h = s.trim().removePrefix("#")
        return when (h.length) { 6 -> h.toLongOrNull(16)?.let { 0xFF000000L or it }; 8 -> h.toLongOrNull(16); else -> null }
    }

    private fun encode(l: List<Art>) = l.joinToString("\n") { listOf(it.code, it.name, it.color?.toString() ?: "", it.file ?: "").joinToString("\t") { f -> f.replace('\t', ' ').replace('\n', ' ') } }
    private fun decode(s: String) = s.lines().mapNotNull { l -> l.split('\t').takeIf { it.size >= 4 }?.let { Art(it[0], it[1], it[2].toLongOrNull(), it[3].ifBlank { null }) } }
}
