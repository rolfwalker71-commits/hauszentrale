package ch.rolfwalker.hauszentrale.home

import ch.rolfwalker.hauszentrale.data.Secrets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import android.util.Log
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Xiaomi / Yeelight lamps over the local miIO protocol (UDP 54321, AES with the device token).
 * No cloud: the token is read once from the Xiaomi account by the user and entered in the settings.
 * The lamp is found again by its device id, so a new IP address from the router does not matter.
 */
object Lamps {
    data class Lamp(val did: String, val name: String, val token: String, val ip: String, val model: String = "")
    data class LampState(
        val did: String, val name: String, val model: String,
        val reachable: Boolean = false, val on: Boolean = false, val bright: Int = 0,
        val ct: Int = 0, val rgb: Int = 0, val colorMode: Int = 0, val error: String? = null,
    )
    data class State(val configured: Boolean = false, val lamps: List<LampState> = emptyList(), val updatedAt: Long = 0, val reading: Boolean = false)

    private val _state = MutableStateFlow(State(configured = load().isNotEmpty(), lamps = load().map { LampState(it.did, it.name, it.model) }))
    val state = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** One request at a time per lamp; different lamps are asked at the same time. */
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val reading = java.util.concurrent.atomic.AtomicBoolean(false)
    private var viewUsers = 0
    private var bgUsers = 0
    private var job: Job? = null

    // ---------- storage (one encrypted JSON list, tokens are secrets) ----------

    fun load(): List<Lamp> = runCatching {
        val raw = Secrets.get(Secrets.LAMPS) ?: return emptyList()
        json.parseToJsonElement(raw).arr().orEmpty().mapNotNull { e ->
            val o = e.obj() ?: return@mapNotNull null
            Lamp(o.s("d") ?: return@mapNotNull null, o.s("n").orEmpty(), o.s("t") ?: return@mapNotNull null, o.s("ip").orEmpty(), o.s("m").orEmpty())
        }
    }.getOrDefault(emptyList())

    private fun save(list: List<Lamp>) {
        Secrets.set(Secrets.LAMPS, if (list.isEmpty()) "" else buildJsonArray {
            list.forEach { l -> add(buildJsonObject { put("d", l.did); put("n", l.name); put("t", l.token); put("ip", l.ip); put("m", l.model) }) }
        }.toString())
        _state.value = State(list.isNotEmpty(), list.map { l -> _state.value.lamps.firstOrNull { it.did == l.did }?.copy(name = l.name, model = l.model) ?: LampState(l.did, l.name, l.model) }, _state.value.updatedAt)
    }

    fun remove(did: String) { save(load().filterNot { it.did == did }); sessions.remove(did) }
    fun rename(did: String, name: String) { save(load().map { if (it.did == did) it.copy(name = name) else it }) }
    /** Called after settings arrive from another device. */
    fun reload() { save(load()); scope.launch { refresh() } }

    // ---------- polling ----------

    @Synchronized fun acquireView() { viewUsers++; update(); scope.launch { refresh() } }
    @Synchronized fun releaseView() { viewUsers = (viewUsers - 1).coerceAtLeast(0); update() }
    @Synchronized fun acquire() { bgUsers++; update(); scope.launch { refresh() } }
    @Synchronized fun release() { bgUsers = (bgUsers - 1).coerceAtLeast(0); update() }

    @Synchronized private fun update() {
        val want = (viewUsers > 0 || bgUsers > 0) && load().isNotEmpty()
        if (want && job?.isActive != true) job = scope.launch {
            while (isActive) { refresh(); delay(if (viewUsers > 0) 5_000 else 60_000) }
        } else if (!want) { job?.cancel(); job = null }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        val list = load()
        if (list.isEmpty()) return@withContext
        // a read already running brings the news; do not queue another one behind it
        if (!reading.compareAndSet(false, true)) return@withContext
        try {
            _state.value = _state.value.copy(reading = true)
            val t0 = System.currentTimeMillis()
            val old = _state.value.lamps
            val states = kotlinx.coroutines.coroutineScope {
                list.map { l -> async { keepKnown(readState(l), old.firstOrNull { it.did == l.did }) } }.map { it.await() }
            }
            Log.d("HzLamp", "read ${System.currentTimeMillis() - t0} ms: " + states.joinToString { "${it.name}=" + if (!it.reachable) "?(${it.error})" else if (it.on) "ein ${it.bright}%" else "aus" })
            _state.value = State(true, states, System.currentTimeMillis())
        } finally {
            reading.set(false)
            if (_state.value.reading) _state.value = _state.value.copy(reading = false)
        }
    }

    private suspend fun readState(l: Lamp): LampState {
        val base = LampState(l.did, l.name, l.model)
        return runCatching {
            if (miot[l.did] == true) {
                val r = call(l, "get_properties", buildJsonArray {
                    (1..5).forEach { p -> add(buildJsonObject { put("did", l.did); put("siid", 2); put("piid", p) }) }
                }).arr().orEmpty().map { it.obj() }
                fun v(p: Int) = r.firstOrNull { it.l("piid")?.toInt() == p }?.get("value") as? JsonPrimitive
                base.copy(
                    reachable = true, on = v(1)?.contentOrNull == "true", bright = v(3)?.contentOrNull?.toIntOrNull() ?: 0,
                    ct = v(4)?.contentOrNull?.toIntOrNull() ?: 0, rgb = v(5)?.contentOrNull?.toIntOrNull() ?: 0,
                    colorMode = if ((v(2)?.contentOrNull?.toIntOrNull() ?: 0) == 2) 1 else 2,
                )
            } else {
                val r = runCatching { call(l, "get_prop", buildJsonArray { listOf("power", "bright", "ct", "rgb", "color_mode").forEach { add(JsonPrimitive(it)) } }) }
                    .getOrElse { e -> if (e is MiioError) { miot[l.did] = true; return readState(l) } else throw e }
                val a = r.arr().orEmpty().map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
                if (a.size < 5 || a[0].isEmpty()) { miot[l.did] = true; return readState(l) }
                base.copy(
                    reachable = true, on = a[0] == "on", bright = a[1].toIntOrNull() ?: 0,
                    ct = a[2].toIntOrNull() ?: 0, rgb = a[3].toIntOrNull() ?: 0, colorMode = a[4].toIntOrNull() ?: 0,
                )
            }
        }.getOrElse { base.copy(error = if (it is SocketTimeoutException) "antwortet nicht" else it.message ?: "Fehler") }
    }

    /** A lamp that did not answer keeps its last known values (shown with the error), instead of jumping to «aus». */
    private fun keepKnown(fresh: LampState, old: LampState?) =
        if (fresh.reachable || old == null) fresh
        else fresh.copy(on = old.on, bright = old.bright, ct = old.ct, rgb = old.rgb, colorMode = old.colorMode)

    /** Lamps answering get_prop with an error speak the newer MIoT dialect (properties by service and number). */
    private val miot = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    // ---------- commands ----------

    private fun lamp(did: String) = load().firstOrNull { it.did == did }

    private fun patch(did: String, f: (LampState) -> LampState) {
        _state.value = _state.value.copy(lamps = _state.value.lamps.map { if (it.did == did) f(it) else it })
    }

    suspend fun power(did: String, on: Boolean) = command(did, { it.copy(on = on) }) { l ->
        if (miot[l.did] == true) setMiot(l, 1, JsonPrimitive(on))
        else call(l, "set_power", params(if (on) "on" else "off", "smooth", 300))
    }

    suspend fun bright(did: String, pct: Int) = command(did, { it.copy(on = true, bright = pct) }) { l ->
        val p = pct.coerceIn(1, 100)
        if (miot[l.did] == true) { setMiot(l, 1, JsonPrimitive(true)); setMiot(l, 3, JsonPrimitive(p)) }
        else { if (_state.value.lamps.firstOrNull { it.did == did }?.on != true) call(l, "set_power", params("on", "smooth", 300)); call(l, "set_bright", params(p, "smooth", 300)) }
    }

    suspend fun colorTemp(did: String, kelvin: Int) = command(did, { it.copy(on = true, ct = kelvin, colorMode = 2) }) { l ->
        val k = kelvin.coerceIn(1700, 6500)
        if (miot[l.did] == true) { setMiot(l, 1, JsonPrimitive(true)); setMiot(l, 4, JsonPrimitive(k)) }
        else { if (_state.value.lamps.firstOrNull { it.did == did }?.on != true) call(l, "set_power", params("on", "smooth", 300)); call(l, "set_ct_abx", params(k, "smooth", 300)) }
    }

    suspend fun color(did: String, rgb: Int) = command(did, { it.copy(on = true, rgb = rgb, colorMode = 1) }) { l ->
        if (miot[l.did] == true) { setMiot(l, 1, JsonPrimitive(true)); setMiot(l, 5, JsonPrimitive(rgb and 0xFFFFFF)) }
        else { if (_state.value.lamps.firstOrNull { it.did == did }?.on != true) call(l, "set_power", params("on", "smooth", 300)); call(l, "set_rgb", params(rgb and 0xFFFFFF, "smooth", 300)) }
    }

    /** All lamps; returns the errors of those that did not follow (null when all did). */
    suspend fun all(on: Boolean): String? = load().mapNotNull { power(it.did, on) }.joinToString(" · ").ifBlank { null }

    private suspend fun command(did: String, optimistic: (LampState) -> LampState, block: suspend (Lamp) -> Unit): String? = withContext(Dispatchers.IO) {
        val l = lamp(did) ?: return@withContext "Lampe nicht gefunden"
        val before = _state.value.lamps.firstOrNull { it.did == did }
        val want = before?.let(optimistic)
        patch(did, optimistic)
        var err = runCatching { block(l) }.exceptionOrNull()
        // read back what the lamp really does; if it did not follow, send the command once more
        var fresh = LampState(l.did, l.name, l.model)
        for (attempt in 0..1) {
            delay(if (attempt == 0) 400 else 700)
            fresh = readState(l)
            if (!fresh.reachable || want == null || fresh.on == want.on) break
            if (attempt == 0) err = runCatching { block(l) }.exceptionOrNull()
        }
        Log.d("HzLamp", "${l.name}: want on=${want?.on} now reachable=${fresh.reachable} on=${fresh.on} err=${err?.message ?: fresh.error}")
        val shown = keepKnown(fresh, before)
        patch(did) { shown }
        when {
            !fresh.reachable -> "${l.name}: keine Rückmeldung, Zustand unklar"
            want != null && fresh.on != want.on -> "${l.name} hat nicht reagiert"
            err != null -> if (err is SocketTimeoutException) "${l.name} antwortet nicht" else err.message ?: "Fehler"
            else -> null
        }
    }

    private suspend fun setMiot(l: Lamp, piid: Int, value: JsonPrimitive) {
        call(l, "set_properties", buildJsonArray { add(buildJsonObject { put("did", l.did); put("siid", 2); put("piid", piid); put("value", value) }) })
    }

    private fun params(vararg v: Any) = buildJsonArray { v.forEach { add(if (it is Number) JsonPrimitive(it) else JsonPrimitive(it.toString())) } }

    // ---------- setup ----------

    data class Found(val ip: String, val did: String)

    /** Every miIO device in the local network (lamps, but also other Xiaomi devices). Only the read-only hello packet is sent. */
    suspend fun discover(): List<Found> = withContext(Dispatchers.IO) {
        val found = linkedMapOf<String, Found>()
        DatagramSocket().use { s ->
            s.broadcast = true
            s.soTimeout = 600
            val targets = (broadcastAddresses() + InetAddress.getByName("255.255.255.255")).distinct()
            repeat(2) { targets.forEach { a -> runCatching { s.send(DatagramPacket(HELLO, HELLO.size, a, PORT)) } } }
            val end = System.currentTimeMillis() + 2_500
            val buf = ByteArray(1024)
            while (System.currentTimeMillis() < end) {
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                if (p.length >= 32 && buf[0] == 0x21.toByte() && buf[1] == 0x31.toByte()) {
                    val ip = p.address.hostAddress ?: continue
                    found[ip] = Found(ip, hex(buf.copyOfRange(8, 12)))
                }
            }
        }
        found.values.toList()
    }

    /** Finds the device that belongs to [token] and stores it as a lamp. Returns a short text for the settings. */
    suspend fun add(name: String, token: String): String = withContext(Dispatchers.IO) {
        val t = token.trim().lowercase()
        require(Regex("[0-9a-f]{32}").matches(t)) { "Das Token hat 32 Zeichen, nur 0–9 und a–f." }
        val devices = discover()
        if (devices.isEmpty()) error("Keine Xiaomi-Geräte im Netz gefunden.")
        for (d in devices) {
            val l = Lamp(d.did, name.trim().ifBlank { "Lampe" }, t, d.ip)
            val info = runCatching { call(l, "miIO.info", JsonArray(emptyList()), timeout = 1_200) }.getOrNull()?.obj() ?: continue
            val model = info.s("model").orEmpty()
            save(load().filterNot { it.did == d.did } + l.copy(model = model))
            scope.launch { refresh() }
            return@withContext "Gefunden: ${l.name} auf ${d.ip}" + if (model.isNotEmpty()) ", Modell $model" else ""
        }
        error("${devices.size} Xiaomi-Geräte im Netz, aber keines passt zu diesem Token. Ist die Lampe eingeschaltet und das Token aktuell?")
    }

    // ---------- miIO protocol ----------

    private const val PORT = 54321
    private val HELLO = ByteArray(32) { if (it < 4) byteArrayOf(0x21, 0x31, 0x00, 0x20)[it] else 0xFF.toByte() }

    private class Session(val stamp: Long, val at: Long, var ip: String)
    private val sessions = java.util.concurrent.ConcurrentHashMap<String, Session>()
    /**
     * Request numbers: random, never derived from the clock. miIO devices remember answered numbers and may hand back the
     * stored answer for a number seen before; a clock-based start repeated itself after app restarts and gave old states.
     */
    private val rnd = java.security.SecureRandom()
    private fun nextId() = 1_000 + rnd.nextInt(899_000_000)

    class MiioError(msg: String) : Exception(msg)

    private suspend fun call(l: Lamp, method: String, params: JsonArray, timeout: Int = 1_500): kotlinx.serialization.json.JsonElement? = locks.getOrPut(l.did) { Mutex() }.withLock {
        withContext(Dispatchers.IO) {
            var lastErr: Exception? = null
            repeat(2) { attempt ->
                try { return@withContext once(l, method, params, timeout, fresh = attempt > 0) } catch (e: MiioError) { throw e } catch (e: Exception) { lastErr = e }
            }
            // the router may have given the lamp a new address: look for its device id again
            discover().firstOrNull { it.did == l.did }?.let { f ->
                if (f.ip != l.ip) {
                    save(load().map { if (it.did == l.did) it.copy(ip = f.ip) else it })
                    return@withContext once(l.copy(ip = f.ip), method, params, timeout, fresh = true)
                }
            }
            throw lastErr ?: SocketTimeoutException()
        }
    }

    private fun once(l: Lamp, method: String, params: JsonArray, timeout: Int, fresh: Boolean): kotlinx.serialization.json.JsonElement? {
        val token = unhex(l.token)
        DatagramSocket().use { s ->
            s.soTimeout = timeout
            val addr = InetAddress.getByName(l.ip)
            var se = sessions[l.did]
            if (fresh || se == null || se.ip != l.ip || System.currentTimeMillis() - se.at > 120_000) {
                s.send(DatagramPacket(HELLO, HELLO.size, addr, PORT))
                val buf = ByteArray(64)
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                se = Session(u32(buf, 12), System.currentTimeMillis(), l.ip)
                sessions[l.did] = se
            }
            val id = nextId()
            val body = buildJsonObject { put("id", id); put("method", method); put("params", params) }.toString().toByteArray()
            val enc = crypt(Cipher.ENCRYPT_MODE, token, body)
            val stamp = se.stamp + (System.currentTimeMillis() - se.at) / 1000
            val pkt = ByteArray(32 + enc.size)
            pkt[0] = 0x21; pkt[1] = 0x31
            putU16(pkt, 2, pkt.size)
            unhex(l.did).copyInto(pkt, 8)
            putU32(pkt, 12, stamp)
            token.copyInto(pkt, 16)
            enc.copyInto(pkt, 32)
            md5(pkt).copyInto(pkt, 16)
            s.send(DatagramPacket(pkt, pkt.size, addr, PORT))
            val buf = ByteArray(4096)
            while (true) {
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                if (p.length <= 32) continue
                val plain = crypt(Cipher.DECRYPT_MODE, token, buf.copyOfRange(32, p.length))
                val text = String(plain).trimEnd('\u0000').trim()
                val o = json.parseToJsonElement(text).obj() ?: continue
                if (o.l("id")?.toInt() != id) continue
                o.o("error")?.let { throw MiioError(it.s("message") ?: "Gerät meldet Fehler ${it.s("code")}") }
                return o["result"]
            }
        }
    }

    private fun crypt(mode: Int, token: ByteArray, data: ByteArray): ByteArray {
        val key = md5(token)
        val iv = md5(key + token)
        return Cipher.getInstance("AES/CBC/PKCS5Padding").run { init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv)); doFinal(data) }
    }

    private fun md5(b: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(b)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun u32(b: ByteArray, o: Int) = ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)
    private fun putU16(b: ByteArray, o: Int, v: Int) { b[o] = (v shr 8).toByte(); b[o + 1] = v.toByte() }
    private fun putU32(b: ByteArray, o: Int, v: Long) { for (i in 0..3) b[o + i] = (v shr (24 - 8 * i)).toByte() }

    private fun broadcastAddresses(): List<InetAddress> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses }.filter { it.address is Inet4Address }.mapNotNull { it.broadcast }
    }.getOrDefault(emptyList())

    /** Visible for tests: builds a request packet exactly as sent to the lamp. */
    internal fun testPacket(token: String, did: String, stamp: Long, body: String): ByteArray {
        val t = unhex(token)
        val enc = crypt(Cipher.ENCRYPT_MODE, t, body.toByteArray())
        val pkt = ByteArray(32 + enc.size)
        pkt[0] = 0x21; pkt[1] = 0x31; putU16(pkt, 2, pkt.size); unhex(did).copyInto(pkt, 8); putU32(pkt, 12, stamp)
        t.copyInto(pkt, 16); enc.copyInto(pkt, 32); md5(pkt).copyInto(pkt, 16)
        return pkt
    }
    internal fun testDecrypt(token: String, pkt: ByteArray) = String(crypt(Cipher.DECRYPT_MODE, unhex(token), pkt.copyOfRange(32, pkt.size)))
}
