package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.security.KeyFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

enum class RobotState(val label: String) {
    CLEANING("Putzt"), PAUSED("Pausiert"), RETURNING("Fährt zur Station"), CHARGING("Lädt"), DOCKED("In der Station"),
    STANDBY("Bereit"), SLEEP("Schläft"), FAULT("Störung"), MAPPING("Erstellt Karte"), REMOTE("Fernsteuerung"), WASHING("Wäscht Mopp"), UNKNOWN("Unbekannt"),
}

data class RobotStatus(
    val name: String,
    val model: String,
    val state: RobotState,
    val battery: Int?,
    val errors: List<Int>,
    val station: String?,
    val dustCollecting: Boolean,
    /** Wear parts, in the order the Eufy app lists them. */
    val parts: List<RobotPart> = emptyList(),
    /** Last (or current) run: seconds and m². */
    val lastDuration: Int? = null,
    val lastArea: Int? = null,
    val totalArea: Int? = null,
    val totalHours: Int? = null,
    val totalCount: Int? = null,
    /** Station tanks: 0 empty … 4 high; clean water also as percent. */
    val cleanWater: Int? = null,
    val cleanLevel: Int? = null,
    val dirtyLevel: Int? = null,
    val speed: Int? = null,
    val rooms: List<RobotRoom> = emptyList(),
    val mapId: Int? = null,
    /** DPS keys in the snapshot, for diagnosis. */
    val keys: List<String> = emptyList(),
)

/** A wear part: hours used out of its life (from the Eufy app's table for the X series). */
data class RobotPart(val name: String, val used: Int, val life: Int) {
    val remainingPercent get() = ((1 - used.toDouble() / life) * 100).coerceIn(0.0, 100.0)
    val remainingHours get() = (life - used).coerceAtLeast(0)
}

data class RobotRoom(val id: Int, val name: String)

val ROBOT_SPEEDS = listOf("Leise", "Standard", "Turbo", "Max")

enum class RobotCommand(val label: String) { START("Putzen"), PAUSE("Pause"), RESUME("Fortsetzen"), STOP("Stoppen"), HOME("Zur Station"), DUST("Absaugen"), SPEED("Saugstärke"), ROOMS("Räume putzen") }

/**
 * Eufy Clean cloud (unofficial, as the Eufy app uses it). Status comes from the AIOT device list (HTTP, its "dps" snapshot);
 * commands go over MQTT (AWS IoT, client certificate from the cloud) to the robot.
 */
object Eufy {
    private const val HOME_API = "https://home-api.eufylife.com"
    private const val API = "https://api.eufylife.com"
    private const val AIOT = "https://aiot-clean-api-pr.eufylife.com"
    private const val UA = "EufyHome-Android-3.1.3-753"
    private const val EXPIRED = "Eufy-Sitzung abgelaufen"
    private val JSON = "application/json; charset=UTF-8".toMediaType()

    // Public app identifiers of the Eufy apps (same values as in the community libraries), not user secrets.
    private val logins = listOf(
        Triple("$HOME_API/v1/user/v2/email/login", "eufy-app" to "8FHf22gaTKu7MZXqz5zytw", "Health"),
        Triple("$HOME_API/v1/user/email/login", "eufyhome-app" to "GQCpr9dSp3uQpsOMgJ4xQ", "Home"),
    )

    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    private data class Session(val accessToken: String, val userCenterToken: String, val gtoken: String)
    private data class Mqtt(val userId: String, val appName: String, val thing: String, val cert: String, val key: String, val endpoint: String)

    private var session: Session? = null
    private var mqtt: Mqtt? = null
    private var device: JsonObject? = null
    private lateinit var udid: String

    fun init(ctx: Context) {
        val p = ctx.getSharedPreferences("eufy", Context.MODE_PRIVATE)
        udid = p.getString("openudid", null) ?: UUID.randomUUID().toString().replace("-", "").take(16).also { p.edit().putString("openudid", it).apply() }
    }

    val configured get() = Settings.eufyEmail.isNotBlank() && Secrets.has(Secrets.EUFY_PASSWORD)

    class EufyException(msg: String) : Exception(msg)

    fun forget() { session = null; mqtt = null; device = null }

    private fun post(url: String, body: JsonObject, headers: Map<String, String>): Pair<Int, JsonObject?> {
        val b = Request.Builder().url(url).post(body.toString().toRequestBody(JSON))
        headers.forEach { (k, v) -> b.header(k, v) }
        client.newCall(b.build()).execute().use { r -> return r.code to runCatching { json.parseToJsonElement(r.body.string()).obj() }.getOrNull() }
    }

    private fun get(url: String, headers: Map<String, String>): Pair<Int, JsonObject?> {
        val b = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> b.header(k, v) }
        client.newCall(b.build()).execute().use { r -> return r.code to runCatching { json.parseToJsonElement(r.body.string()).obj() }.getOrNull() }
    }

    private fun aiotHeaders(s: Session) = mapOf(
        "user-agent" to UA, "openudid" to udid, "os-version" to "Android", "model-type" to "PHONE", "app-name" to "eufy_home",
        "x-auth-token" to s.userCenterToken, "gtoken" to s.gtoken,
    )

    private fun login(): Session {
        session?.let { return it }
        val email = Settings.eufyEmail
        val pw = Secrets.get(Secrets.EUFY_PASSWORD) ?: throw EufyException("Kein Eufy-Passwort gespeichert")
        var lastMsg: String? = null
        for ((url, idSecret, category) in logins) {
            val (code, body) = post(url, buildJsonObject {
                put("email", email); put("password", pw); put("client_id", idSecret.first); put("client_secret", idSecret.second)
            }, mapOf("category" to category, "Accept" to "*/*", "openudid" to udid, "clientType" to "1", "User-Agent" to UA))
            val token = body.s("access_token")
            if (code != 200 || token == null) { lastMsg = body.s("msg") ?: body.s("message") ?: lastMsg; continue }
            val (c2, info) = get("$API/v1/user/user_center_info", mapOf(
                "user-agent" to UA, "category" to "Home", "token" to token, "openudid" to udid, "clienttype" to "2",
            ))
            val ucId = info.s("user_center_id"); val ucToken = info.s("user_center_token")
            if (c2 != 200 || ucId == null || ucToken == null) continue
            val md5 = MessageDigest.getInstance("MD5").digest(ucId.toByteArray()).joinToString("") { "%02x".format(it) }
            return Session(token, ucToken, md5).also { session = it }
        }
        throw EufyException("Eufy-Anmeldung fehlgeschlagen" + (lastMsg?.let { ": $it" } ?: " (E-Mail oder Passwort prüfen)"))
    }

    /** The first robot vacuum on the account. */
    private fun robot(s: Session): JsonObject {
        val (code, body) = post("$AIOT/app/devicerelation/get_device_list", buildJsonObject { put("attribute", 3) }, aiotHeaders(s))
        if (code == 401 || code == 403) { session = null; throw EufyException(EXPIRED) }
        val devices = body.o("data").a("devices")?.mapNotNull { it.obj().o("device") }.orEmpty()
        val d = devices.firstOrNull { it.s("device_model").orEmpty().startsWith("T2") } ?: devices.firstOrNull()
            ?: throw EufyException("Kein Roboter im Eufy-Konto gefunden")
        device = d
        return d
    }

    suspend fun status(): RobotStatus = withContext(Dispatchers.IO) {
        // an expired session clears itself in robot(); log in once more then, but never retry a failed login
        val d = try { robot(login()) } catch (e: EufyException) { if (e.message == EXPIRED) robot(login()) else throw e }
        parse(d)
    }

    private fun parse(d: JsonObject): RobotStatus = parseDps(d).also {
        android.util.Log.d("Eufy", "dps=${it.keys} parts=${it.parts} last=${it.lastDuration}s/${it.lastArea}m² tanks=${it.cleanWater}/${it.cleanLevel}/${it.dirtyLevel} speed=${it.speed}")
    }

    private fun parseDps(d: JsonObject): RobotStatus {
        val dps = d.o("dps")
        fun dpsStr(k: String) = (dps?.get(k) as? JsonPrimitive)?.content
        // 153: WorkStatus
        var state = RobotState.UNKNOWN
        dpsStr("153")?.let { ProtoReader.fromDps(it) }?.fields()?.let { w ->
            val st = w.int(2) ?: 0
            val charging = w.msg(3)
            val cleaningPaused = w.msg(6)?.int(1) == 1L
            val goHome = w.msg(8)
            val goWash = w.msg(7)
            state = when (st) {
                0L -> if (charging != null) RobotState.DOCKED else if (w.msg(6) != null || goHome != null) RobotState.PAUSED else RobotState.STANDBY
                1L -> RobotState.SLEEP
                2L -> RobotState.FAULT
                3L -> if (charging?.int(1) == 1L) RobotState.DOCKED else RobotState.CHARGING
                4L -> RobotState.MAPPING
                5L -> when { goWash != null -> RobotState.WASHING; cleaningPaused -> RobotState.PAUSED; else -> RobotState.CLEANING }
                6L -> RobotState.REMOTE
                7L -> if (goHome?.int(1) == 1L) RobotState.PAUSED else RobotState.RETURNING
                else -> RobotState.UNKNOWN
            }
        }
        val battery = dpsStr("163")?.toIntOrNull()
        // 177: ErrorCode, field 2 = current errors (packed or not)
        val errors = dpsStr("177")?.let { ProtoReader.fromDps(it) }?.fields()?.get(2)?.flatMap { v ->
            when (v) { is Long -> listOf(v); is ProtoReader -> v.packed(); else -> emptyList() }
        }?.map { it.toInt() }?.filter { it != 0 }.orEmpty()
        // 173: StationResponse → status (2): state (2), collecting_dust (3)
        val st = dpsStr("173")?.let { ProtoReader.fromDps(it) }?.fields()?.msg(2)
        val station = st?.let {
            when (it.int(2)) { 1L -> "Wäscht Mopp"; 2L -> "Trocknet Mopp"; 3L -> "Entkalkt"; else -> null }
        }
        // 168: ConsumableResponse → runtime (1): hours per part
        val parts = dpsStr("168")?.let { ProtoReader.fromDps(it) }?.fields()?.msg(1)?.let { r ->
            listOf(
                Triple(2, "Hauptbürste", 360), Triple(1, "Seitenbürste", 180), Triple(3, "Filter", 360),
                Triple(6, "Mopp", 180), Triple(5, "Sensoren reinigen", 60), Triple(4, "Reinigungswanne", 30),
            ).mapNotNull { (f, name, life) -> r.msg(f)?.let { RobotPart(name, (it.int(1) ?: 0).toInt(), life) } }
        }.orEmpty()
        // 167: CleanStatistics → single (1), user_total (3) or total (2)
        val stats = dpsStr("167")?.let { ProtoReader.fromDps(it) }?.fields()
        val single = stats?.msg(1)
        val total = stats?.msg(3) ?: stats?.msg(2)
        // 173: clean_level (3), dirty_level (4), clean_water (5) = Numerical { value = 1 }
        val stf = dpsStr("173")?.let { ProtoReader.fromDps(it) }?.fields()
        // 165: UniversalDataResponse → cur_map_room (1): map_id (1), data (2) { id (1), name (2) }
        val roomTable = dpsStr("165")?.let { ProtoReader.fromDps(it) }?.fields()?.msg(1)
        val rooms = roomTable?.get(2).orEmpty().mapNotNull { (it as? ProtoReader)?.fields() }.mapNotNull { r ->
            val id = r.int(1)?.toInt() ?: return@mapNotNull null
            val name = (r[2]?.firstOrNull() as? ProtoReader)?.bytes()?.toString(Charsets.UTF_8)?.trim().orEmpty()
            RobotRoom(id, name.ifBlank { "Raum $id" })
        }
        return RobotStatus(
            rooms = rooms, mapId = roomTable?.int(1)?.toInt(),
            parts = parts,
            lastDuration = single?.int(1)?.toInt(), lastArea = single?.int(2)?.toInt()?.takeIf { it > 0 },
            totalArea = total?.int(2)?.toInt(), totalHours = total?.int(1)?.let { (it / 3600).toInt() }, totalCount = total?.int(3)?.toInt(),
            cleanWater = stf?.msg(5)?.int(1)?.toInt(), cleanLevel = stf?.int(3)?.toInt()?.takeIf { stf.containsKey(3) },
            dirtyLevel = stf?.int(4)?.toInt()?.takeIf { stf.containsKey(4) },
            speed = dpsStr("158")?.toIntOrNull(),
            keys = dps?.keys?.sorted().orEmpty(),
            name = d.s("alias_name") ?: d.s("device_name") ?: "Wischroboter",
            model = d.s("device_model").orEmpty(),
            state = state, battery = battery, errors = errors, station = station,
            dustCollecting = st?.int(3) == 1L,
        )
    }

    suspend fun send(cmd: RobotCommand, arg: Int = 0, rooms: List<Int> = emptyList(), mapId: Int = 0) = withContext(Dispatchers.IO) {
        val s = login()
        val d = device ?: robot(s)
        val m = mqtt ?: mqttInfo(s)
        fun s(v: String) = JsonPrimitive(v)
        val payload: Pair<String, JsonPrimitive> = when (cmd) {
            RobotCommand.START -> "152" to s(ProtoWriter().varint(1, 0).msg(3, ProtoWriter().varint(1, 1)).dps())
            RobotCommand.PAUSE -> "152" to s(ProtoWriter().varint(1, 13).dps())
            RobotCommand.RESUME -> "152" to s(ProtoWriter().varint(1, 14).dps())
            RobotCommand.STOP -> "152" to s(ProtoWriter().varint(1, 12).dps())
            RobotCommand.HOME -> "152" to s(ProtoWriter().varint(1, 6).dps())
            RobotCommand.DUST -> "173" to s(ProtoWriter().msg(2, ProtoWriter().bool(3, true)).dps())
            RobotCommand.SPEED -> "158" to JsonPrimitive(arg.coerceIn(0, ROBOT_SPEEDS.lastIndex))
            RobotCommand.ROOMS -> {
                require(rooms.isNotEmpty()) { "Keine Räume gewählt" }
                val sel = ProtoWriter()
                rooms.forEachIndexed { i, id -> sel.msg(1, ProtoWriter().varint(1, id.toLong()).varint(2, (i + 1).toLong())) }
                sel.varint(2, 1).varint(3, mapId.toLong())
                "152" to s(ProtoWriter().varint(1, 1).msg(4, sel).dps())
            }
        }
        publish(m, d.s("device_model").orEmpty(), d.s("device_sn").orEmpty(), payload)
    }

    private fun mqttInfo(s: Session): Mqtt {
        val (_, body) = post("$AIOT/app/devicemanage/get_user_mqtt_info", buildJsonObject { }, aiotHeaders(s) + ("content-type" to "application/json"))
        val d = body.o("data") ?: throw EufyException("Keine MQTT-Zugangsdaten von Eufy")
        return Mqtt(
            d.s("user_id").orEmpty(), d.s("app_name").orEmpty(), d.s("thing_name").orEmpty(),
            d.s("certificate_pem").orEmpty(), d.s("private_key").orEmpty(), d.s("endpoint_addr").orEmpty(),
        ).also { mqtt = it }
    }

    private fun publish(m: Mqtt, model: String, sn: String, dps: Pair<String, JsonPrimitive>) {
        val now = System.currentTimeMillis()
        val clientId = "android-${m.appName}-eufy_android_${udid}_${m.userId}-$now"
        val inner = buildJsonObject {
            put("account_id", m.userId)
            put("data", buildJsonObject { put(dps.first, dps.second) })
            put("device_sn", sn); put("protocol", 2); put("t", now)
        }.toString()
        val outer = buildJsonObject {
            put("head", buildJsonObject {
                put("client_id", clientId); put("cmd", 65537); put("cmd_status", 2); put("msg_seq", 1); put("seed", "")
                put("sess_id", clientId); put("sign_code", 0); put("timestamp", now); put("version", "1.0.0.1")
            })
            put("payload", inner)
        }.toString()
        val c = MqttClient("ssl://${m.endpoint}:8883", clientId, MemoryPersistence())
        val opts = MqttConnectOptions().apply {
            userName = m.thing
            socketFactory = sslContext(m.cert, m.key).socketFactory
            connectionTimeout = 15
            isCleanSession = true
        }
        try {
            c.connect(opts)
            c.publish("cmd/eufy_home/$model/$sn/req", MqttMessage(outer.toByteArray()).apply { qos = 1 })
        } catch (e: Exception) {
            mqtt = null
            throw EufyException("Befehl nicht gesendet: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { if (c.isConnected) c.disconnect(2000) }
            runCatching { c.close() }
        }
    }

    /** Subscribes to the robot's biz/ topic (map stream) and calls [onFrame] for each message until [until] is true. */
    fun listenBiz(until: () -> Boolean, onFrame: (ByteArray) -> Unit) {
        val s = login()
        val d = device ?: robot(s)
        val m = mqtt ?: mqttInfo(s)
        val model = d.s("device_model").orEmpty(); val sn = d.s("device_sn").orEmpty()
        val clientId = "android-${m.appName}-eufy_android_${udid}_${m.userId}-${System.currentTimeMillis()}"
        val c = MqttClient("ssl://${m.endpoint}:8883", clientId, MemoryPersistence())
        val opts = MqttConnectOptions().apply {
            userName = m.thing; socketFactory = sslContext(m.cert, m.key).socketFactory
            connectionTimeout = 15; keepAliveInterval = 60; isCleanSession = true
        }
        try {
            c.connect(opts)
            c.subscribe("biz/eufy_home/$model/$sn/res", 0) { _, msg -> onFrame(msg.payload) }
            while (!until() && c.isConnected) Thread.sleep(1000)
            if (!c.isConnected) throw EufyException("MQTT getrennt")
        } catch (e: Exception) {
            mqtt = null
            throw e
        } finally {
            runCatching { if (c.isConnected) c.disconnect(2000) }
            runCatching { c.close() }
        }
    }

    private fun sslContext(certPem: String, keyPem: String): SSLContext {
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(certPem.byteInputStream()) as X509Certificate
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null); setKeyEntry("eufy", privateKey(keyPem), CharArray(0), arrayOf(cert)) }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, CharArray(0)) }
        return SSLContext.getInstance("TLSv1.2").apply { init(kmf.keyManagers, null, null) }
    }

    /** PEM in PKCS#8 ("PRIVATE KEY") or PKCS#1 ("RSA PRIVATE KEY"). */
    private fun privateKey(pem: String): PrivateKey {
        val der = Base64.getMimeDecoder().decode(pem.lines().filter { !it.startsWith("-----") }.joinToString(""))
        val pkcs8 = if (pem.contains("RSA PRIVATE KEY")) wrapPkcs1(der) else der
        return runCatching { KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8)) }
            .getOrElse { KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(pkcs8)) }
    }

    private fun wrapPkcs1(pkcs1: ByteArray): ByteArray {
        val algId = byteArrayOf(0x30, 0x0D, 0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01, 0x05, 0x00)
        val version = byteArrayOf(0x02, 0x01, 0x00)
        val octet = byteArrayOf(0x04) + derLen(pkcs1.size) + pkcs1
        val body = version + algId + octet
        return byteArrayOf(0x30) + derLen(body.size) + body
    }

    private fun derLen(n: Int): ByteArray = when {
        n < 0x80 -> byteArrayOf(n.toByte())
        n < 0x100 -> byteArrayOf(0x81.toByte(), n.toByte())
        n < 0x10000 -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
        else -> byteArrayOf(0x83.toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    }

    suspend fun test(): String {
        forget()
        val s = status()
        return "Verbunden · ${s.name} · ${s.state.label}" + (s.battery?.let { " · Akku $it %" } ?: "")
    }

    /** German texts for the robot's error codes (Eufy standard list); unknown codes show their number. */
    fun errorText(code: Int): String = when (code) {
        1010, 1011, 1012, 1013, 1020, 1021, 1022, 1023, 1030, 1031, 1032, 1033 -> "Rad blockiert oder defekt"
        in 2010..2027 -> "Problem mit dem Gebläse"
        in 2110..2125 -> "Hauptbürste blockiert"
        in 2210..2227 -> "Seitenbürste blockiert"
        2310 -> "Staubbehälter oder Filter fehlt"
        2311 -> "Staubbehälter leeren"
        3013 -> "Wassertank am Roboter fast leer"
        3020 -> "Wassertank entfernt"
        3110, 3111 -> "Mopp fehlt"
        in 3120..3133 -> "Mopp-Motor blockiert"
        4011, 4012, 4010 -> "Lasersensor blockiert"
        4031, 4041, 4091 -> "Sensor verdeckt, bitte reinigen"
        4111, 4112, 4130 -> "Stossfänger klemmt"
        5014 -> "Akku leer, ausgeschaltet"
        in 5010..5024 -> "Akku-Problem"
        6010 -> "Frischwassertank fehlt"
        6011 -> "Frischwassertank leer"
        6020, 6025 -> "Schmutzwassertank fehlt oder voll"
        6021 -> "Schmutzwassertank voll"
        6024 -> "Schmutzwassertank nicht richtig geschlossen"
        6030, 6031, 6032 -> "Reinigungsschale fehlt oder ist voll"
        6111, 6112 -> "Absaugung blockiert"
        6113 -> "Staubbeutel fehlt"
        7000 -> "Kommt aus engem Bereich nicht heraus"
        7001, 7002, 7003 -> "Roboter angehoben oder Rad in der Luft"
        7004 -> "Roboter steckt fest"
        7010 -> "In Sperrzone geraten"
        7011 -> "Auf Teppich geraten"
        7031, 7035, 7036, 7037, 7040 -> "Station nicht erreicht"
        7033, 7034, 7055 -> "Station nicht gefunden"
        7053 -> "Roboter steht schief"
        else -> "Fehler $code"
    }
}
