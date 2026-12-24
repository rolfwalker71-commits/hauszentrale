package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Request
import java.io.File

/** An article that can be put on the list. [key] names its picture on the Poschte server. */
data class ShopEntry(val name: String, val category: String, val key: String)
data class ShopAisle(val category: String, val label: String)

/**
 * The article catalogue of «Poschte!», read from the server's own web app (/js/katalog.js, generated from the Android
 * app there), so articles and pictures always match the server. The last copy is kept for the next start.
 */
object ShopCatalog {
    data class Data(val entries: List<ShopEntry> = emptyList(), val aisles: List<ShopAisle> = emptyList(), val basics: List<String> = emptyList()) {
        /** Names starting with the query first; «ruebli» finds «Rüebli». */
        fun search(query: String): List<ShopEntry> {
            val q = loose(query)
            if (q.isEmpty()) return emptyList()
            return entries.filter { q in loose(it.name) }.sortedByDescending { loose(it.name).startsWith(q) }
        }
        fun exact(name: String) = entries.firstOrNull { it.name.trim().equals(name.trim(), true) }
    }

    private val _data = MutableStateFlow(Data())
    val data: StateFlow<Data> = _data
    private var file: File? = null
    private var loadedAt = 0L

    fun init(ctx: Context) { file = File(ctx.filesDir, "poschte-katalog.js") }

    suspend fun ensure() = withContext(Dispatchers.IO) {
        if (_data.value.entries.isEmpty()) runCatching { file?.takeIf { it.exists() }?.readText()?.let { _data.value = parse(it) } }
        if (_data.value.entries.isNotEmpty() && System.currentTimeMillis() - loadedAt < 12 * 3600_000L) return@withContext
        runCatching {
            val text = Http.client.newCall(Request.Builder().url("${Settings.poschteUrl.trimEnd('/')}/js/katalog.js").header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
                if (!r.isSuccessful) error("${r.code}")
                r.body.string()
            }
            val d = parse(text)
            if (d.entries.isNotEmpty()) { _data.value = d; loadedAt = System.currentTimeMillis(); file?.writeText(text) }
        }
        Unit
    }

    fun loose(t: String) = t.trim().lowercase().replace("ä", "a").replace("ö", "o").replace("ü", "u").replace("é", "e").replace("è", "e")
        .replace("ue", "u").replace("ae", "a").replace("oe", "o")

    /** One «export const name = <JSON>;» per line. */
    internal fun parse(js: String): Data {
        fun part(name: String) = js.lineSequence().firstOrNull { it.startsWith("export const $name = ") }
            ?.substringAfter(" = ")?.trim()?.removeSuffix(";")?.let { json.parseToJsonElement(it) }
        fun str(e: kotlinx.serialization.json.JsonElement?) = (e as? JsonPrimitive)?.contentOrNull
        val pictures = part("pictures").obj()
        val entries = (part("groups") as? JsonArray).orEmpty().flatMap { g ->
            val pair = g as? JsonArray ?: return@flatMap emptyList()
            val category = str(pair.getOrNull(0)) ?: return@flatMap emptyList()
            (pair.getOrNull(1) as? JsonArray).orEmpty().mapNotNull(::str).map { ShopEntry(it, category, pictures.s(it) ?: picture(it)) }
        }
        val aisles = (part("aisles") as? JsonArray).orEmpty().mapNotNull { a -> a.obj().s("category")?.let { ShopAisle(it, a.obj().s("label") ?: it) } }
        return Data(entries, aisles, (part("basics") as? JsonArray).orEmpty().mapNotNull(::str))
    }

    /** File name of a picture, the same rule as in Poschte (core/Catalog.kt). */
    private fun picture(name: String) = name.lowercase().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue")
        .replace("é", "e").replace("è", "e").replace("î", "i").replace(Regex("[^a-z0-9]+"), "_").trim('_')

    /** What this list buys most, filled up with the basics. Only purchases count, so tiles stay put while adding. */
    fun often(bought: List<ShopBought>, listId: String, d: Data, count: Int = 24): List<ShopEntry> =
        (bought.filter { it.listId == listId }.groupBy { it.name.lowercase() }.values
            .sortedWith(compareByDescending<List<ShopBought>> { it.size }.thenBy { it.first().name.lowercase() })
            .map { it.first().entry } + d.basics.mapNotNull(d::exact)).distinctBy { it.name.lowercase() }.take(count)
}
