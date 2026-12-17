package ch.rolfwalker.hauszentrale.home

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/**
 * The robot's floor plan as it streams it over MQTT (biz/ topic, protocol 41) while it works.
 * Coordinates are grid pixels of [res] cm with the origin at [originX]/[originY] (cm), Y pointing up.
 */
class RobotMap(
    val w: Int, val h: Int, val res: Int, val originX: Int, val originY: Int,
    /** One byte per pixel: 0 unknown, 1 obstacle, 2 free, 3 carpet. */
    val px: ByteArray,
    /** Room id per pixel (0 = none), already aligned to [px]; null when the robot sent no room outline. */
    val rooms: ByteArray?,
    val dock: Pair<Int, Int>?,
)

data class RobotMapState(
    val map: RobotMap? = null,
    /** Robot position in cm and heading in rad*100, when known. */
    val pose: Triple<Int, Int, Int>? = null,
    /** Positions (cm) of the current run. */
    val trail: List<Pair<Int, Int>> = emptyList(),
    /** Epoch ms of the last map frame. */
    val at: Long = 0,
    val live: Boolean = false,
)

object RobotMaps {
    private const val TAG = "RobotMap"
    private val _state = MutableStateFlow(RobotMapState())
    val state: StateFlow<RobotMapState> = _state
    private lateinit var dir: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var mapFrame: ByteArray? = null
    private var roomFrame: ByteArray? = null
    private var stopAt = 0L

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "robotmap").apply { mkdirs() }
        scope.launch {
            runCatching {
                mapFrame = File(dir, "map.bin").takeIf { it.exists() }?.readBytes()
                roomFrame = File(dir, "rooms.bin").takeIf { it.exists() }?.readBytes()
                val trail = File(dir, "trail.txt").takeIf { it.exists() }?.readLines()?.mapNotNull { l -> l.split(',').takeIf { it.size == 2 }?.let { it[0].toInt() to it[1].toInt() } }.orEmpty()
                rebuild()?.let { m -> _state.value = _state.value.copy(map = m, trail = trail, pose = trail.lastOrNull()?.let { Triple(it.first, it.second, 0) }, at = File(dir, "map.bin").lastModified()) }
            }.onFailure { Log.w(TAG, "load", it) }
        }
    }

    /** Keep listening for [minutes] more (screen open or robot working). */
    fun listen(minutes: Int = 5) {
        stopAt = maxOf(stopAt, System.currentTimeMillis() + minutes * 60_000L)
        if (job?.isActive == true || !Eufy.configured) return
        job = scope.launch {
            var newRun = true
            while (isActive && System.currentTimeMillis() < stopAt) {
                val r = runCatching {
                    Eufy.listenBiz(until = { System.currentTimeMillis() >= stopAt }) { payload ->
                        runCatching { onBiz(payload, newRun).also { if (it) newRun = false } }.onFailure { Log.w(TAG, "frame", it) }
                    }
                }
                r.exceptionOrNull()?.let { Log.w(TAG, "listen: ${it.message}"); delay(20_000) }
            }
            _state.value = _state.value.copy(live = false)
        }
    }

    /** Returns true when a pose was taken (so the trail of a new run can start). */
    private fun onBiz(payload: ByteArray, newRun: Boolean): Boolean {
        val root = JSONObject(String(payload))
        val p = root.opt("payload").let { if (it is String) JSONObject(it) else it as? JSONObject } ?: return false
        val data = p.optJSONObject("data") ?: return false
        val hex = data.optString("data").takeIf { it.isNotEmpty() } ?: return false
        val raw = hexToBytes(hex)
        val body = delimited(raw) ?: return false
        val f = ProtoReader(body).fields()
        Log.d(TAG, "channel=${data.opt("channel_id")} bytes=${body.size} fields=${f.keys}")
        _state.value = _state.value.copy(live = true)
        when {
            // MapBackup: desc (1), map (2), rooms (3)
            (f[2]?.firstOrNull() as? ProtoReader)?.fields()?.let { isMap(it) } == true -> {
                mapFrame = (f[2]!!.first() as ProtoReader).bytes()
                (f[3]?.firstOrNull() as? ProtoReader)?.bytes()?.let { roomFrame = it }
                saveFrames(); publishMap()
            }
            isMap(f) -> { mapFrame = body; saveFrames(); publishMap() }
            isRoomOutline(f) -> { roomFrame = body; saveFrames(); publishMap() }
            body.size < 64 && f.keys == setOf(1) -> {
                val pose = f.msg(1) ?: return false
                val x = zz(pose.int(1) ?: 0); val y = zz(pose.int(2) ?: 0); val t = zz(pose.int(3) ?: 0)
                if (x == 0 && y == 0) return false
                val s = _state.value
                val trail = (if (newRun) emptyList() else s.trail).let { if (it.lastOrNull() == (x to y)) it else (it + (x to y)).takeLast(4000) }
                _state.value = s.copy(pose = Triple(x, y, t), trail = trail)
                runCatching { File(dir, "trail.txt").writeText(trail.joinToString("\n") { "${it.first},${it.second}" }) }
                return true
            }
        }
        return false
    }

    private fun isMap(f: Map<Int, List<Any>>) = f[4]?.firstOrNull() is ProtoReader && f.int(5) != null && f[6]?.firstOrNull() is ProtoReader
    private fun isRoomOutline(f: Map<Int, List<Any>>) = f.int(3) != null && f.int(4) != null && f[7]?.firstOrNull() is ProtoReader && f.int(8) != null

    private fun saveFrames() = runCatching {
        mapFrame?.let { File(dir, "map.bin").writeBytes(it) }
        roomFrame?.let { File(dir, "rooms.bin").writeBytes(it) }
    }

    private fun publishMap() { rebuild()?.let { _state.value = _state.value.copy(map = it, at = System.currentTimeMillis()) } }

    private fun rebuild(): RobotMap? {
        val m = mapFrame?.let { ProtoReader(it).fields() } ?: return null
        val info = m.msg(6) ?: return null
        val w = info.int(2)?.toInt() ?: return null; val h = info.int(3)?.toInt() ?: return null
        val res = (info.int(4)?.toInt() ?: 5).takeIf { it > 0 } ?: 5
        val origin = info.msg(5); val ox = zz(origin?.int(1) ?: 0); val oy = zz(origin?.int(2) ?: 0)
        val size = m.int(5)!!.toInt()
        val packed = (m[4]!!.first() as ProtoReader).bytes().let { if (it.size == size) it else lz4(it, size) }
        val px = ByteArray(w * h)
        for (i in 0 until minOf(w * h, packed.size * 4)) px[i] = ((packed[i / 4].toInt() ushr ((i % 4) * 2)) and 3).toByte()
        // dock: docks_v2 (10) {type, pose} or docks (6) Pose
        val dockPose = info[10]?.firstOrNull()?.let { (it as ProtoReader).fields().msg(2) } ?: info.msg(6)
        val dock = dockPose?.let { zz(it.int(1) ?: 0) to zz(it.int(2) ?: 0) }
        val rooms = roomFrame?.let { ProtoReader(it).fields() }?.let { ro ->
            runCatching {
                val rw = ro.int(3)!!.toInt(); val rh = ro.int(4)!!.toInt(); val rres = ro.int(5)?.toInt()?.takeIf { it > 0 } ?: res
                val rorg = ro.msg(6); val rox = zz(rorg?.int(1) ?: 0); val roy = zz(rorg?.int(2) ?: 0)
                val rsize = ro.int(8)!!.toInt()
                val rp = (ro[7]!!.first() as ProtoReader).bytes().let { if (it.size == rsize) it else lz4(it, rsize) }
                val dx = Math.round((ox - rox).toFloat() / rres); val dy = Math.round((oy - roy).toFloat() / rres)
                ByteArray(w * h).also { out ->
                    for (y in 0 until h) { val ry = y + dy; if (ry !in 0 until rh) continue
                        for (x in 0 until w) { val rx = x + dx; if (rx !in 0 until rw) continue
                            val id = (rp[ry * rw + rx].toInt() and 0xFF) ushr 2
                            if (id in 1..31) out[y * w + x] = id.toByte()
                        }
                    }
                }
            }.getOrNull()
        }
        return RobotMap(w, h, res, ox, oy, px, rooms, dock)
    }

    private fun zz(n: Long): Int = ((n ushr 1) xor -(n and 1)).toInt()

    private fun delimited(raw: ByteArray): ByteArray? {
        var pos = 0; var shift = 0; var len = 0L
        while (pos < raw.size) { val v = raw[pos++].toInt() and 0xFF; len = len or ((v and 0x7F).toLong() shl shift); if (v and 0x80 == 0) break; shift += 7 }
        if (len <= 0 || pos + len > raw.size) return null
        return raw.copyOfRange(pos, pos + len.toInt())
    }

    private fun hexToBytes(s: String) = ByteArray(s.length / 2) { ((Character.digit(s[it * 2], 16) shl 4) or Character.digit(s[it * 2 + 1], 16)).toByte() }

    /** One LZ4 block. */
    private fun lz4(src: ByteArray, size: Int): ByteArray {
        require(size in 0..16_000_000)
        val out = ByteArray(size); var o = 0; var p = 0
        fun len(start: Int): Int { var v = start; if (v == 15) while (p < src.size) { val e = src[p++].toInt() and 0xFF; v += e; if (e != 255) break }; return v }
        while (p < src.size) {
            val token = src[p++].toInt() and 0xFF
            val lit = len(token ushr 4)
            require(p + lit <= src.size && o + lit <= size)
            System.arraycopy(src, p, out, o, lit); p += lit; o += lit
            if (p >= src.size) break
            val off = (src[p].toInt() and 0xFF) or ((src[p + 1].toInt() and 0xFF) shl 8); p += 2
            val m = len(token and 15) + 4
            require(off in 1..o && o + m <= size)
            repeat(m) { out[o] = out[o - off]; o++ }
        }
        require(o == size) { "LZ4 size" }
        return out
    }
}
