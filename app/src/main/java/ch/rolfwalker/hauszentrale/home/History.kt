package ch.rolfwalker.hauszentrale.home

import android.content.Context
import java.io.File

/**
 * Hourly values of the homelab (storage use, temperatures, load), 30 days, kept on the device only
 * (files folder, «history.csv»: hour|key|value). One value per key and hour.
 */
object History {
    const val DAYS = 30
    private const val KEEP_H = DAYS * 24L
    private lateinit var file: File
    private val data = mutableMapOf<String, java.util.TreeMap<Long, Double>>()
    @Volatile private var loaded = false

    fun init(ctx: Context) { file = File(ctx.filesDir, "history.csv") }

    @Synchronized private fun ensure() {
        if (loaded || !::file.isInitialized) return
        loaded = true
        runCatching {
            if (file.exists()) file.forEachLine { l ->
                val f = l.split('|'); if (f.size == 3) f[0].toLongOrNull()?.let { h -> f[2].toDoubleOrNull()?.let { v -> data.getOrPut(f[1]) { java.util.TreeMap() }[h] = v } }
            }
        }
    }

    private fun hourNow() = System.currentTimeMillis() / 3_600_000L

    /** Notes the values of this hour (the first value of an hour counts); writes the file once per new hour. */
    @Synchronized fun record(values: Map<String, Double>) {
        if (!::file.isInitialized || values.isEmpty()) return
        ensure()
        val h = hourNow()
        var added = false
        values.forEach { (k, v) -> val m = data.getOrPut(k) { java.util.TreeMap() }; if (!m.containsKey(h)) { m[h] = v; added = true } }
        if (!added) return
        val from = h - KEEP_H
        data.values.forEach { it.headMap(from).clear() }
        data.entries.removeAll { it.value.isEmpty() }
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.bufferedWriter().use { w -> data.forEach { (k, m) -> m.forEach { (hh, v) -> w.write("$hh|$k|${"%.2f".format(java.util.Locale.ROOT, v)}\n") } } }
            tmp.renameTo(file)
        }
    }

    /** The series of [key]: (epoch ms, value), oldest first. */
    @Synchronized fun series(key: String): List<Pair<Long, Double>> { ensure(); return data[key]?.map { it.key * 3_600_000L to it.value }.orEmpty() }

    @Synchronized fun keys(prefix: String): List<String> { ensure(); return data.keys.filter { it.startsWith(prefix) }.sorted() }

    /** Days until a rising percentage reaches 100, from the trend of the last [days] days; null when it does not rise. */
    fun daysToFull(s: List<Pair<Long, Double>>, days: Int = 14): Int? {
        val from = System.currentTimeMillis() - days * 86_400_000L
        val p = s.filter { it.first >= from }
        if (p.size < 24) return null
        val xs = p.map { (it.first - p.first().first) / 86_400_000.0 }; val ys = p.map { it.second }
        val mx = xs.average(); val my = ys.average()
        val num = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) }; val den = xs.sumOf { (it - mx) * (it - mx) }
        if (den <= 0) return null
        val slope = num / den
        if (slope <= 0.02) return null
        val left = (100 - ys.last()) / slope
        return if (left in 0.0..3650.0) left.toInt() else null
    }

    fun prefix(s: Server) = if (s.isMain) "pve." else "srv.${s.id}."

    /** What the monitor saw: Synology volumes and temperatures, Proxmox storages and node load. */
    fun note(h: House) {
        val v = mutableMapOf<String, Double>()
        h.synology.data?.let { s ->
            s.volumes.forEach { v["syn.vol.${it.name}"] = it.percent }
            s.sysTemp?.let { v["syn.temp.System"] = it.toDouble() }
            s.disks.forEach { d -> d.temp?.let { v["syn.temp.${d.name}"] = it.toDouble() } }
            s.cpu?.let { v["syn.load.CPU"] = it.toDouble() }
        }
        // first Proxmox: "pve.vol."/"pve.load." as ever; further servers: "srv.<id>.vol."/"srv.<id>.load."
        h.pbss.filter { it.pbs.error == null }.forEach { st -> st.pbs.data?.let { b ->
            b.stores.filter { it.total > 0 }.forEach { v["${prefix(st.server)}vol.${it.name}"] = it.percent }
            b.node?.let { n -> v["${prefix(st.server)}load.CPU"] = n.cpu * 100; if (n.maxMem > 0) v["${prefix(st.server)}load.RAM"] = n.mem * 100.0 / n.maxMem }
        } }
        h.pves.filter { it.pve.error == null }.forEach { st -> st.pve.data?.let { p ->
            val k = prefix(st.server)
            p.storages.filter { !it.shared || p.nodes.firstOrNull()?.name == it.node }.forEach { v["${k}vol.${it.node} ${it.name}"] = it.percent }
            p.nodes.filter { it.online }.forEach { n ->
                v["${k}load.${n.name} CPU"] = n.cpu * 100
                if (n.maxMem > 0) v["${k}load.${n.name} RAM"] = n.mem * 100.0 / n.maxMem
            }
        } }
        record(v)
    }
}
