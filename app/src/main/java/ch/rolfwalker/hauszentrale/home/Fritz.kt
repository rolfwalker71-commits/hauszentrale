package ch.rolfwalker.hauszentrale.home

import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

data class NetHost(val name: String, val ip: String, val mac: String, val wifi: Boolean, val active: Boolean)

data class NetStatus(
    val connected: Boolean,
    val status: String,
    val uptime: Long,
    val ipv4: String?,
    val ipv6: String?,
    /** Bytes per second, as the box reports them. */
    val downRate: Long,
    val upRate: Long,
    val totalDown: Long,
    val totalUp: Long,
    val hosts: List<NetHost>,
    val hostsAt: Long,
    val guestWifi: Boolean?,
    val guestSsid: String?,
    val model: String?,
)

/**
 * Fritzbox over UPnP-IGD and TR-064 (port 49000). Status, external IP, throughput and the device list need no login;
 * the guest WLAN (status and switch) needs a Fritzbox user, sent with HTTP digest.
 */
object Fritz {
    private val client = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
    private val authClient by lazy { client.newBuilder().authenticator(DigestAuth()).build() }

    val configured get() = Settings.netEnabled && Settings.fritzUrl.isNotBlank()
    val hasLogin get() = Secrets.has(Secrets.FRITZ_PASSWORD)

    private const val IGD_IP = "urn:schemas-upnp-org:service:WANIPConnection:1"
    private const val IGD_COMMON = "urn:schemas-upnp-org:service:WANCommonInterfaceConfig:1"
    private const val HOSTS = "urn:dslforum-org:service:Hosts:1"
    private const val WLAN3 = "urn:dslforum-org:service:WLANConfiguration:3"

    private var hostCache: List<NetHost> = emptyList()
    private var hostCacheAt = 0L
    private var modelName: String? = null

    class SoapException(msg: String) : Exception(msg)

    private suspend fun soap(path: String, service: String, action: String, args: Map<String, String> = emptyMap(), auth: Boolean = false): Map<String, String> =
        withContext(Dispatchers.IO) {
            val body = buildString {
                append("""<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="$service">""")
                args.forEach { (k, v) -> append("<$k>").append(xmlEscape(v)).append("</$k>") }
                append("</u:$action></s:Body></s:Envelope>")
            }
            val req = Request.Builder().url(Settings.fritzUrl.trimEnd('/') + path)
                .header("SoapAction", "$service#$action")
                .post(body.toRequestBody("text/xml; charset=utf-8".toMediaType()))
                .build()
            (if (auth) authClient else client).newCall(req).execute().use { r ->
                val text = r.body.string()
                if (r.code == 401) throw SoapException("Fritzbox: Anmeldung abgelehnt (Benutzer oder Passwort prüfen)")
                if (!r.isSuccessful) {
                    val desc = Regex("<errorDescription>([^<]*)").find(text)?.groupValues?.get(1)
                    throw SoapException("Fritzbox: ${desc ?: "Fehler ${r.code}"}")
                }
                Regex("<(New[A-Za-z0-9_\\-]+)>([^<]*)</").findAll(text).associate { it.groupValues[1] to xmlUnescape(it.groupValues[2]) }
            }
        }

    suspend fun status(): NetStatus = coroutineScope {
        val st = async { soap("/igdupnp/control/WANIPConn1", IGD_IP, "GetStatusInfo") }
        val ip = async { runCatching { soap("/igdupnp/control/WANIPConn1", IGD_IP, "GetExternalIPAddress")["NewExternalIPAddress"] }.getOrNull() }
        val ip6 = async { runCatching { soap("/igdupnp/control/WANIPConn1", IGD_IP, "X_AVM_DE_GetExternalIPv6Address")["NewExternalIPv6Address"] }.getOrNull() }
        val add = async { soap("/igdupnp/control/WANCommonIFC1", IGD_COMMON, "GetAddonInfos") }
        val guest = async {
            if (!hasLogin) null else runCatching { soap("/upnp/control/wlanconfig3", WLAN3, "GetInfo", auth = true) }.getOrNull()
        }
        val s = st.await(); val a = add.await()
        if (System.currentTimeMillis() - hostCacheAt > 5 * 60_000 || hostCache.isEmpty()) {
            runCatching { hostCache = hosts(); hostCacheAt = System.currentTimeMillis() }
        }
        if (modelName == null) modelName = runCatching { model() }.getOrNull()
        val g = guest.await()
        NetStatus(
            connected = s["NewConnectionStatus"] == "Connected",
            status = s["NewConnectionStatus"] ?: "Unbekannt",
            uptime = s["NewUptime"]?.toLongOrNull() ?: 0,
            ipv4 = ip.await()?.takeIf { it.isNotBlank() && it != "0.0.0.0" },
            ipv6 = ip6.await()?.takeIf { it.isNotBlank() },
            downRate = a["NewByteReceiveRate"]?.toLongOrNull() ?: 0,
            upRate = a["NewByteSendRate"]?.toLongOrNull() ?: 0,
            totalDown = a["NewX_AVM_DE_TotalBytesReceived64"]?.toLongOrNull() ?: a["NewTotalBytesReceived"]?.toLongOrNull() ?: 0,
            totalUp = a["NewX_AVM_DE_TotalBytesSent64"]?.toLongOrNull() ?: a["NewTotalBytesSent"]?.toLongOrNull() ?: 0,
            hosts = hostCache,
            hostsAt = hostCacheAt,
            guestWifi = g?.get("NewEnable")?.let { it == "1" },
            guestSsid = g?.get("NewSSID"),
            model = modelName,
        )
    }

    /** Current WAN rates in bytes/s (down, up): one cheap call, the Fritzbox refreshes them every few seconds. */
    suspend fun rates(): Pair<Long, Long> {
        val a = soap("/igdupnp/control/WANCommonIFC1", IGD_COMMON, "GetAddonInfos")
        return (a["NewByteReceiveRate"]?.toLongOrNull() ?: 0) to (a["NewByteSendRate"]?.toLongOrNull() ?: 0)
    }

    fun invalidateHosts() { hostCacheAt = 0 }

    @Volatile private var apCache: Map<String, String> = emptyMap()
    @Volatile private var apCacheAt = 0L
    /** SSIDs of the Fritzbox (from the fallback), to tell a repeater of the home network from a foreign Wi-Fi. */
    private val homeSsids = java.util.concurrent.CopyOnWriteArraySet<String>()

    /**
     * WLAN access points of the mesh (Fritzbox and repeaters): radio MAC (BSSID, lower case) to device name.
     * From the mesh list (TR-064 X_AVM-DE_GetMeshListPath, needs the Fritzbox login); cached 30 minutes.
     */
    suspend fun accessPoints(): Map<String, String> {
        if (!configured || !hasLogin) return emptyMap()
        if (System.currentTimeMillis() - apCacheAt < (if (apCache.isEmpty()) 6 * 3_600_000L else 30 * 60_000L)) return apCache
        val path = runCatching { soap("/upnp/control/hosts", HOSTS, "X_AVM-DE_GetMeshListPath", auth = true)["NewX_AVM-DE_MeshListPath"] }
            .onFailure { android.util.Log.w("HzFritz", "Mesh-Liste: ${it.message}, nehme die WLAN-Funkzellen der Fritzbox"); apCacheAt = System.currentTimeMillis() }.getOrNull()
        if (path == null) {
            // fallback: the Fritzbox's own radios (WLANConfiguration 1..4, 3/4 = guest) by their BSSID; repeaters stay unnamed
            val out = mutableMapOf<String, String>()
            for (n in 1..4) {
                val info = runCatching { soap("/upnp/control/wlanconfig$n", "urn:dslforum-org:service:WLANConfiguration:$n", "GetInfo", auth = true) }.getOrNull() ?: continue
                val mac = info["NewBSSID"]?.lowercase()?.takeIf { it.length == 17 } ?: continue
                val band = info["NewX_AVM-DE_FrequencyBand"]?.let { if (it.startsWith("6")) "6 GHz" else if (it.startsWith("5")) "5 GHz" else "2,4 GHz" }
                out[mac] = (if (n >= 3) "Fritzbox (Gäste)" else "Fritzbox") + (band?.let { "|$it" } ?: "")
                info["NewSSID"]?.takeIf { it.isNotBlank() }?.let { homeSsids += it }
            }
            android.util.Log.i("HzFritz", "WLAN-Funkzellen der Fritzbox: ${out.size}")
            apCache = out; apCacheAt = System.currentTimeMillis()
            return out
        }
        val text = withContext(Dispatchers.IO) {
            val url = Settings.fritzUrl.trimEnd('/') + (if (path.startsWith("/")) path else "/$path")
            authClient.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) throw SoapException("Fritzbox: Mesh-Liste ${r.code}"); r.body.string()
            }
        }
        val root = kotlinx.serialization.json.Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject
        fun kotlinx.serialization.json.JsonElement?.str() = (this as? kotlinx.serialization.json.JsonPrimitive)?.content
        val out = mutableMapOf<String, String>()
        (root["nodes"] as? kotlinx.serialization.json.JsonArray).orEmpty().forEach { n ->
            val node = n as? kotlinx.serialization.json.JsonObject ?: return@forEach
            val name = node["device_name"].str()?.takeIf { it.isNotBlank() } ?: return@forEach
            (node["node_interfaces"] as? kotlinx.serialization.json.JsonArray).orEmpty().forEach { i ->
                val itf = i as? kotlinx.serialization.json.JsonObject ?: return@forEach
                val type = itf["type"].str().orEmpty(); val opmode = itf["opmode"].str().orEmpty(); val iname = itf["name"].str().orEmpty()
                val mac = itf["mac_address"].str()?.lowercase()?.takeIf { it.length == 17 } ?: return@forEach
                if (type.equals("WLAN", true) && (opmode.equals("AP", true) || iname.startsWith("AP", true))) {
                    val band = when { iname.contains("6G", true) -> "6 GHz"; iname.contains("5G", true) -> "5 GHz"; iname.contains("2G", true) -> "2,4 GHz"; else -> null }
                    out[mac] = name + (band?.let { "|$it" } ?: "")
                }
            }
        }
        android.util.Log.i("HzFritz", "Mesh: ${out.size} WLAN-Zugangspunkte an ${out.values.map { it.substringBefore('|') }.distinct().size} Geräten")
        apCache = out; apCacheAt = System.currentTimeMillis()
        return out
    }

    /** Name of the access point for a BSSID: exact, else the radio whose MAC differs only in one byte (extra SSIDs). */
    fun accessPointName(aps: Map<String, String>, bssid: String?, ssid: String? = null): String? {
        val b = bssid?.lowercase()?.takeIf { it.length == 17 } ?: return null
        aps[b]?.let { return it.substringBefore('|') }
        val parts = b.split(':')
        aps.entries.firstOrNull { (k, _) -> k.split(':').zip(parts).count { (x, y) -> x != y } == 1 }?.let { return it.value.substringBefore('|') }
        // only the Fritzbox's own radios known (no mesh list): another BSSID in the home network is a repeater
        return if (aps.isNotEmpty() && aps.values.all { it.startsWith("Fritzbox") } && ssid != null && ssid in homeSsids) "Repeater" else null
    }

    private suspend fun model(): String? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(Settings.fritzUrl.trimEnd('/') + "/igddesc.xml").build()
        client.newCall(req).execute().use { r -> Regex("<modelName>([^<]*)").find(r.body.string())?.groupValues?.get(1) }
    }

    /** All known devices; entry by entry (works without login), eight at a time. */
    private suspend fun hosts(): List<NetHost> = coroutineScope {
        val n = soap("/upnp/control/hosts", HOSTS, "GetHostNumberOfEntries")["NewHostNumberOfEntries"]?.toIntOrNull() ?: 0
        val gate = Semaphore(8)
        (0 until n).map { i ->
            async {
                gate.withPermit {
                    runCatching { soap("/upnp/control/hosts", HOSTS, "GetGenericHostEntry", mapOf("NewIndex" to "$i")) }.getOrNull()
                }
            }
        }.awaitAll().filterNotNull().map {
            NetHost(
                name = it["NewHostName"].orEmpty().ifBlank { it["NewMACAddress"].orEmpty() },
                ip = it["NewIPAddress"].orEmpty(),
                mac = it["NewMACAddress"].orEmpty(),
                wifi = it["NewInterfaceType"].equals("802.11", true),
                active = it["NewActive"] == "1",
            )
        }.sortedWith(compareByDescending<NetHost> { it.active }.thenBy { it.name.lowercase() })
    }

    /** Guest WLAN name, passphrase (null = open network) and whether it is on; needs the Fritzbox login. */
    suspend fun guestCredentials(): Triple<String, String?, Boolean> {
        val info = soap("/upnp/control/wlanconfig3", WLAN3, "GetInfo", auth = true)
        val keys = runCatching { soap("/upnp/control/wlanconfig3", WLAN3, "GetSecurityKeys", auth = true) }.getOrNull()
        val open = info["NewBeaconType"] == "None"
        return Triple(info["NewSSID"].orEmpty(), if (open) null else keys?.get("NewKeyPassphrase")?.takeIf { it.isNotEmpty() }, info["NewEnable"] == "1")
    }

    suspend fun setGuestWifi(on: Boolean) {
        soap("/upnp/control/wlanconfig3", WLAN3, "SetEnable", mapOf("NewEnable" to if (on) "1" else "0"), auth = true)
    }

    /** Connection test for the settings: status without login, guest WLAN with login when a password is stored. */
    suspend fun test(): String {
        val s = status()
        val parts = mutableListOf("Verbunden", modelName ?: "Fritzbox", if (s.connected) "Internet online" else "Internet: ${s.status}", "${s.hosts.count { it.active }} Geräte aktiv")
        if (hasLogin) parts += if (s.guestWifi != null) "Anmeldung ok" else "Anmeldung fehlgeschlagen"
        return parts.joinToString(" · ")
    }

    private fun xmlEscape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    private fun xmlUnescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    /** HTTP digest (RFC 2617, qop=auth, MD5) as the Fritzbox's TR-064 wants it. */
    private class DigestAuth : Authenticator {
        private val rnd = SecureRandom()
        override fun authenticate(route: Route?, response: Response): Request? {
            if (response.request.header("Authorization") != null) return null // credentials rejected
            val h = response.headers("WWW-Authenticate").firstOrNull { it.startsWith("Digest", true) } ?: return null
            val p = Regex("(\\w+)=\"?([^\",]*)\"?").findAll(h.substringAfter(' ')).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            val user = Settings.fritzUser
            val pw = Secrets.get(Secrets.FRITZ_PASSWORD) ?: return null
            val realm = p["realm"].orEmpty(); val nonce = p["nonce"].orEmpty()
            val uri = response.request.url.encodedPath
            val cnonce = ByteArray(8).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val nc = "00000001"
            val ha1 = md5("$user:$realm:$pw")
            val ha2 = md5("${response.request.method}:$uri")
            val qop = p["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
            val resp = if (qop != null) md5("$ha1:$nonce:$nc:$cnonce:$qop:$ha2") else md5("$ha1:$nonce:$ha2")
            val value = buildString {
                append("Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$resp\"")
                if (qop != null) append(", qop=$qop, nc=$nc, cnonce=\"$cnonce\"")
                p["opaque"]?.let { append(", opaque=\"$it\"") }
                append(", algorithm=MD5")
            }
            return response.request.newBuilder().header("Authorization", value).build()
        }
        private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
