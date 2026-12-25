package ch.rolfwalker.hauszentrale.sync

import ch.rolfwalker.hauszentrale.system.Device

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Eufy
import ch.rolfwalker.hauszentrale.home.Flights
import ch.rolfwalker.hauszentrale.home.HouseMonitor
import ch.rolfwalker.hauszentrale.home.Servers
import ch.rolfwalker.hauszentrale.home.Travel
import ch.rolfwalker.hauszentrale.home.Synology
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Hands the connections (addresses, users, tokens, passwords) from one Hauszentrale to another in the same network,
 * e.g. phone → TV box, so nothing has to be typed with the remote.
 *
 * Both sides make a fresh EC key pair and agree on a key (ECDH). From that key both show the same 6-digit check code;
 * the person compares it and confirms on the sender, so nobody in between can read or change the data.
 * The receiver shows what came in and takes it only after a second confirmation.
 */
object Transfer {
    const val SERVICE = "_hauszentrale._tcp."
    private val gson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    private val settingKeys = listOf(
        "proxmoxUrl", "proxmoxTokenId", "proxmoxFingerprint", "proxmoxName", "servers", "synologyUrl", "synologyUser", "synologyFingerprint",
        "fritzUrl", "fritzUser", "netEnabled", "eufyEmail", "weatherName", "weatherLat", "weatherLon", "flightServer", "flightFavorites",
        "travelStations", "travelMinutes", "warnPlz", "trafficWatch", "people", "guestSsid", "hockeyUrl", "hockeyTeam", "poschteUrl",
        "wasteArea", "wasteAreaName", "atcUrl", "carddav1Url", "carddav1User", "carddav2Url", "carddav2User",
        "calUrl", "calAccount", "calShow", "calShift", "calShiftName", "shiftSymbols",
    )
    private val secretIds = listOf(Secrets.PROXMOX_TOKEN, Secrets.SYNOLOGY_PASSWORD, Secrets.FRITZ_PASSWORD, Secrets.EUFY_PASSWORD, Secrets.FLIGHT_TOKEN, Secrets.TRAFFIC_TOKEN, Secrets.GUEST_WIFI, Secrets.HOCKEY_DEVICE, Secrets.POSCHTE_TOKEN, Secrets.CARDDAV1_PASSWORD, Secrets.CARDDAV2_PASSWORD, Secrets.SCHICHTKLAR, Secrets.LAMPS, Secrets.HA_TOKEN, Secrets.PAPERLESS_TOKEN, Secrets.PAPERLESS_PIN)

    /** What a payload contains, in words, for the confirmation. */
    fun describe(p: JsonObject): List<String> {
        val s = p["settings"]?.jsonObject.orEmpty(); val k = p["secrets"]?.jsonObject.orEmpty()
        fun str(key: String) = (s[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return buildList {
            if (str("proxmoxUrl").isNotBlank()) add("Proxmox: ${str("proxmoxUrl")}" + if (Secrets.PROXMOX_TOKEN in k) " mit Token" else "")
            Servers.parse(str("servers")).forEach { sv -> add((if (sv.isPbs) "Backup Server" else "Proxmox") + " «${sv.name}»: ${sv.url}" + if (sv.secretId in k) " mit Token" else "") }
            if (str("synologyUrl").isNotBlank() && (Secrets.SYNOLOGY_PASSWORD in k || str("synologyUser").isNotBlank())) add("Synology: ${str("synologyUser")} @ ${str("synologyUrl")}" + if (Secrets.SYNOLOGY_PASSWORD in k) " mit Passwort" else "")
            if (str("fritzUrl").isNotBlank()) add("Fritzbox: ${str("fritzUrl")}" + if (Secrets.FRITZ_PASSWORD in k) " mit Anmeldung" else "")
            if (str("eufyEmail").isNotBlank()) add("Eufy: ${str("eufyEmail")}" + if (Secrets.EUFY_PASSWORD in k) " mit Passwort" else "")
            if (str("flightServer").isNotBlank()) add("Flüge: ${str("flightServer")}" + (if (Secrets.FLIGHT_TOKEN in k) " mit Schlüssel" else "") + str("flightFavorites").takeIf { it.isNotBlank() }?.let { " · Favoriten $it" }.orEmpty())
            if (str("weatherName").isNotBlank()) add("Wetter: ${str("weatherName")}")
            if (Secrets.HOCKEY_DEVICE in k) add("Hockey: ${str("hockeyUrl")} · Team ${str("hockeyTeam")} angemeldet")
            if (Secrets.POSCHTE_TOKEN in k) add("Poschte!: ${str("poschteUrl")} angemeldet")
            if (Secrets.LAMPS in k) add("Licht: Xiaomi-Lampen mit Token")
            (p["shiftArt"] as? kotlinx.serialization.json.JsonArray)?.let { a -> add("Schichtbilder: ${a.size} Schichtarten, ${a.count { (it as? JsonObject)?.containsKey("jpg") == true }} mit Bild") }
            listOf(1 to Secrets.CARDDAV1_PASSWORD, 2 to Secrets.CARDDAV2_PASSWORD).forEach { (n, id) ->
                if (str("carddav${n}User").isNotBlank()) add("Geburtstage, Adressbuch $n: ${str("carddav${n}User")}" + if (id in k) " mit Passwort" else "")
            }
            val cals = str("calShow").lines().count { it.isNotBlank() } + if (str("calShift").isNotBlank()) 1 else 0
            if (cals > 0) add("Kalender: $cals" + (str("calShiftName").takeIf { it.isNotBlank() }?.let { ", Schichtplan $it" } ?: ""))
            if (str("wasteArea").toIntOrNull()?.let { it > 0 } == true) add("Abfuhr: ${str("wasteAreaName")}")
            if (str("atcUrl").isNotBlank()) add("Flugfunk: Stream eingetragen")
            if (str("travelStations").isNotBlank() || Secrets.TRAFFIC_TOKEN in k) add("Unterwegs: ${str("travelStations").ifBlank { "keine Haltestelle" }} · Warnungen ${str("warnPlz")}" + if (Secrets.TRAFFIC_TOKEN in k) " · Verkehr mit Schlüssel" else "")
            p["box"]?.jsonObject?.let { b ->
                val fav = (b["favorites"] as? JsonPrimitive)?.contentOrNull.orEmpty().split(',').count { it.isNotBlank() }
                add("Box-Einstellungen: Anzeige, Einblendungen, Flüge" + if (fav > 0) ", $fav Lieblings-Apps" else "")
                val phones = b["phones"]?.jsonObject.orEmpty().values.mapNotNull { ((it as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull }
                if (phones.isNotEmpty()) add("Benachrichtigungen dieser Handys anzeigen: " + phones.joinToString(", "))
            }
            p["notify"]?.jsonObject?.let { n -> add("Benachrichtigungen von ${(n["name"] as? JsonPrimitive)?.contentOrNull ?: "diesem Handy"} anzeigen (koppeln)") }
        }
    }

    /** What this device would send. */
    fun preview(pairNotify: Boolean = false, box: Boolean = false): List<String> = describe(payload(pairNotify, box))

    private val boxFlags = listOf(
        "landscape", "flipClock", "stationClock", "overlay", "notifyShow", "sound", "vibration", "notifications", "homeOverride", "robotNotes", "presenceNotes", "wasteNotes",
        "flightSpecial", "flightOverhead", "flightSky", "flightPrivate", "atcAuto", "hockeyGoals", "hockeyPenalties", "hockeyStatus", "nhl", "birthdayNotes", "birthdayEve", "statusBar", "statusClock", "statusHockey", "statusWarn", "statusTimer",
    )

    /** TV → TV: everything a box shows and how, so a new box is set up once from another. */
    private fun boxProfile(): JsonObject = buildJsonObject {
        put("flags", buildJsonObject {
            put("landscape", Settings.landscape); put("flipClock", Settings.flipClock); put("stationClock", Settings.stationClock)
            put("overlay", Settings.overlay); put("cardBottom", Settings.cardBottom); put("notifyShow", Settings.notifyShow); put("sound", Settings.sound); put("vibration", Settings.vibration)
            put("notifications", Settings.notifications); put("homeOverride", Settings.homeOverride)
            put("robotNotes", Settings.robotNotes); put("presenceNotes", Settings.presenceNotes); put("wasteNotes", Settings.wasteNotes)
            put("flightSpecial", Settings.flightSpecial); put("flightOverhead", Settings.flightOverhead); put("flightSky", Settings.flightSky); put("flightPrivate", Settings.flightPrivate)
            put("atcAuto", Settings.atcAuto); put("hockeyGoals", Settings.hockeyGoals); put("hockeyPenalties", Settings.hockeyPenalties); put("hockeyStatus", Settings.hockeyStatus); put("nhl", Settings.nhl)
            put("birthdayNotes", Settings.birthdayNotes); put("birthdayEve", Settings.birthdayEve)
            put("statusBar", Settings.statusBar); put("statusClock", Settings.statusClock); put("statusHockey", Settings.statusHockey); put("statusWarn", Settings.statusWarn); put("statusTimer", Settings.statusTimer)
        })
        put("statusCorner", Settings.statusCorner); put("statusDim", Settings.statusDim); put("storageWarnPercent", Settings.storageWarnPercent); put("warnOverlayLevel", Settings.warnOverlayLevel); put("gotthardAlertMin", Settings.gotthardAlertMin)
        put("favorites", Settings.favorites.joinToString(",")); put("hiddenApps", Settings.hiddenApps.joinToString(","))
        put("phones", Notify.exportDevices())
    }

    private fun applyBox(b: JsonObject) {
        val f = b["flags"]?.jsonObject.orEmpty()
        fun flag(k: String) = (f[k] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
        fun int(k: String) = (b[k] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        fun str(k: String) = (b[k] as? JsonPrimitive)?.contentOrNull
        flag("landscape")?.let { Settings.landscape = it }; flag("flipClock")?.let { Settings.flipClock = it }; flag("stationClock")?.let { Settings.stationClock = it }
        flag("overlay")?.let { Settings.overlay = it }; flag("cardBottom")?.let { Settings.cardBottom = it }; flag("robotNotes")?.let { Settings.robotNotes = it }; flag("presenceNotes")?.let { Settings.presenceNotes = it }; flag("wasteNotes")?.let { Settings.wasteNotes = it }; flag("notifyShow")?.let { Settings.notifyShow = it }; flag("sound")?.let { Settings.sound = it }
        flag("vibration")?.let { Settings.vibration = it }; flag("notifications")?.let { Settings.notifications = it }; flag("homeOverride")?.let { Settings.homeOverride = it }
        flag("flightSpecial")?.let { Settings.flightSpecial = it }; flag("flightOverhead")?.let { Settings.flightOverhead = it }
        flag("flightSky")?.let { Settings.flightSky = it }; flag("flightPrivate")?.let { Settings.flightPrivate = it }
        flag("atcAuto")?.let { Settings.atcAuto = it }; flag("hockeyGoals")?.let { Settings.hockeyGoals = it }; flag("hockeyPenalties")?.let { Settings.hockeyPenalties = it }; flag("hockeyStatus")?.let { Settings.hockeyStatus = it }; flag("nhl")?.let { Settings.nhl = it }
        flag("birthdayNotes")?.let { Settings.birthdayNotes = it }; flag("birthdayEve")?.let { Settings.birthdayEve = it }
        flag("statusBar")?.let { Settings.statusBar = it }; flag("statusClock")?.let { Settings.statusClock = it }; flag("statusHockey")?.let { Settings.statusHockey = it }
        flag("statusWarn")?.let { Settings.statusWarn = it }; flag("statusTimer")?.let { Settings.statusTimer = it }
        int("statusCorner")?.let { Settings.statusCorner = it }; int("statusDim")?.let { Settings.statusDim = it }
        int("storageWarnPercent")?.let { Settings.storageWarnPercent = it }; int("warnOverlayLevel")?.let { Settings.warnOverlayLevel = it }; int("gotthardAlertMin")?.let { Settings.gotthardAlertMin = it }
        str("favorites")?.takeIf { it.isNotBlank() }?.let { Settings.favorites = it.split(',').filter { s -> s.isNotBlank() } }
        str("hiddenApps")?.let { Settings.hiddenApps = it.split(',').filter { s -> s.isNotBlank() }.toSet() }
        b["phones"]?.jsonObject?.let { Notify.importDevices(it) }
    }

    internal fun payload(pairNotify: Boolean = false, box: Boolean = false): JsonObject = buildJsonObject {
        if (pairNotify) put("notify", Notify.pairingBlock(Device.name()))
        if (box) put("box", boxProfile())
        put("settings", buildJsonObject {
            put("proxmoxUrl", Settings.proxmoxUrl); put("proxmoxTokenId", Settings.proxmoxTokenId); Settings.proxmoxFingerprint?.let { put("proxmoxFingerprint", it) }
            put("proxmoxName", Settings.proxmoxName); put("servers", Settings.serversRaw)
            put("synologyUrl", Settings.synologyUrl); put("synologyUser", Settings.synologyUser); Settings.synologyFingerprint?.let { put("synologyFingerprint", it) }
            put("fritzUrl", Settings.fritzUrl); put("fritzUser", Settings.fritzUser); put("netEnabled", Settings.netEnabled.toString())
            put("eufyEmail", Settings.eufyEmail)
            put("flightServer", Settings.flightServer)
            put("flightFavorites", Settings.flightFavorites.joinToString(","))
            put("travelStations", Settings.travelStations.joinToString(";")); put("travelMinutes", Settings.travelMinutes.toString())
            put("warnPlz", Settings.warnPlz); put("trafficWatch", Settings.trafficWatch.joinToString(",")); put("people", Settings.people.joinToString(",")); put("guestSsid", Settings.guestSsid)
            put("hockeyUrl", Settings.hockeyUrl); put("hockeyTeam", Settings.hockeyTeam); put("poschteUrl", Settings.poschteUrl)
            put("wasteArea", Settings.wasteArea.toString()); put("wasteAreaName", Settings.wasteAreaName); put("atcUrl", Settings.atcUrl)
            put("carddav1Url", Settings.carddav1Url); put("carddav1User", Settings.carddav1User); put("carddav2Url", Settings.carddav2Url); put("carddav2User", Settings.carddav2User)
            put("calUrl", Settings.calUrl); put("calAccount", Settings.calAccount.toString()); put("calShow", Settings.calShowRaw); put("calShift", Settings.calShift); put("calShiftName", Settings.calShiftName); put("shiftSymbols", Settings.shiftSymbolsRaw)
            put("paperlessUrl", Settings.paperlessUrl)
            put("haUrl", Settings.haUrl); put("haPhones", Settings.haPhones.joinToString(",")); put("haBatteryAt", Settings.haBatteryAt.toString())
            put("speakTo", Settings.speakTo.joinToString(",")); put("speakVolume", Settings.speakVolume.toString()); put("radioOwn", Settings.radioOwn)
            put("speakQuietFrom", Settings.speakQuietFrom.toString()); put("speakQuietTo", Settings.speakQuietTo.toString())
            put("weatherName", Settings.weatherName); put("weatherLat", Settings.weatherLat.toString()); put("weatherLon", Settings.weatherLon.toString())
        })
        if (ch.rolfwalker.hauszentrale.home.ShiftArt.has()) put("shiftArt", ch.rolfwalker.hauszentrale.home.ShiftArt.exportJson())
        put("secrets", buildJsonObject { (secretIds + Servers.extra.map { it.secretId }).forEach { id -> Secrets.get(id)?.takeIf { it.isNotEmpty() }?.let { put(id, it) } } })
    }

    fun apply(p: JsonObject) {
        val s = p["settings"]?.jsonObject.orEmpty()
        fun str(key: String) = (s[key] as? JsonPrimitive)?.contentOrNull
        str("proxmoxUrl")?.takeIf { it.isNotBlank() }?.let { Settings.proxmoxUrl = it }
        str("proxmoxTokenId")?.takeIf { it.isNotBlank() }?.let { Settings.proxmoxTokenId = it }
        str("proxmoxFingerprint")?.let { Settings.proxmoxFingerprint = it }
        str("proxmoxName")?.takeIf { it.isNotBlank() }?.let { Settings.proxmoxName = it }
        // further Proxmox and Backup Servers: joined with the ones here, their tokens under the id used here
        val (servers, ids) = Servers.merge(Servers.extra, Servers.parse(str("servers").orEmpty()))
        if (ids.isNotEmpty()) {
            Settings.serversRaw = Servers.format(servers)
            ids.forEach { (from, to) -> (p["secrets"]?.jsonObject?.get("server_$from") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { Secrets.set("server_$to", it) } }
        }
        str("synologyUrl")?.takeIf { it.isNotBlank() }?.let { Settings.synologyUrl = it }
        str("synologyUser")?.takeIf { it.isNotBlank() }?.let { Settings.synologyUser = it }
        str("synologyFingerprint")?.let { Settings.synologyFingerprint = it }
        str("fritzUrl")?.takeIf { it.isNotBlank() }?.let { Settings.fritzUrl = it }
        str("fritzUser")?.let { Settings.fritzUser = it }
        str("netEnabled")?.toBooleanStrictOrNull()?.let { Settings.netEnabled = it }
        str("eufyEmail")?.takeIf { it.isNotBlank() }?.let { Settings.eufyEmail = it }
        str("flightServer")?.takeIf { it.isNotBlank() }?.let { Settings.flightServer = it }
        str("flightFavorites")?.let { f -> Settings.flightFavorites = (Settings.flightFavorites + f.split(',').filter { it.isNotBlank() }).distinct() }
        str("travelStations")?.takeIf { it.isNotBlank() }?.let { Settings.travelStations = Settings.parseStations(it) }
        str("travelMinutes")?.toIntOrNull()?.let { Settings.travelMinutes = it }
        str("warnPlz")?.takeIf { it.length == 4 }?.let { Settings.warnPlz = it }
        str("trafficWatch")?.takeIf { it.isNotBlank() }?.let { Settings.trafficWatch = it.split(',').filter { s -> s.isNotBlank() } }
        str("guestSsid")?.let { Settings.guestSsid = it }
        str("hockeyUrl")?.takeIf { it.startsWith("https://") }?.let { Settings.hockeyUrl = it }
        str("hockeyTeam")?.takeIf { it.isNotBlank() }?.let { Settings.hockeyTeam = it }
        str("poschteUrl")?.takeIf { it.startsWith("https://") }?.let { Settings.poschteUrl = it }
        val area = str("wasteArea")?.toIntOrNull()
        if (area != null && area > 0) { Settings.wasteArea = area; str("wasteAreaName")?.takeIf { it.isNotBlank() }?.let { Settings.wasteAreaName = it }; ch.rolfwalker.hauszentrale.home.Waste.reload() }
        str("atcUrl")?.takeIf { it.isNotBlank() }?.let { Settings.atcUrl = it }
        str("carddav1Url")?.takeIf { it.startsWith("https://") }?.let { Settings.carddav1Url = it }
        str("carddav1User")?.takeIf { it.isNotBlank() }?.let { Settings.carddav1User = it }
        str("carddav2Url")?.takeIf { it.startsWith("https://") }?.let { Settings.carddav2Url = it }
        str("carddav2User")?.takeIf { it.isNotBlank() }?.let { Settings.carddav2User = it }
        str("calUrl")?.takeIf { it.startsWith("https://") }?.let { Settings.calUrl = it }
        str("calAccount")?.toIntOrNull()?.let { Settings.calAccount = it }
        if (str("calShow") != null || str("calShift") != null) {
            Settings.calShowRaw = str("calShow").orEmpty(); Settings.calShift = str("calShift").orEmpty()
            str("calShiftName")?.let { Settings.calShiftName = it }
        }
        str("shiftSymbols")?.takeIf { it.isNotBlank() }?.let { Settings.shiftSymbolsRaw = it }
        str("paperlessUrl")?.takeIf { it.isNotBlank() }?.let { Settings.paperlessUrl = it }
        str("haUrl")?.takeIf { it.isNotBlank() }?.let { Settings.haUrl = it }
        str("haPhones")?.let { Settings.haPhones = it.split(',').filter { s -> s.isNotBlank() } }
        str("haBatteryAt")?.toIntOrNull()?.let { Settings.haBatteryAt = it }
        str("speakTo")?.takeIf { it.isNotBlank() }?.let { Settings.speakTo = it.split(',').filter { s -> s.isNotBlank() } }
        str("speakVolume")?.toIntOrNull()?.let { Settings.speakVolume = it.coerceIn(0, 100) }
        str("speakQuietFrom")?.toIntOrNull()?.takeIf { it in 0..23 }?.let { Settings.speakQuietFrom = it }
        str("speakQuietTo")?.toIntOrNull()?.takeIf { it in 0..23 }?.let { Settings.speakQuietTo = it }
        str("radioOwn")?.takeIf { it.isNotBlank() }?.let { Settings.radioOwn = it }
        str("people")?.takeIf { it.isNotBlank() }?.let { Settings.people = it.split(',').filter { s -> s.isNotBlank() } }
        val lat = str("weatherLat")?.toDoubleOrNull(); val lon = str("weatherLon")?.toDoubleOrNull()
        if (lat != null && lon != null && str("weatherName")?.isNotBlank() == true) { Settings.weatherName = str("weatherName")!!; Settings.weatherLat = lat; Settings.weatherLon = lon }
        (p["shiftArt"] as? kotlinx.serialization.json.JsonArray)?.let { ch.rolfwalker.hauszentrale.home.ShiftArt.importJson(it) }
        p["notify"]?.jsonObject?.let { Notify.pair(it) }
        p["box"]?.jsonObject?.let { applyBox(it) }
        p["secrets"]?.jsonObject?.forEach { (id, v) -> if (id in secretIds) (v as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { Secrets.set(id, it) } }
        Synology.logout(); Eufy.forget(); Flights.restart(); Travel.restart()
        ch.rolfwalker.hauszentrale.home.Hockey.restart(); ch.rolfwalker.hauszentrale.home.Nhl.restart(); ch.rolfwalker.hauszentrale.home.Poschte.restart(); ch.rolfwalker.hauszentrale.home.HomeAssistant.restart(); ch.rolfwalker.hauszentrale.home.Paperless.restart()
        ch.rolfwalker.hauszentrale.home.Birthdays.reload()
        ch.rolfwalker.hauszentrale.home.Agenda.reload()
        ch.rolfwalker.hauszentrale.home.Lamps.reload()
        HouseMonitor.refreshNow(weatherToo = true); HouseMonitor.refreshNetwork(); HouseMonitor.refreshRobot()
    }

    // --- crypto -------------------------------------------------------------------------------------------------

    private class Channel(val key: ByteArray, val code: String)

    private fun keyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun channel(own: KeyPair, peerB64: String): Channel {
        val peerRaw = Base64.getDecoder().decode(peerB64)
        val peer = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerRaw))
        val secret = KeyAgreement.getInstance("ECDH").apply { init(own.private); doPhase(peer, true) }.generateSecret()
        val pubs = listOf(own.public.encoded, peerRaw).sortedBy { Base64.getEncoder().encodeToString(it) }
        fun h(label: String) = MessageDigest.getInstance("SHA-256").run { update(label.toByteArray()); update(secret); pubs.forEach { update(it) }; digest() }
        val n = BigInteger(1, h("hauszentrale-code")).mod(BigInteger.valueOf(1_000_000)).toInt()
        return Channel(h("hauszentrale-key"), "%03d %03d".format(n / 1000, n % 1000))
    }

    private fun seal(c: Channel, data: ByteArray): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val out = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(c.key, "AES"), GCMParameterSpec(128, iv)); doFinal(data) }
        return Base64.getEncoder().encodeToString(iv + out)
    }

    private fun open(c: Channel, b64: String): ByteArray {
        val raw = Base64.getDecoder().decode(b64)
        return Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, SecretKeySpec(c.key, "AES"), GCMParameterSpec(128, raw, 0, 12)); doFinal(raw, 12, raw.size - 12) }
    }

    private fun pub(kp: KeyPair) = Base64.getEncoder().encodeToString(kp.public.encoded)

    // --- receiver (TV) ------------------------------------------------------------------------------------------

    sealed interface RxEvent {
        data class Waiting(val address: String) : RxEvent
        data class Code(val from: String, val code: String) : RxEvent
        data class Received(val from: String, val payload: JsonObject) : RxEvent
        data class Failed(val text: String) : RxEvent
    }

    /**
     * Waits for one sender, announces itself in the network meanwhile. [confirm] is asked once data has come in;
     * its answer goes back to the sender. Returns when done, failed or cancelled (close [server] from outside).
     */
    class Receiver(private val ctx: Context) {
        private var server: ServerSocket? = null
        private var reg: NsdManager.RegistrationListener? = null

        suspend fun run(onEvent: (RxEvent) -> Unit, confirm: suspend (JsonObject) -> Boolean) = withContext(Dispatchers.IO) {
            val srv = ServerSocket(); srv.reuseAddress = true; srv.bind(InetSocketAddress(0)); server = srv
            register(srv.localPort)
            onEvent(RxEvent.Waiting(localAddress() + ":" + srv.localPort))
            try {
                srv.accept().use { sock ->
                    sock.soTimeout = 180_000
                    val r = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8)); val w = PrintWriter(sock.getOutputStream(), true)
                    val hello = r.readLine()?.split(' ', limit = 3) ?: error("Verbindung abgebrochen")
                    if (hello.size < 2 || hello[0] != "HZ1") error("Unbekannte Gegenstelle")
                    val from = hello.getOrNull(2)?.take(40) ?: "Handy"
                    val kp = keyPair(); w.println("HZ1 ${pub(kp)} ${Device.name()}")
                    val ch = channel(kp, hello[1])
                    onEvent(RxEvent.Code(from, ch.code))
                    val line = r.readLine() ?: error("Auf dem Handy abgebrochen")
                    if (!line.startsWith("DATA ")) error("Auf dem Handy abgebrochen")
                    val p = runCatching { gson.parseToJsonElement(String(open(ch, line.removePrefix("DATA ")), Charsets.UTF_8)).jsonObject }
                        .getOrElse { error("Daten nicht lesbar (Prüfcode stimmte nicht)") }
                    onEvent(RxEvent.Received(from, p))
                    val ok = confirm(p)
                    if (ok) apply(p)
                    w.println(if (ok) "OK" else "NO")
                    // second line, read by phones from v0.20.0 on: who this TV is, so a phone can keep several TVs apart
                    if (ok) w.println("TV ${Notify.ownId()} ${Device.name()}")
                }
            } catch (e: Exception) {
                if (!srv.isClosed) onEvent(RxEvent.Failed(e.message ?: "Fehlgeschlagen"))
            } finally { stop() }
        }

        fun stop() {
            runCatching { reg?.let { (ctx.getSystemService(Context.NSD_SERVICE) as NsdManager).unregisterService(it) } }; reg = null
            runCatching { server?.close() }
        }

        private fun register(port: Int) {
            val nsd = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
            val info = NsdServiceInfo().apply { serviceName = "Hauszentrale ${Device.name()}"; serviceType = SERVICE; this.port = port }
            val l = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(i: NsdServiceInfo) {}
                override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) {}
                override fun onServiceUnregistered(i: NsdServiceInfo) {}
                override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) {}
            }
            runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l); reg = l }
        }
    }

    fun localAddress(): String = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is java.net.Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull() ?: "?"

    // --- sender (phone) -----------------------------------------------------------------------------------------

    /** Connects, returns the check code; [send] then sends the data (or cancels) and returns the receiver's answer. */
    class Sender private constructor(private val sock: Socket, private val r: BufferedReader, private val w: PrintWriter, private val ch: Channel, val peer: String) {
        val code get() = ch.code

        suspend fun send(go: Boolean, pairNotify: Boolean = false, box: Boolean = false): Boolean = withContext(Dispatchers.IO) {
            sock.use {
                if (!go) { w.println("CANCEL"); return@withContext false }
                w.println("DATA " + seal(ch, payload(pairNotify, box).toString().toByteArray(Charsets.UTF_8)))
                sock.soTimeout = 180_000
                (r.readLine() == "OK").also { ok ->
                    if (ok && pairNotify) {
                        sock.soTimeout = 3_000
                        val tv = runCatching { r.readLine() }.getOrNull()?.split(' ', limit = 3)?.takeIf { it.size >= 2 && it[0] == "TV" }
                        Notify.rememberTv(tv?.get(1).orEmpty(), tv?.getOrNull(2) ?: peer, sock.inetAddress.hostAddress ?: "")
                    }
                }
            }
        }

        fun close() { runCatching { sock.close() } }

        companion object {
            suspend fun connect(host: String, port: Int): Sender = withContext(Dispatchers.IO) {
                val s = Socket(); s.connect(InetSocketAddress(host, port), 8000); s.soTimeout = 20_000
                val r = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8)); val w = PrintWriter(s.getOutputStream(), true)
                val kp = keyPair(); w.println("HZ1 ${pub(kp)} ${Device.name()}")
                val hello = r.readLine()?.split(' ', limit = 3) ?: run { s.close(); error("Keine Antwort") }
                if (hello.size < 2 || hello[0] != "HZ1") { s.close(); error("Unbekannte Gegenstelle") }
                Sender(s, r, w, channel(kp, hello[1]), hello.getOrNull(2) ?: host)
            }
        }
    }

    /** Hauszentralen in the network that are waiting to receive. */
    class Finder(private val ctx: Context, private val onFound: (name: String, host: String, port: Int) -> Unit) {
        private val nsd = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
        private var listener: NsdManager.DiscoveryListener? = null

        fun start() {
            val l = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(t: String) {}
                override fun onDiscoveryStopped(t: String) {}
                override fun onStartDiscoveryFailed(t: String, e: Int) {}
                override fun onStopDiscoveryFailed(t: String, e: Int) {}
                override fun onServiceLost(i: NsdServiceInfo) {}
                @Suppress("DEPRECATION")
                override fun onServiceFound(i: NsdServiceInfo) {
                    nsd.resolveService(i, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(i: NsdServiceInfo, e: Int) {}
                        override fun onServiceResolved(i: NsdServiceInfo) {
                            val host = i.host?.hostAddress ?: return
                            onFound(i.serviceName, host, i.port)
                        }
                    })
                }
            }
            runCatching { nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, l); listener = l }
        }

        fun stop() { runCatching { listener?.let { nsd.stopServiceDiscovery(it) } }; listener = null }
    }
}
