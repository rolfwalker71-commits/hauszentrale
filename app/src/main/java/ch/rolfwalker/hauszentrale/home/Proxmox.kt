package ch.rolfwalker.hauszentrale.home

import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class PveNode(val name: String, val online: Boolean, val cpu: Double, val mem: Long, val maxMem: Long)

data class PveGuest(
    val id: String,          // "qemu/101"
    val vmid: Int,
    val type: String,        // qemu | lxc
    val node: String,
    val name: String,
    val status: String,      // running | stopped | paused …
    val cpu: Double,
    val mem: Long,
    val maxMem: Long,
    val uptime: Long,
) {
    val running get() = status == "running"
    val key get() = "$node/$vmid"
    val kind get() = if (type == "lxc") "Container" else "VM"
}

data class PveStorage(val node: String, val name: String, val used: Long, val total: Long, val shared: Boolean, val content: String = "") {
    val percent get() = if (total > 0) used * 100.0 / total else 0.0
}

/** A finished or running task from the task log (times in epoch seconds). */
data class PveTask(val node: String, val type: String, val id: String, val start: Long, val end: Long?, val status: String?) {
    val running get() = end == null
    val ok get() = status == "OK"
    val warnings get() = status?.startsWith("WARNINGS") == true
    val failed get() = !running && !ok && !warnings
}

data class PveUpdate(val pkg: String, val from: String?, val to: String?)
data class PveDisk(val node: String, val dev: String, val model: String?, val health: String?, val wearout: Int?, val size: Long, val type: String?) {
    val healthy get() = health == null || health.equals("PASSED", true) || health.equals("OK", true) || health == "UNKNOWN"
}
data class PveZfs(val node: String, val name: String, val health: String, val used: Long, val total: Long) {
    val healthy get() = health.equals("ONLINE", true)
}
data class PveBackupJob(val id: String, val schedule: String, val enabled: Boolean, val target: String, val all: Boolean, val vmids: Set<Int>)

/**
 * The slower data, read every 10 minutes: backups, updates, disks and the task log.
 * A part the token may not read stays null; [missing] names it.
 */
data class ProxmoxExtra(
    /** vmid → newest backup (epoch seconds). */
    val lastBackup: Map<Int, Long> = emptyMap(),
    val backupTasks: List<PveTask> = emptyList(),
    val jobs: List<PveBackupJob> = emptyList(),
    val failedTasks: List<PveTask> = emptyList(),
    val updates: Map<String, List<PveUpdate>> = emptyMap(),
    val disks: List<PveDisk> = emptyList(),
    val pools: List<PveZfs> = emptyList(),
    val missing: List<String> = emptyList(),
    val at: Long = 0,
) {
    val updateCount get() = updates.values.sumOf { it.size }
    /** vmids that are in at least one enabled backup job. */
    fun inJob(vmid: Int) = jobs.any { it.enabled && (it.all || vmid in it.vmids) }
    val lastBackupTask get() = backupTasks.filter { !it.running }.maxByOrNull { it.start }
    /** Days since the oldest "newest backup" of a guest that has backups at all. */
    fun oldestBackupDays(vmids: List<Int>): Long? =
        vmids.mapNotNull { lastBackup[it] }.minOrNull()?.let { (System.currentTimeMillis() / 1000 - it) / 86_400 }
}

data class ProxmoxStatus(val nodes: List<PveNode>, val guests: List<PveGuest>, val storages: List<PveStorage>, val extra: ProxmoxExtra? = null) {
    val cpu get() = nodes.filter { it.online }.map { it.cpu }.average().takeIf { !it.isNaN() } ?: 0.0
    val memPercent get() = nodes.sumOf { it.maxMem }.let { if (it > 0) nodes.sumOf { n -> n.mem } * 100.0 / it else 0.0 }
    val runningCount get() = guests.count { it.running }
}

enum class PowerAction(val path: String, val label: String, val question: String, val progress: String) {
    START("start", "Starten", "%s starten?", "wird gestartet"),
    SHUTDOWN("shutdown", "Herunterfahren", "%s herunterfahren?", "wird heruntergefahren"),
    REBOOT("reboot", "Neu starten", "%s neu starten?", "wird neu gestartet"),
    STOP("stop", "Hart stoppen", "%s hart stoppen? Das ist wie Stecker ziehen.", "wird gestoppt"),
}

class ApiException(message: String) : Exception(message)

/** Proxmox VE API with an API token (`PVEAPIToken=user@realm!id=secret`). */
object Proxmox {
    val configured get() = Settings.proxmoxUrl.isNotBlank() && Settings.proxmoxTokenId.contains('!') && Secrets.has(Secrets.PROXMOX_TOKEN)

    private fun auth(): String = "PVEAPIToken=${Settings.proxmoxTokenId}=${Secrets.get(Secrets.PROXMOX_TOKEN).orEmpty()}"

    private suspend fun call(path: String, method: String = "GET", form: Map<String, String> = emptyMap(), pin: String? = Settings.proxmoxFingerprint): JsonElement? =
        withContext(Dispatchers.IO) {
            val (client, _) = Http.lan(pin)
            val url = (Settings.proxmoxUrl.trimEnd('/') + "/api2/json/" + path.trimStart('/')).toHttpUrl()
            val body = if (method == "GET") null else FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
            val req = Request.Builder().url(url).header("Authorization", auth()).header("User-Agent", Http.USER_AGENT)
                .method(method, body ?: if (method == "GET") null else "".toRequestBody()).build()
            client.newCall(req).execute().use { r ->
                if (r.code == 401) throw ApiException("Token ungültig (401)")
                if (r.code == 403) throw ApiException("Keine Berechtigung (403)")
                if (!r.isSuccessful) throw ApiException("Proxmox meldet HTTP ${r.code}")
                json.parseToJsonElement(r.body.string()).obj()?.get("data")
            }
        }

    suspend fun status(): ProxmoxStatus {
        val rows = call("cluster/resources").arr().orEmpty().mapNotNull { it.obj() }
        val nodes = rows.filter { it.s("type") == "node" }.map {
            PveNode(it.s("node") ?: it.s("id").orEmpty(), it.s("status") == "online", it.d("cpu") ?: 0.0, it.l("mem") ?: 0, it.l("maxmem") ?: 0)
        }
        val guests = rows.filter { (it.s("type") == "qemu" || it.s("type") == "lxc") && it.b("template") != true }.map {
            PveGuest(
                id = it.s("id").orEmpty(), vmid = it.d("vmid")?.toInt() ?: 0, type = it.s("type").orEmpty(), node = it.s("node").orEmpty(),
                name = it.s("name") ?: "VM ${it.d("vmid")?.toInt()}", status = it.s("status").orEmpty(),
                cpu = it.d("cpu") ?: 0.0, mem = it.l("mem") ?: 0, maxMem = it.l("maxmem") ?: 0, uptime = it.l("uptime") ?: 0,
            )
        }.sortedBy { it.vmid }
        val storages = rows.filter { it.s("type") == "storage" && it.s("status") == "available" }.map {
            PveStorage(it.s("node").orEmpty(), it.s("storage").orEmpty(), it.l("disk") ?: 0, it.l("maxdisk") ?: 0, it.d("shared") == 1.0, it.s("content").orEmpty())
        }.distinctBy { if (it.shared) it.name else "${it.node}/${it.name}" }
        return ProxmoxStatus(nodes, guests, storages)
    }

    /** Backups, updates, disks, failed tasks. Each part fails on its own (e.g. missing rights). */
    suspend fun extra(status: ProxmoxStatus): ProxmoxExtra {
        val missing = mutableListOf<String>()
        suspend fun <T> part(name: String, block: suspend () -> T): T? = runCatching { block() }.getOrElse { missing += name; null }
        val online = status.nodes.filter { it.online }.map { it.name }
        val dayAgo = System.currentTimeMillis() / 1000 - 86_400

        fun task(n: String, o: kotlinx.serialization.json.JsonObject) = PveTask(
            o.s("node") ?: n, o.s("type").orEmpty(), o.s("id").orEmpty(), o.l("starttime") ?: 0, o.l("endtime"), o.s("status"),
        )

        val backupTasks = part("Backup-Aufgaben") {
            online.flatMap { n -> call("nodes/$n/tasks?typefilter=vzdump&limit=15").arr().orEmpty().mapNotNull { it.obj()?.let { o -> task(n, o) } } }
                .sortedByDescending { it.start }
        }
        val failed = part("Aufgabenprotokoll") {
            call("cluster/tasks").arr().orEmpty().mapNotNull { it.obj()?.let { o -> task("", o) } }
                .filter { it.failed && it.start >= dayAgo }.sortedByDescending { it.start }
        }
        val jobs = part("Backup-Jobs") {
            call("cluster/backup").arr().orEmpty().mapNotNull { it.obj() }.map { o ->
                PveBackupJob(
                    o.s("id").orEmpty(), o.s("schedule") ?: o.s("starttime").orEmpty(), o.d("enabled")?.let { it != 0.0 } ?: true,
                    o.s("storage").orEmpty(), o.d("all") == 1.0,
                    o.s("vmid").orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }.toSet(),
                )
            }
        }
        val last = part("Backup-Speicher") {
            val out = mutableMapOf<Int, Long>()
            status.storages.filter { "backup" in it.content }.forEach { st ->
                val node = if (st.shared) online.firstOrNull() ?: st.node else st.node
                runCatching {
                    call("nodes/$node/storage/${st.name}/content?content=backup").arr().orEmpty().mapNotNull { it.obj() }.forEach { o ->
                        val id = o.d("vmid")?.toInt() ?: return@forEach
                        val t = o.l("ctime") ?: return@forEach
                        if (t > (out[id] ?: 0)) out[id] = t
                    }
                }
            }
            out
        }
        val updates = part("Updates") {
            online.associateWith { n ->
                call("nodes/$n/apt/update").arr().orEmpty().mapNotNull { it.obj() }.map { PveUpdate(it.s("Package").orEmpty(), it.s("OldVersion"), it.s("Version")) }
            }
        }
        val disks = part("Disks") {
            online.flatMap { n ->
                call("nodes/$n/disks/list").arr().orEmpty().mapNotNull { it.obj() }.map { o ->
                    PveDisk(n, o.s("devpath").orEmpty(), o.s("model"), o.s("health"), o.s("wearout")?.toIntOrNull(), o.l("size") ?: 0, o.s("type"))
                }
            }
        }
        val pools = part("ZFS") {
            online.flatMap { n ->
                call("nodes/$n/disks/zfs").arr().orEmpty().mapNotNull { it.obj() }.map { o ->
                    val size = o.l("size") ?: 0
                    PveZfs(n, o.s("name").orEmpty(), o.s("health").orEmpty(), o.l("alloc") ?: (size - (o.l("free") ?: 0)), size)
                }
            }
        }
        return ProxmoxExtra(
            last.orEmpty(), backupTasks.orEmpty(), jobs.orEmpty(), failed.orEmpty(), updates.orEmpty(), disks.orEmpty(), pools.orEmpty(),
            missing, System.currentTimeMillis(),
        )
    }

    /** Returns the task id (UPID). */
    suspend fun power(guest: PveGuest, action: PowerAction): String? =
        call("nodes/${guest.node}/${guest.type}/${guest.vmid}/status/${action.path}", "POST")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }

    /** For the settings test: reaches the server without pinning and reports the certificate. */
    suspend fun probe(): Probe = withContext(Dispatchers.IO) {
        val (client, trust) = Http.lan(null, probe = true)
        val url = (Settings.proxmoxUrl.trimEnd('/') + "/api2/json/version").toHttpUrl()
        val req = Request.Builder().url(url).header("Authorization", auth()).build()
        runCatching {
            client.newCall(req).execute().use { r ->
                val version = if (r.isSuccessful) json.parseToJsonElement(r.body.string()).obj().o("data").s("version") else null
                Probe(trust.observed, r.code, version, null)
            }
        }.getOrElse { Probe(trust.observed, 0, null, it.message ?: it.javaClass.simpleName) }
    }

    data class Probe(val fingerprint: String?, val code: Int, val version: String?, val error: String?)
}
