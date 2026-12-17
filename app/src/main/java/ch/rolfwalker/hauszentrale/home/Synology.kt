package ch.rolfwalker.hauszentrale.home

import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

data class SynVolume(val name: String, val status: String, val used: Long, val total: Long) {
    val percent get() = if (total > 0) used * 100.0 / total else 0.0
    val healthy get() = status.equals("normal", true)
}

data class SynDisk(val name: String, val status: String, val temp: Int?) {
    val healthy get() = status.equals("normal", true) || status.isBlank()
}

data class SynContainer(val name: String, val running: Boolean, val status: String)

data class SynBackup(val name: String, val result: String, val time: String?, val next: String? = null, val error: String? = null) {
    /** "2025/10/12 04:23:04" → date and time. */
    val at: java.time.LocalDateTime? get() = parseSyn(time)
    val nextAt: java.time.LocalDateTime? get() = parseSyn(next)
    val ageDays: Long? get() = at?.let { java.time.Duration.between(it, java.time.LocalDateTime.now()).toDays() }
    val stale get() = (ageDays ?: 0) >= 7
    /** done/success are fine; failed/partial/error are a warning; running and unknown are neutral. */
    val failed get() = result.contains("fail", true) || result.contains("error", true) || result.contains("partial", true)
    val ok get() = result.equals("done", true) || result.contains("success", true)
}

data class SynologyStatus(
    val model: String?,
    val dsm: String?,
    val volumes: List<SynVolume>,
    val disks: List<SynDisk>,
    val backups: List<SynBackup>,
    /** Some parts need admin rights; what could not be read is listed here. */
    val missing: List<String>,
    val cpu: Int? = null,
    val mem: Int? = null,
    val memTotal: Long? = null,
    /** Bytes per second over all interfaces. */
    val rx: Long? = null,
    val tx: Long? = null,
    val sysTemp: Int? = null,
    val tempWarn: Boolean = false,
    val uptime: String? = null,
    /** New DSM version, if one is offered. */
    val dsmUpdate: String? = null,
    val containers: List<SynContainer>? = null,
)

/** Synology DSM Web API (entry.cgi) with a session id. */
object Synology {
    val configured get() = Settings.synologyUrl.isNotBlank() && Settings.synologyUser.isNotBlank() && Secrets.has(Secrets.SYNOLOGY_PASSWORD)

    @Volatile private var sid: String? = null

    private fun base() = Settings.synologyUrl.trimEnd('/') + "/webapi/entry.cgi"

    private suspend fun request(params: Map<String, String>, withSid: Boolean = true): JsonObject = withContext(Dispatchers.IO) {
        val (client, _) = Http.lan(Settings.synologyFingerprint)
        val form = FormBody.Builder().apply {
            params.forEach { (k, v) -> add(k, v) }
            if (withSid) sid?.let { add("_sid", it) }
        }.build()
        val req = Request.Builder().url(base().toHttpUrl()).post(form).header("User-Agent", Http.USER_AGENT).build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw ApiException("Synology meldet HTTP ${r.code}")
            json.parseToJsonElement(r.body.string()).obj() ?: throw ApiException("Unerwartete Antwort")
        }
    }

    private suspend fun login() {
        val o = request(
            mapOf(
                "api" to "SYNO.API.Auth", "version" to "6", "method" to "login",
                "account" to Settings.synologyUser, "passwd" to Secrets.get(Secrets.SYNOLOGY_PASSWORD).orEmpty(),
                "session" to "Hauszentrale", "format" to "sid",
            ),
            withSid = false,
        )
        if (o.b("success") != true) {
            val code = o.o("error").d("code")?.toInt()
            throw ApiException(
                when (code) {
                    400 -> "Benutzer oder Passwort falsch"
                    401 -> "Konto deaktiviert"
                    402 -> "Keine Berechtigung"
                    403, 404, 406 -> "Zwei-Faktor-Anmeldung ist für diesen Benutzer aktiv"
                    407 -> "Adresse ist in DSM gesperrt (zu viele Fehlversuche)"
                    else -> "Anmeldung fehlgeschlagen (Code $code)"
                }
            )
        }
        sid = o.o("data").s("sid")
    }

    /** Calls an API; logs in first and once more when the session has expired (119). Null if DSM refuses it (e.g. no admin). */
    private suspend fun api(api: String, version: Int, method: String, extra: Map<String, String> = emptyMap()): JsonObject? {
        if (sid == null) login()
        repeat(2) { attempt ->
            val o = request(mapOf("api" to api, "version" to version.toString(), "method" to method) + extra)
            if (o.b("success") == true) return o.o("data") ?: JsonObject(emptyMap())
            val code = o.o("error").d("code")?.toInt()
            if ((code == 119 || code == 106 || code == 107) && attempt == 0) { sid = null; login() } else return null
        }
        return null
    }

    suspend fun status(): SynologyStatus {
        val missing = mutableListOf<String>()
        val sys = runCatching { api("SYNO.Core.System", 1, "info") }.getOrNull()
        val storage = api("SYNO.Storage.CGI.Storage", 1, "load_info")
        if (storage == null) missing += "Speicher (braucht Administratorrechte)"
        val volumes = storage.a("volumes").orEmpty().mapNotNull { it.obj() }.map { v ->
            val size = v.o("size")
            SynVolume(
                name = v.s("display_name") ?: v.s("vol_path")?.removePrefix("/")?.replace("volume", "Volume ") ?: v.s("id").orEmpty(),
                status = v.s("status").orEmpty(),
                used = size.s("used")?.toLongOrNull() ?: size.l("used") ?: 0,
                total = size.s("total")?.toLongOrNull() ?: size.l("total") ?: 0,
            )
        }
        val disks = storage.a("disks").orEmpty().mapNotNull { it.obj() }.map { d ->
            SynDisk(d.s("longName") ?: d.s("name") ?: d.s("id").orEmpty(), d.s("overview_status") ?: d.s("status").orEmpty(), d.d("temp")?.toInt())
        }
        val backups = runCatching { backups() }.getOrElse { missing += "Hyper Backup"; emptyList() }
        val util = runCatching { api("SYNO.Core.System.Utilization", 1, "get") }.getOrNull()
        val cpu = util.o("cpu")?.let { c -> listOf("user_load", "system_load", "other_load").sumOf { c.d(it) ?: 0.0 }.toInt() }
        val mem = util.o("memory")
        val net = util.a("network").orEmpty().mapNotNull { it.obj() }.firstOrNull { it.s("device") == "total" }
        val upgrade = runCatching { api("SYNO.Core.Upgrade.Server", 1, "check") }.getOrNull()
        val dsmUpdate = upgrade.o("update")?.takeIf { it.b("available") == true }?.let { u -> u.s("version") ?: "neue Version" }
        val containers = runCatching {
            api("SYNO.Docker.Container", 1, "list", mapOf("limit" to "-1", "offset" to "0", "type" to "all"))
        }.getOrNull()?.a("containers")?.mapNotNull { it.obj() }?.map { c ->
            val st = c.s("status").orEmpty()
            SynContainer(c.s("name").orEmpty().trimStart('/'), st.equals("running", true), st)
        }?.sortedWith(compareBy({ it.running }, { it.name }))
        return SynologyStatus(
            sys.s("model"), sys.s("firmware_ver"), volumes, disks, backups, missing,
            cpu = cpu, mem = mem.d("real_usage")?.toInt(), memTotal = mem.l("memory_size")?.let { it * 1024 },
            rx = net.l("rx"), tx = net.l("tx"),
            sysTemp = sys.d("sys_temp")?.toInt(), tempWarn = sys.b("temperature_warn") == true || sys.b("sys_tempwarn") == true,
            uptime = sys.s("up_time"), dsmUpdate = dsmUpdate, containers = containers,
        )
    }

    private suspend fun backups(): List<SynBackup> {
        val list = api("SYNO.Backup.Task", 1, "list") ?: throw ApiException("no access")
        return list.a("task_list").orEmpty().mapNotNull { it.obj() }.map { t ->
            val id = t.d("task_id")?.toInt()
            val st = id?.let { runCatching { api("SYNO.Backup.Task", 1, "status", mapOf("task_id" to it.toString(), "blOnline" to "false", "additional" to "[\"last_bkp_time\",\"next_bkp_time\",\"last_bkp_result\",\"is_modified\",\"last_bkp_progress\"]")) }.getOrNull() }
            val result = st.s("last_bkp_result") ?: st.s("state") ?: st.s("status") ?: t.s("state").orEmpty()
            val time = st.s("last_bkp_end_time") ?: st.s("last_bkp_time")
            SynBackup(t.s("name") ?: "Aufgabe $id", result, time, st.s("next_bkp_time"), st.s("last_bkp_error")?.takeIf { it.isNotBlank() && it != "none" }?.let(::backupErrorDe))
        }
    }

    fun logout() { sid = null }

    suspend fun probe(): Proxmox.Probe = withContext(Dispatchers.IO) {
        val (client, trust) = Http.lan(null, probe = true)
        val req = Request.Builder().url((Settings.synologyUrl.trimEnd('/') + "/webapi/query.cgi?api=SYNO.API.Info&version=1&method=query&query=SYNO.API.Auth").toHttpUrl()).build()
        runCatching { client.newCall(req).execute().use { r -> Proxmox.Probe(trust.observed, r.code, null, null) } }
            .getOrElse { Proxmox.Probe(trust.observed, 0, null, it.message ?: it.javaClass.simpleName) }
    }
}

internal fun parseSyn(s: String?): java.time.LocalDateTime? = s?.let {
    runCatching { java.time.LocalDateTime.parse(it.trim(), java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm[:ss]")) }.getOrNull()
}

private fun backupErrorDe(e: String): String = when {
    "source_not_available" in e -> "Ein gesicherter Ordner oder eine gesicherte App ist nicht mehr vorhanden ($e)"
    "target" in e && ("offline" in e || "not_available" in e || "unavailable" in e) -> "Sicherungsziel nicht erreichbar ($e)"
    "space" in e || "quota" in e -> "Kein Platz auf dem Sicherungsziel ($e)"
    "auth" in e || "permission" in e -> "Anmeldung oder Rechte am Ziel fehlen ($e)"
    else -> e
}
