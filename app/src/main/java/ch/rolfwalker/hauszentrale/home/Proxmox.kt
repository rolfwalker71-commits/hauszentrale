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

data class PveStorage(val node: String, val name: String, val used: Long, val total: Long, val shared: Boolean) {
    val percent get() = if (total > 0) used * 100.0 / total else 0.0
}

data class ProxmoxStatus(val nodes: List<PveNode>, val guests: List<PveGuest>, val storages: List<PveStorage>) {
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
            PveStorage(it.s("node").orEmpty(), it.s("storage").orEmpty(), it.l("disk") ?: 0, it.l("maxdisk") ?: 0, it.d("shared") == 1.0)
        }.distinctBy { if (it.shared) it.name else "${it.node}/${it.name}" }
        return ProxmoxStatus(nodes, guests, storages)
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
