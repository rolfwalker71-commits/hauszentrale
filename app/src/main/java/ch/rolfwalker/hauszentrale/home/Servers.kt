package ch.rolfwalker.hauszentrale.home

import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * A Proxmox VE ([PVE]) or Proxmox Backup Server ([PBS]). The first Proxmox ([Servers.main]) lives in its own settings
 * since v0.1; further ones are a list. The token secret is never part of this, only [secretId].
 */
data class Server(
    val id: String, val kind: String, val name: String, val url: String, val tokenId: String,
    val fingerprint: String? = null,
    /** Off for a server that is only switched on now and then. */
    val warnDown: Boolean = true,
) {
    val isMain get() = id.isEmpty()
    val isPbs get() = kind == PBS
    val secretId get() = if (isMain) Secrets.PROXMOX_TOKEN else "server_$id"
    val configured get() = url.isNotBlank() && tokenId.contains('!') && Secrets.has(secretId)

    companion object { const val PVE = "pve"; const val PBS = "pbs" }
}

object Servers {
    val main get() = Server("", Server.PVE, Settings.proxmoxName.ifBlank { "Proxmox" }, Settings.proxmoxUrl, Settings.proxmoxTokenId, Settings.proxmoxFingerprint)
    val extra get() = parse(Settings.serversRaw)
    /** All that can be asked: the first Proxmox, further ones, then the Backup Servers. */
    fun configured() = (listOf(main) + extra).filter { it.configured }.sortedBy { it.isPbs }

    fun save(s: Server) { Settings.serversRaw = format(if (extra.any { it.id == s.id }) extra.map { if (it.id == s.id) s else it } else extra + s) }

    fun remove(id: String) {
        Settings.serversRaw = format(extra.filter { it.id != id })
        Secrets.set("server_$id", "")
        Settings.expectedRunning = Settings.expectedRunning.filterNot { it.startsWith("$id:") }.toSet()
    }

    fun newId() = java.util.UUID.randomUUID().toString().take(8)

    fun parse(raw: String): List<Server> = runCatching {
        json.parseToJsonElement(raw.ifBlank { "[]" }).arr().orEmpty().mapNotNull { e ->
            val o = e.obj() ?: return@mapNotNull null
            val id = o.s("id")?.takeIf { it.matches(Regex("[A-Za-z0-9]{1,16}")) } ?: return@mapNotNull null
            val kind = o.s("kind")?.takeIf { it == Server.PVE || it == Server.PBS } ?: return@mapNotNull null
            Server(id, kind, o.s("name").orEmpty(), o.s("url").orEmpty(), o.s("tokenId").orEmpty(), o.s("fingerprint"), o.b("warnDown") ?: true)
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    fun format(list: List<Server>): String = buildJsonArray {
        list.forEach { s ->
            add(buildJsonObject {
                put("id", s.id); put("kind", s.kind); put("name", s.name); put("url", s.url); put("tokenId", s.tokenId)
                s.fingerprint?.let { put("fingerprint", it) }; put("warnDown", s.warnDown)
            })
        }
    }.toString()

    /**
     * Servers of another device joined with the own ones: the same server (id, or kind and address) is taken over,
     * own ones stay. Second: received id → id here, to file the token under.
     */
    fun merge(own: List<Server>, received: List<Server>): Pair<List<Server>, Map<String, String>> {
        val out = own.toMutableList(); val ids = mutableMapOf<String, String>()
        received.filter { it.url.isNotBlank() }.forEach { r ->
            val i = out.indexOfFirst { it.id == r.id }.takeIf { it >= 0 } ?: out.indexOfFirst { it.kind == r.kind && it.url.equals(r.url, true) }
            if (i >= 0) { ids[r.id] = out[i].id; out[i] = r.copy(id = out[i].id) } else { ids[r.id] = r.id; out += r }
        }
        return out to ids
    }

    /** "192.168.1.20" → "https://192.168.1.20:8007"; always https (the token must not travel in the clear). */
    fun normalizeUrl(input: String, kind: String): String {
        val t = input.trim().substringBefore('#').trimEnd('/')
        if (t.isEmpty()) return ""
        val host = t.replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "").substringBefore('/')
        val typedScheme = t.contains("://")
        val ip = host.substringBefore(':').matches(Regex("[0-9.]+"))
        val port = if (host.contains(':') || (typedScheme && !ip)) "" else if (kind == Server.PBS) ":8007" else ":8006"
        return "https://$host$port"
    }

    /** Reaches the server without pinning and reports its certificate; the token is not sent before the person trusts it. */
    suspend fun probe(s: Server): Proxmox.Probe = withContext(Dispatchers.IO) {
        val (client, trust) = Http.lan(null, probe = true)
        runCatching {
            val req = Request.Builder().url((s.url.trimEnd('/') + "/api2/json/version").toHttpUrl()).header("User-Agent", Http.USER_AGENT).build()
            client.newCall(req).execute().use { r -> Proxmox.Probe(trust.observed, r.code, null, null) }
        }.getOrElse { Proxmox.Probe(trust.observed, 0, null, it.message ?: it.javaClass.simpleName) }
    }
}

data class PbsStore(
    val name: String, val used: Long, val total: Long, val error: String? = null, val mounted: Boolean = true,
    /** Epoch seconds; null when unknown or not getting fuller. */
    val fullAt: Long? = null,
) {
    val percent get() = if (total > 0) used * 100.0 / total else 0.0
}

/** One backup group (a VM, container or host) of a datastore. */
data class PbsGroup(val store: String, val ns: String, val type: String, val id: String, val last: Long, val count: Int, val comment: String?)

data class PbsNode(val cpu: Double, val mem: Long, val maxMem: Long, val uptime: Long, val rootUsed: Long, val rootTotal: Long)

/** The slower part, every 10 minutes. */
data class PbsExtra(
    val groups: List<PbsGroup> = emptyList(),
    /** Newest first, of the last [Pbs.TASK_DAYS] days. */
    val tasks: List<PveTask> = emptyList(),
    val updates: List<PveUpdate>? = null,
    val missing: List<String> = emptyList(),
    val at: Long = 0,
) {
    /** The newest finished run of each job; a failed one is a problem until it runs well again. */
    val broken get() = tasks.filter { !it.running }.groupBy { it.type to it.id }.values.map { l -> l.maxBy { it.start } }.filter { it.failed && it.type in Pbs.JOBS }
    fun lastOf(type: String) = tasks.filter { it.type == type && !it.running }.maxByOrNull { it.start }
}

data class PbsStatus(val version: String?, val node: PbsNode?, val stores: List<PbsStore>, val extra: PbsExtra? = null) {
    val fullest get() = stores.maxByOrNull { it.percent }
}

/** Proxmox Backup Server API (`PBSAPIToken=user@realm!id:secret`; note the colon, Proxmox VE uses "="). Read only. */
class Pbs(private val sv: Server) {
    private suspend fun call(path: String): JsonElement? = withContext(Dispatchers.IO) {
        val (client, _) = Http.lan(sv.fingerprint)
        val req = Request.Builder().url((sv.url.trimEnd('/') + "/api2/json/" + path).toHttpUrl())
            .header("Authorization", "PBSAPIToken=${sv.tokenId}:${Secrets.get(sv.secretId).orEmpty()}").header("User-Agent", Http.USER_AGENT).build()
        client.newCall(req).execute().use { r ->
            if (r.code == 401) throw ApiException("Token ungültig (401)")
            if (r.code == 403) throw ApiException("Keine Berechtigung (403)")
            if (!r.isSuccessful) throw ApiException("Backup Server meldet HTTP ${r.code}")
            json.parseToJsonElement(r.body.string()).obj()?.get("data")
        }
    }

    suspend fun status(): PbsStatus {
        val stores = parseStores(call("status/datastore-usage"))
        val node = runCatching { parseNode(call("nodes/localhost/status").obj()) }.getOrNull()
        val version = runCatching { call("version").obj().let { v -> listOfNotNull(v.s("version"), v.s("release")).joinToString(".") } }.getOrNull()
        return PbsStatus(version, node, stores)
    }

    suspend fun extra(st: PbsStatus): PbsExtra {
        val missing = mutableListOf<String>()
        suspend fun <T> part(name: String, block: suspend () -> T): T? = runCatching { block() }.getOrElse { missing += name; null }
        val since = System.currentTimeMillis() / 1000 - TASK_DAYS * 86_400
        val groups = mutableListOf<PbsGroup>()
        st.stores.filter { it.mounted && it.error == null }.forEach { d ->
            part("Backups in ${d.name}") {
                val spaces = runCatching { call("admin/datastore/${d.name}/namespace").arr().orEmpty().map { it.obj().s("ns").orEmpty() } }.getOrDefault(emptyList())
                (spaces + "").distinct().forEach { ns ->
                    groups += parseGroups(call("admin/datastore/${d.name}/groups" + if (ns.isEmpty()) "" else "?ns=" + java.net.URLEncoder.encode(ns, "UTF-8")), d.name, ns)
                }
            }
        }
        val tasks = part("Aufgaben") { parseTasks(call("nodes/localhost/tasks?since=$since&limit=500")) }
        val updates = part("Updates") { call("nodes/localhost/apt/update").arr().orEmpty().mapNotNull { it.obj() }.map { PveUpdate(it.s("Package").orEmpty(), it.s("OldVersion"), it.s("Version")) } }
        return PbsExtra(groups.sortedByDescending { it.last }, tasks.orEmpty(), updates, missing, System.currentTimeMillis())
    }

    companion object {
        const val TASK_DAYS = 7L
        /** Task types that count as jobs (consoles, logins and the like do not). */
        val JOBS = setOf("backup", "verificationjob", "verify", "verify_group", "verify_snapshot", "garbage_collection", "syncjob", "sync", "prunejob", "prune", "tape-backup", "tape-backup-job")

        fun parseStores(e: JsonElement?, now: Long = System.currentTimeMillis() / 1000): List<PbsStore> = e.arr().orEmpty().mapNotNull { it.obj() }.map { o ->
            PbsStore(
                o.s("store").orEmpty(), o.l("used") ?: 0, o.l("total") ?: 0, o.s("error")?.takeIf { it.isNotBlank() }, o.s("mount-status") != "notmounted",
                o.l("estimated-full-date")?.takeIf { it > now },
            )
        }.sortedBy { it.name }

        fun parseNode(o: JsonObject?): PbsNode? = o?.let {
            val m = it.o("memory"); val r = it.o("root")
            PbsNode(it.d("cpu") ?: 0.0, m.l("used") ?: 0, m.l("total") ?: 0, it.l("uptime") ?: 0, r.l("used") ?: 0, r.l("total") ?: 0)
        }

        fun parseGroups(e: JsonElement?, store: String, ns: String): List<PbsGroup> = e.arr().orEmpty().mapNotNull { it.obj() }.map { o ->
            PbsGroup(store, ns, o.s("backup-type").orEmpty(), o.s("backup-id").orEmpty(), o.l("last-backup") ?: 0, o.l("backup-count")?.toInt() ?: 0, o.s("comment")?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() })
        }

        fun parseTasks(e: JsonElement?): List<PveTask> = e.arr().orEmpty().mapNotNull { it.obj() }.map { o ->
            PveTask(o.s("node").orEmpty(), o.s("worker_type").orEmpty(), o.s("worker_id").orEmpty(), o.l("starttime") ?: 0, o.l("endtime"), o.s("status"))
        }.sortedByDescending { it.start }

        fun taskName(type: String) = when (type) {
            "backup" -> "Backup"; "verificationjob", "verify", "verify_group", "verify_snapshot" -> "Prüfung"; "garbage_collection" -> "Aufräumen"
            "syncjob", "sync" -> "Abgleich"; "prunejob", "prune" -> "Ausdünnen"; "tape-backup", "tape-backup-job" -> "Band"; "aptupdate" -> "Paketliste"; else -> type
        }
    }
}
