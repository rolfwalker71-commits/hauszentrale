package ch.rolfwalker.hauszentrale.sync

import android.content.Context
import android.net.wifi.WifiManager
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.system.WarningOverlay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Phone notifications on the TV, only inside the home network.
 *
 * Pairing rides on [Transfer]: the phone adds its device id and a random 256-bit key to the (already end-to-end
 * encrypted) transfer, the TV stores it in the Keystore-backed [Secrets]. Afterwards the phone sends each chosen
 * notification as one UDP packet "HZN1 <device id> <AES-GCM sealed JSON>" to the TV (and as broadcast, in case the
 * TV's address changed). The TV only shows packets it can open with the key of a paired device, newer than two
 * minutes and not seen before.
 */
object Notify {
    const val PORT = 47231
    private const val KEY = "notifyKey"          // phone: own key
    private const val DEVICES = "notifyDevices"  // TV: paired phones {id: {name, key}}
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val io = Executors.newSingleThreadExecutor()

    // --- phone ---------------------------------------------------------------------------------------------------

    private fun ownKey(): ByteArray {
        Secrets.get(KEY)?.let { return Base64.getDecoder().decode(it) }
        val k = ByteArray(32).also { SecureRandom().nextBytes(it) }
        Secrets.set(KEY, Base64.getEncoder().encodeToString(k)); return k
    }

    fun ownId(): String = deviceId()

    private fun deviceId(): String = Settings.notifyDeviceId.ifBlank { UUID.randomUUID().toString().also { Settings.notifyDeviceId = it } }

    /** Block for the transfer payload. */
    fun pairingBlock(name: String): JsonObject = buildJsonObject {
        put("id", deviceId()); put("name", name.take(40)); put("key", Base64.getEncoder().encodeToString(ownKey()))
    }

    data class Tv(val id: String, val name: String, val host: String)

    /** Phone: the paired TVs (the single TV of older versions included). */
    fun tvs(): List<Tv> {
        val list = Settings.notifyTvs.mapNotNull { e -> e.split('|').takeIf { it.size == 3 }?.let { Tv(it[0], it[1], it[2]) } }
        if (list.isEmpty() && Settings.notifyHost.isNotBlank()) return listOf(Tv("", Settings.notifyTvName.ifBlank { Settings.notifyHost }, Settings.notifyHost))
        return list
    }

    private fun saveTvs(list: List<Tv>) {
        Settings.notifyTvs = list.map { "${it.id}|${it.name.replace(Regex("[|,]"), " ")}|${it.host}" }
        Settings.notifyHost = list.lastOrNull()?.host.orEmpty(); Settings.notifyTvName = list.lastOrNull()?.name.orEmpty()
    }

    /** Phone: after a pairing transfer; the same TV (by id, else by address) is replaced, not added twice. */
    fun rememberTv(id: String, name: String, host: String) {
        if (host.isBlank()) return
        saveTvs(tvs().filterNot { (id.isNotBlank() && it.id == id) || it.host == host || (it.id.isBlank() && it.name == name) } + Tv(id, name, host))
    }

    fun forgetTv(tv: Tv) = saveTvs(tvs().filterNot { it == tv })

    /** Sends one notification to every paired TV, plus a broadcast in case an address changed; returns at once. */
    fun send(ctx: Context, app: String, title: String, text: String, kind: String? = null) {
        val hosts = tvs().map { it.host }.distinct()
        io.execute {
            runCatching {
                val body = buildJsonObject {
                    put("n", UUID.randomUUID().toString()); put("t", System.currentTimeMillis())
                    put("app", app.take(40)); put("title", title.take(120)); put("text", text.take(300))
                    if (kind != null) put("kind", kind)
                }.toString().toByteArray(Charsets.UTF_8)
                val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
                val sealed = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(ownKey(), "AES"), GCMParameterSpec(128, iv)); doFinal(body) }
                val data = "HZN1 ${deviceId()} ${Base64.getEncoder().encodeToString(iv + sealed)}".toByteArray(Charsets.UTF_8)
                DatagramSocket().use { s ->
                    s.broadcast = true
                    hosts.forEach { h -> runCatching { s.send(DatagramPacket(data, data.size, InetAddress.getByName(h), PORT)) } }
                    runCatching { s.send(DatagramPacket(data, data.size, broadcast(ctx), PORT)) }
                }
            }
        }
    }

    private fun broadcast(ctx: Context): InetAddress = runCatching {
        @Suppress("DEPRECATION")
        val dhcp = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).dhcpInfo
        val b = (dhcp.ipAddress and dhcp.netmask) or dhcp.netmask.inv()
        InetAddress.getByAddress(ByteArray(4) { ((b shr (it * 8)) and 0xFF).toByte() })
    }.getOrNull()?.takeIf { it.hostAddress != "0.0.0.0" } ?: InetAddress.getByName("255.255.255.255")

    // --- TV ------------------------------------------------------------------------------------------------------

    data class Device(val id: String, val name: String, val key: ByteArray)

    fun devices(): List<Device> = runCatching {
        json.parseToJsonElement(Secrets.get(DEVICES) ?: "{}").jsonObject.map { (id, v) ->
            val o = v.jsonObject
            Device(id, (o["name"] as? JsonPrimitive)?.contentOrNull ?: "Handy", Base64.getDecoder().decode((o["key"] as JsonPrimitive).content))
        }
    }.getOrDefault(emptyList())

    private fun save(list: List<Device>) = Secrets.set(DEVICES, buildJsonObject {
        list.forEach { d -> put(d.id, buildJsonObject { put("name", d.name); put("key", Base64.getEncoder().encodeToString(d.key)) }) }
    }.toString())

    fun pair(block: JsonObject) {
        val id = (block["id"] as? JsonPrimitive)?.contentOrNull ?: return
        val key = (block["key"] as? JsonPrimitive)?.contentOrNull?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }?.takeIf { it.size == 32 } ?: return
        val name = (block["name"] as? JsonPrimitive)?.contentOrNull ?: "Handy"
        save(devices().filter { it.id != id } + Device(id, name, key))
        Settings.notifyShow = true
    }

    fun unpair(id: String) = save(devices().filter { it.id != id })

    /** TV → TV: the paired phones with their keys (only inside the encrypted, confirmed transfer). */
    fun exportDevices(): JsonObject = buildJsonObject {
        devices().forEach { d -> put(d.id, buildJsonObject { put("name", d.name); put("key", Base64.getEncoder().encodeToString(d.key)) }) }
    }

    fun importDevices(o: JsonObject) {
        val add = o.mapNotNull { (id, v) ->
            val x = v as? JsonObject ?: return@mapNotNull null
            val key = (x["key"] as? JsonPrimitive)?.contentOrNull?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }?.takeIf { it.size == 32 } ?: return@mapNotNull null
            Device(id, (x["name"] as? JsonPrimitive)?.contentOrNull ?: "Handy", key)
        }
        if (add.isEmpty()) return
        save(devices().filter { d -> add.none { it.id == d.id } } + add)
    }

    @Volatile private var listening = false
    private val seen = object : LinkedHashMap<String, Unit>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Unit>?) = size > 200 }

    /** TV: listens for packets for as long as the process lives. */
    fun listen(ctx: Context) {
        if (listening) return
        listening = true
        Thread({
            while (true) {
                runCatching {
                    DatagramSocket(null).use { s ->
                        s.reuseAddress = true; s.broadcast = true; s.bind(java.net.InetSocketAddress(PORT))
                        val buf = ByteArray(4096)
                        while (true) {
                            val p = DatagramPacket(buf, buf.size); s.receive(p)
                            runCatching { handle(ctx, String(p.data, 0, p.length, Charsets.UTF_8)) }
                        }
                    }
                }
                Thread.sleep(10_000)
            }
        }, "notify-listener").apply { isDaemon = true }.start()
    }

    private fun handle(ctx: Context, line: String) {
        val parts = line.split(' ', limit = 3)
        if (parts.size != 3 || parts[0] != "HZN1") return
        val dev = devices().firstOrNull { it.id == parts[1] } ?: return
        val raw = Base64.getDecoder().decode(parts[2])
        if (raw.size < 28) return
        val plain = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, SecretKeySpec(dev.key, "AES"), GCMParameterSpec(128, raw, 0, 12)); doFinal(raw, 12, raw.size - 12) }
        val o = json.parseToJsonElement(String(plain, Charsets.UTF_8)).jsonObject
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val t = (o["t"] as? JsonPrimitive)?.longOrNull ?: return
        if (kotlin.math.abs(System.currentTimeMillis() - t) > 120_000) return
        synchronized(seen) { if (seen.containsKey(s("n"))) return; seen[s("n")] = Unit }
        if (s("kind") == "timer") { s("text").toIntOrNull()?.let { ch.rolfwalker.hauszentrale.home.KitchenTimer.start(ctx, it, s("title")) }; return }
        if (s("kind") == "timer-stop") { ch.rolfwalker.hauszentrale.home.KitchenTimer.stop(ctx); return }
        if (s("kind") == "announce") {
            val msg = s("text").ifBlank { s("title") }
            WarningOverlay.announce(ctx, msg, dev.name)
            ch.rolfwalker.hauszentrale.home.Speakers.say(ctx, ch.rolfwalker.hauszentrale.home.Speakers.Kind.PHONE, msg)
            return
        }
        when (s("kind")) {
            "battery" -> {
                val pct = s("text").toIntOrNull() ?: return
                val fresh = PhoneInfo.setBattery(dev.id, dev.name, pct, s("title") == "low")
                ch.rolfwalker.hauszentrale.system.StatusOverlay.refresh()
                if (fresh && Settings.notifyShow && PhoneInfo.shows(dev.id, "battery") && ch.rolfwalker.hauszentrale.home.HomeAssistant.state.value.phones.isEmpty()) WarningOverlay.battery(ctx, dev.name, pct)
                return
            }
            "alarm" -> { PhoneInfo.setAlarm(dev.id, dev.name, s("text").toLongOrNull() ?: 0L); return }
            "call" -> {
                if (!Settings.notifyShow || !PhoneInfo.shows(dev.id, "call")) return
                WarningOverlay.call(ctx, s("title"), s("app"), dev.name)
                if (Settings.callPause) pauseMedia(ctx)
                return
            }
        }
        if (!Settings.notifyShow || !PhoneInfo.shows(dev.id, "msg")) return
        WarningOverlay.message(ctx, s("app").ifBlank { dev.name }, s("title"), s("text"), dev.name)
    }

    /** TV: pauses what plays (Zattoo, YouTube …) while the TV is on. */
    private fun pauseMedia(ctx: Context) {
        val am = ctx.getSystemService(android.media.AudioManager::class.java) ?: return
        val pm = ctx.getSystemService(android.os.PowerManager::class.java)
        if (!am.isMusicActive || pm?.isInteractive == false) return
        val k = android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, k))
        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, k))
    }
}
