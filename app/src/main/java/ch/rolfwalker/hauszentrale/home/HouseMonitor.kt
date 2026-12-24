package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.system.Alerts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDateTime

enum class Source { PROXMOX, SYNOLOGY, NETWORK, ROBOT }

data class Alert(val key: String, val source: Source, val title: String, val detail: String, val since: LocalDateTime, val guestKey: String? = null)

/** Result of the last poll of one system: data, or an error text, or not set up. */
data class Part<T>(val data: T? = null, val error: String? = null, val configured: Boolean = false, val at: LocalDateTime? = null)

/** One Proxmox or Backup Server with its last answer; only the part of its kind is used. */
data class ServerState(val server: Server, val pve: Part<ProxmoxStatus> = Part(), val pbs: Part<PbsStatus> = Part()) {
    val error get() = if (server.isPbs) pbs.error else pve.error
    val loaded get() = if (server.isPbs) pbs.data != null else pve.data != null
    val at get() = if (server.isPbs) pbs.at else pve.at
}

data class House(
    /** All set up Proxmox and Backup Servers, the first Proxmox first. */
    val servers: List<ServerState> = emptyList(),
    val synology: Part<SynologyStatus> = Part(),
    val network: Part<NetStatus> = Part(),
    val robot: Part<RobotStatus> = Part(),
    /** Text of a robot command being sent, or its error. */
    val robotBusy: String? = null,
    /** Throughput samples (down, up in bytes/s), oldest first, one every 10 s. */
    val traffic: List<Pair<Long, Long>> = emptyList(),
    val weather: Weather? = null,
    val alerts: List<Alert> = emptyList(),
    val updatedAt: LocalDateTime? = null,
    /** Guest id → progress text of a running power action. */
    val busy: Map<String, String> = emptyMap(),
) {
    val pves get() = servers.filter { !it.server.isPbs }
    val pbss get() = servers.filter { it.server.isPbs }
    val guests get() = pves.flatMap { it.pve.data?.guests.orEmpty() }

    /** All Proxmox together for the summaries; null while none has answered. */
    val pveTotal: ProxmoxStatus? get() = pves.mapNotNull { it.pve.data }.takeIf { it.isNotEmpty() }?.let { l ->
        ProxmoxStatus(l.flatMap { it.nodes }, l.flatMap { it.guests }, l.flatMap { it.storages })
    }
}

/**
 * Polls Proxmox and Synology every minute and the weather every 15 minutes while someone needs it
 * (the launcher on screen or the monitor service), and turns the state into warnings.
 */
object HouseMonitor {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(House())
    val state: StateFlow<House> = _state

    private var job: Job? = null
    private var users = 0
    private var weatherAt = 0L
    private val serverFailures = mutableMapOf<String, Int>()
    private val alertSince = mutableMapOf<String, LocalDateTime>()
    private val announced = mutableSetOf<String>()
    private lateinit var app: Context

    fun init(ctx: Context) { app = ctx.applicationContext }

    @Synchronized fun acquire() {
        users++
        if (job?.isActive != true) job = scope.launch { loop() }
    }

    @Synchronized fun release() {
        users = (users - 1).coerceAtLeast(0)
        if (users == 0) { job?.cancel(); job = null }
    }

    @Volatile private var extraNow = false

    fun refreshNow(weatherToo: Boolean = false, all: Boolean = false) {
        if (weatherToo) weatherAt = 0
        if (all) extraNow = true
        scope.launch { poll() }
    }

    private suspend fun loop() = kotlinx.coroutines.coroutineScope {
        launch { while (isActive) { pollNetwork(); delay(10_000) } }
        launch { while (isActive) { pollRates(); delay(1_000) } }
        launch { while (isActive) { pollRobot(); delay(if (_state.value.robot.data?.state in activeStates) 15_000 else 45_000) } }
        while (isActive) {
            poll()
            delay(60_000)
        }
    }

    private var netFailures = 0
    private val netLock = kotlinx.coroutines.sync.Mutex()

    /** Fritzbox every 10 s (cheap; the device list is refreshed only every 5 minutes). */
    suspend fun pollNetwork() = netLock.withLockSafe {
        val now = LocalDateTime.now()
        val part = if (!Fritz.configured) Part() else runCatching { Fritz.status() }.fold(
            { netFailures = if (it.connected) 0 else netFailures + 1; Part(it, null, true, now) },
            { netFailures++; Part(_state.value.network.data, it.message ?: "Fritzbox nicht erreichbar", true, _state.value.network.at) },
        )
        val traffic = part.data?.takeIf { part.error == null }?.let { (_state.value.traffic + (it.downRate to it.upRate)).takeLast(60) } ?: _state.value.traffic
        publish(_state.value.copy(network = part, traffic = traffic))
        if (::app.isInitialized) part.data?.takeIf { part.error == null }?.let { runCatching { Presence.update(app, it.hosts, it.hostsAt) } }
    }

    /** WAN rate samples (epoch ms, down, up) of the last minutes, for the live traffic curve. Separate from [state] so it can tick every second cheaply. */
    data class RateSample(val t: Long, val down: Long, val up: Long)
    private val _rates = kotlinx.coroutines.flow.MutableStateFlow<List<RateSample>>(emptyList())
    val rates: kotlinx.coroutines.flow.StateFlow<List<RateSample>> = _rates

    private suspend fun pollRates() {
        if (!Fritz.configured) return
        val (d, u) = runCatching { Fritz.rates() }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        val list = _rates.value
        val last = list.lastOrNull()
        // the Fritzbox refreshes its rates every few seconds: keep a sample only when they changed (or as a heartbeat)
        if (last != null && last.down == d && last.up == u && now - last.t < 8_000) return
        _rates.value = (list + RateSample(now, d, u)).filter { now - it.t < 200_000 }
    }

    @Synchronized private fun publish(next: House) {
        val alerts = evaluate(next)
        _state.value = next.copy(alerts = alerts)
        runCatching { History.note(next) }
        if (::app.isInitialized) runCatching { WeekReport.noteAlerts(app, alerts); WeekReport.tick(app, _state.value) }
        announce(alerts)
    }

    fun refreshNetwork() { scope.launch { pollNetwork() } }

    private val activeStates = setOf(RobotState.CLEANING, RobotState.RETURNING, RobotState.WASHING, RobotState.MAPPING, RobotState.REMOTE)
    private var robotFailures = 0
    private val robotLock = kotlinx.coroutines.sync.Mutex()

    /** Eufy cloud: every 45 s, every 15 s while the robot is working. */
    suspend fun pollRobot() = robotLock.withLockSafe {
        val now = LocalDateTime.now()
        val part = if (!Eufy.configured) Part() else runCatching { Eufy.status() }.fold(
            { robotFailures = 0; Part(it, null, true, now) },
            { robotFailures++; Part(_state.value.robot.data, it.message ?: "Eufy nicht erreichbar", true, _state.value.robot.at) },
        )
        val before = _state.value.robot.data?.state
        publish(_state.value.copy(robot = part))
        part.data?.let { noteRobot(before, it) }
        // while the robot works, listen to its map stream (live map; the last one stays for later)
        if (part.data?.state in activeStates) RobotMaps.listen(3)
    }

    fun refreshRobot() { scope.launch { pollRobot() } }

    /** Card on the TV when the robot changes what it does; not for the first status after start, nor for "unknown". */
    private fun noteRobot(current: RobotState?, r: RobotStatus) {
        if (!::app.isInitialized) return
        // the last state survives restarts and updates, so a change during one is still reported
        val prefs = app.getSharedPreferences("robotNote", Context.MODE_PRIVATE)
        val before = current ?: prefs.getString("state", null)?.let { n -> RobotState.entries.firstOrNull { it.name == n } }
        if (r.state != RobotState.UNKNOWN) prefs.edit().putString("state", r.state.name).apply()
        android.util.Log.i("HzRobot", "Zustand ${before?.name} -> ${r.state.name}")
        if (before == null || before == r.state || r.state == RobotState.UNKNOWN || before == RobotState.UNKNOWN) return
        // quiet transitions in the station (Lädt ↔ In der Station ↔ Bereit ↔ Schläft)
        val idle = setOf(RobotState.CHARGING, RobotState.DOCKED, RobotState.STANDBY, RobotState.SLEEP)
        if (before in idle && r.state in idle) return
        if (!::app.isInitialized || !Settings.robotNotes || !Settings.overlay) return
        if (app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK).not()) return
        if (!ch.rolfwalker.hauszentrale.system.Device.canDrawOverlays(app)) return
        val detail = listOfNotNull(
            "vorher: ${before.label}",
            r.battery?.let { "Akku $it %" },
            r.errors.firstOrNull()?.let { Eufy.errorText(it) },
        ).joinToString(" · ")
        android.util.Log.i("HzRobot", "Einblendung: ${r.state.label}")
        ch.rolfwalker.hauszentrale.system.WarningOverlay.robot(app, r.name, r.state.label, detail, r.state == RobotState.FAULT)
    }

    fun robotCommand(cmd: RobotCommand, arg: Int = 0, rooms: List<Int> = emptyList()) {
        scope.launch {
            publish(_state.value.copy(robotBusy = "${cmd.label} …"))
            val err = runCatching { Eufy.send(cmd, arg, rooms, _state.value.robot.data?.mapId ?: 0) }.exceptionOrNull()
            publish(_state.value.copy(robotBusy = err?.let { it.message ?: "Fehlgeschlagen" }))
            delay(4000)
            pollRobot()
            if (err == null) publish(_state.value.copy(robotBusy = null))
            else { delay(8000); publish(_state.value.copy(robotBusy = null)) }
        }
    }

    fun setGuestWifi(on: Boolean, onError: (String) -> Unit) {
        scope.launch {
            runCatching { Fritz.setGuestWifi(on) }.onFailure { onError(it.message ?: "Fehlgeschlagen") }
            delay(1500)
            pollNetwork()
        }
    }

    private val pollLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun poll() = pollLock.withLockSafe {
        val now = LocalDateTime.now()
        var s = _state.value

        if (System.currentTimeMillis() - weatherAt > 10 * 60_000) {
            val t0 = System.currentTimeMillis()
            runCatching { WeatherApi.load() }.onSuccess {
                s = s.copy(weather = it); weatherAt = System.currentTimeMillis()
                // show it at once: calendar, mountains, Proxmox and Synology below can take long
                _state.value = _state.value.copy(weather = it)
                android.util.Log.i("HzWeather", "geladen in ${System.currentTimeMillis() - t0} ms")
            }.onFailure { android.util.Log.w("HzWeather", "nach ${System.currentTimeMillis() - t0} ms: ${it.message}") }
        }
        if (::app.isInitialized) runCatching { Waste.tick(app) }
        if (::app.isInitialized) runCatching { Birthdays.tick(app) }
        if (::app.isInitialized) runCatching { Agenda.tick(app) }
        if (::app.isInitialized) runCatching { Mountains.tick(app) }
        runCatching { ShiftArt.tick() }

        // side by side: a server that is switched off must not hold up the others
        val fresh = extraNow; extraNow = false
        val before = s.servers.associateBy { it.server.id }
        val polled = kotlinx.coroutines.coroutineScope {
            Servers.configured().map { sv -> async { pollServer(sv, before[sv.id]?.takeIf { it.server.kind == sv.kind && it.server.url == sv.url }, fresh, now) } }.awaitAll()
        }
        s = s.copy(
            servers = polled,
            synology = if (!Synology.configured) Part() else runCatching { Synology.status() }.fold(
                { Part(it, null, true, now) },
                { Synology.logout(); Part(s.synology.data, it.message ?: "Nicht erreichbar", true, s.synology.at) },
            ),
            updatedAt = now,
        )
        // clear progress of power actions once Proxmox reports the new state
        s = s.copy(busy = s.busy.filterKeys { id -> s.guests.none { g -> g.uid == id && g.status != busyFrom[id] } })

        // the network part is owned by pollNetwork(); keep the newest one
        publish(s.copy(network = _state.value.network, traffic = _state.value.traffic, robot = _state.value.robot, robotBusy = _state.value.robotBusy))
    }

    private fun reason(e: Throwable) = when (e) {
        is java.net.ConnectException, is java.net.SocketTimeoutException, is java.net.NoRouteToHostException -> "Keine Verbindung"
        is java.net.UnknownHostException -> "Adresse nicht gefunden"
        else -> generateSequence(e) { it.cause }.last().message ?: "Nicht erreichbar"
    }

    private suspend fun pollServer(sv: Server, old: ServerState?, fresh: Boolean, now: LocalDateTime): ServerState {
        fun due(at: Long?) = fresh || at == null || System.currentTimeMillis() - at > 10 * 60_000
        val st = if (sv.isPbs) {
            val x = old?.pbs?.data?.extra
            runCatching { val api = Pbs(sv); val d = api.status(); d.copy(extra = if (due(x?.at)) api.extra(d) else x) }.fold(
                { ServerState(sv, pbs = Part(it, null, true, now)) },
                { ServerState(sv, pbs = Part(old?.pbs?.data, reason(it), true, old?.pbs?.at)) },
            )
        } else {
            val x = old?.pve?.data?.extra
            runCatching { val api = Pve(sv); val d = api.status(); d.copy(extra = if (due(x?.at)) runCatching { api.extra(d) }.getOrNull() ?: x else x) }.fold(
                { ServerState(sv, pve = Part(it, null, true, now)) },
                { ServerState(sv, pve = Part(old?.pve?.data, reason(it), true, old?.pve?.at)) },
            )
        }
        synchronized(serverFailures) { serverFailures[sv.id] = if (st.error == null) 0 else (serverFailures[sv.id] ?: 0) + 1 }
        return st
    }

    private suspend fun <T> kotlinx.coroutines.sync.Mutex.withLockSafe(block: suspend () -> T): T? =
        if (tryLock()) try { block() } finally { unlock() } else null

    private fun evaluate(s: House): List<Alert> {
        val out = mutableListOf<Alert>()
        val now = LocalDateTime.now()
        fun add(key: String, src: Source, title: String, detail: String, guest: String? = null) {
            out += Alert(key, src, title, detail, alertSince.getOrPut(key) { now }, guest)
        }
        val warnAt = Settings.storageWarnPercent

        s.servers.forEach { st ->
            val sv = st.server
            val err = st.error
            if (err != null && sv.warnDown && (serverFailures[sv.id] ?: 0) >= 2) add(if (sv.isMain) "pve-down" else "pve-down-${sv.id}", Source.PROXMOX, "${sv.name} nicht erreichbar", err)
            // a server that is off now and then: its old data must not keep warning either
            if (err != null && !sv.warnDown) return@forEach
            val k = if (sv.isMain) "" else sv.id + "-"
            st.pve.data?.let { px ->
                px.nodes.filter { !it.online }.forEach { add("pve-node-$k${it.name}", Source.PROXMOX, "Knoten ${it.name} offline", sv.name) }
                // remember guests that run; a remembered one that stops is a warning until it runs again or is acknowledged
                val running = px.guests.filter { it.running }.map { it.key }.toSet()
                if (running.isNotEmpty() && !running.all { it in Settings.expectedRunning }) Settings.expectedRunning = Settings.expectedRunning + running
                px.guests.filter { !it.running && it.key in Settings.expectedRunning && busyFrom[it.uid] == null }.forEach {
                    add("pve-guest-${it.key}", Source.PROXMOX, "${it.kind} ${it.name} gestoppt", "${sv.name} · ${it.node}", it.key)
                }
                px.storages.filter { it.percent >= warnAt }.forEach {
                    add("pve-store-$k${it.node}-${it.name}", Source.PROXMOX, "Speicher ${it.name} ${it.percent.toInt()} % voll", "${sv.name} · ${it.node}")
                }
                px.extra?.let { x ->
                    x.lastBackupTask?.takeIf { it.failed }?.let {
                        add("pve-bkp-$k${it.node}-${it.start}", Source.PROXMOX, "Backup fehlgeschlagen", "${sv.name} · ${it.node} · ${it.status}")
                    }
                    // a guest in a backup job whose newest backup is older than 3 days
                    val old = System.currentTimeMillis() / 1000 - 3 * 86_400
                    px.guests.filter { x.inJob(it.vmid) && (x.lastBackup[it.vmid] ?: 0) in 1 until old }.forEach {
                        val days = (System.currentTimeMillis() / 1000 - x.lastBackup.getValue(it.vmid)) / 86_400
                        add("pve-bkp-old-$k${it.vmid}", Source.PROXMOX, "Backup von ${it.name} ist $days Tage alt", "${sv.name} · Backup")
                    }
                    x.disks.filter { !it.healthy }.forEach { add("pve-disk-$k${it.node}-${it.dev}", Source.PROXMOX, "Disk ${it.dev}: SMART ${it.health}", "${sv.name} · ${it.node}") }
                    x.pools.filter { !it.healthy }.forEach { add("pve-zfs-$k${it.node}-${it.name}", Source.PROXMOX, "ZFS ${it.name}: ${it.health}", "${sv.name} · ${it.node}") }
                }
            }
            st.pbs.data?.let { b ->
                b.stores.forEach { d ->
                    if (d.error != null) add("pbs-err-$k${d.name}", Source.PROXMOX, "Datenspeicher ${d.name} gestört", "${sv.name} · ${d.error}")
                    else if (d.percent >= warnAt) add("pbs-store-$k${d.name}", Source.PROXMOX, "Datenspeicher ${d.name} ${d.percent.toInt()} % voll", sv.name)
                }
                b.extra?.broken?.forEach { add("pbs-task-$k${it.type}-${it.id}-${it.start}", Source.PROXMOX, "${Pbs.taskName(it.type)} fehlgeschlagen", "${sv.name} · ${it.id} · ${it.status}") }
            }
        }
        s.synology.takeIf { it.configured }?.let { p ->
            if (p.error != null) add("syn-down", Source.SYNOLOGY, "Synology nicht erreichbar", p.error)
            p.data?.let { syn ->
                syn.volumes.filter { !it.healthy }.forEach { add("syn-vol-${it.name}", Source.SYNOLOGY, "${it.name}: ${statusText(it.status)}", "Synology") }
                syn.volumes.filter { it.percent >= warnAt }.forEach { add("syn-full-${it.name}", Source.SYNOLOGY, "${it.name} ${it.percent.toInt()} % voll", "Synology") }
                syn.disks.filter { !it.healthy }.forEach { add("syn-disk-${it.name}", Source.SYNOLOGY, "${it.name}: ${statusText(it.status)}", "Synology · Disk") }
                if (syn.tempWarn) add("syn-temp", Source.SYNOLOGY, "Synology zu warm" + (syn.sysTemp?.let { " ($it °C)" } ?: ""), "Synology")
                syn.disks.filter { (it.temp ?: 0) >= 60 }.forEach { add("syn-dtemp-${it.name}", Source.SYNOLOGY, "${it.name} ${it.temp} °C", "Synology · Disk") }
                syn.backups.forEach { b ->
                    val partial = b.result.contains("partial", true)
                    if (b.failed) add("syn-bkp-${b.name}", Source.SYNOLOGY, "Backup «${b.name}» " + if (partial) "nur teilweise" else "fehlgeschlagen", "Hyper Backup" + (b.error?.let { " · $it" } ?: ""))
                    if (b.stale) add("syn-bkp-old-${b.name}", Source.SYNOLOGY, "Backup «${b.name}» ist ${b.ageDays} Tage alt", "Hyper Backup")
                }
            }
        }
        s.network.takeIf { it.configured }?.let { p ->
            if (p.error != null && netFailures >= 2) add("net-fritz", Source.NETWORK, "Fritzbox nicht erreichbar", p.error)
            else if (p.data != null && !p.data.connected && netFailures >= 2) add("net-down", Source.NETWORK, "Internet unterbrochen", "Fritzbox · ${p.data.status}")
        }
        s.robot.takeIf { it.configured }?.let { p ->
            if (p.error != null && robotFailures >= 3) add("robot-cloud", Source.ROBOT, "Wischroboter nicht erreichbar", p.error)
            p.data?.let { r ->
                r.parts.filter { it.remainingPercent <= 0.0 && it.life >= 180 }.forEach {
                    add("robot-part-${it.name}", Source.ROBOT, "${it.name} ersetzen", "Wischroboter · Verschleissteil")
                }
                r.errors.firstOrNull()?.let { add("robot-err-$it", Source.ROBOT, "${r.name}: ${Eufy.errorText(it)}", "Wischroboter · Fehler $it") }
                    ?: if (r.state == RobotState.FAULT) add("robot-fault", Source.ROBOT, "${r.name}: Störung", "Wischroboter") else Unit
            }
        }
        alertSince.keys.retainAll(out.map { it.key }.toSet())
        announced.retainAll(out.map { it.key }.toSet())
        return out
    }

    private fun statusText(s: String) = when (s.lowercase()) {
        "degraded" -> "beeinträchtigt"
        "crashed" -> "abgestürzt"
        "warning" -> "Warnung"
        "failing" -> "fällt aus"
        "repairing" -> "wird repariert"
        else -> s
    }

    /** Warnings for the summaries (chip at the top, status bar, screensaver, cards): Synology only if wanted. */
    fun shown(alerts: List<Alert>) = alerts.filter { Settings.statusSynology || it.source != Source.SYNOLOGY }

    private fun announce(alerts: List<Alert>) {
        val fresh = shown(alerts).filter { it.key !in announced }
        if (fresh.isEmpty()) return
        announced += fresh.map { it.key }
        Alerts.show(app, fresh)
    }

    /** "Stopped on purpose": no warning for this guest until it runs again. */
    fun acknowledge(alert: Alert) {
        alert.guestKey?.let { Settings.expectedRunning = Settings.expectedRunning - it }
        _state.value = _state.value.copy(alerts = _state.value.alerts.filter { it.key != alert.key })
        refreshNow()
    }

    private val busyFrom = mutableMapOf<String, String>()

    fun power(guest: PveGuest, action: PowerAction, onError: (String) -> Unit) {
        busyFrom[guest.uid] = guest.status
        _state.value = _state.value.copy(busy = _state.value.busy + (guest.uid to action.progress))
        scope.launch {
            runCatching { Pve(Servers.configured().first { it.id == guest.server && !it.isPbs }).power(guest, action) }.onFailure {
                busyFrom.remove(guest.uid)
                _state.value = _state.value.copy(busy = _state.value.busy - guest.uid)
                onError(it.message ?: "Aktion fehlgeschlagen")
                return@launch
            }
            if (action == PowerAction.START) Settings.expectedRunning = Settings.expectedRunning + guest.key
            if (action == PowerAction.SHUTDOWN || action == PowerAction.STOP) Settings.expectedRunning = Settings.expectedRunning - guest.key
            // follow the change quickly, then fall back to the normal rhythm
            repeat(12) {
                delay(5_000)
                poll()
                if (guest.uid !in _state.value.busy) { busyFrom.remove(guest.uid); return@launch }
            }
            busyFrom.remove(guest.uid)
            _state.value = _state.value.copy(busy = _state.value.busy - guest.uid)
        }
    }
}
