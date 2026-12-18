package ch.rolfwalker.hauszentrale.home

import android.content.Context
import ch.rolfwalker.hauszentrale.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** One person and whether one of their devices is in the home network. */
data class Person(val name: String, val macs: List<String>, val home: Boolean, val since: Long)

/**
 * Who is at home, from the Fritzbox device list (refreshed every 5 minutes): a person is at home while one of their
 * devices is active. Leaving needs two refreshes in a row without any device, since phones drop out of the WLAN now
 * and then while asleep. Arrivals can be noted on the TV.
 */
object Presence {
    private val _state = MutableStateFlow<List<Person>>(emptyList())
    val state: StateFlow<List<Person>> = _state
    private var lastHostsAt = 0L
    private val misses = mutableMapOf<String, Int>()

    /** Name → device MACs, from [Settings.people]. */
    fun assignments(): Map<String, List<String>> =
        Settings.people.mapNotNull { e -> e.split('|').takeIf { it.size == 2 }?.let { it[0] to it[1].uppercase() } }.groupBy({ it.first }, { it.second })

    fun owner(mac: String): String? = assignments().entries.firstOrNull { mac.uppercase() in it.value }?.key

    /** Gives a device to a person (null: to nobody). */
    fun assign(mac: String, name: String?) {
        val m = mac.uppercase()
        val rest = Settings.people.filterNot { it.substringAfter('|').uppercase() == m }
        Settings.people = if (name.isNullOrBlank()) rest else rest + "${name.trim().replace(Regex("[|,]"), " ").take(30)}|$m"
        lastHostsAt = 0
    }

    /** After each network poll; only does something when the device list is new. */
    fun update(ctx: Context, hosts: List<NetHost>, hostsAt: Long) {
        val people = assignments()
        if (people.isEmpty()) { _state.value = emptyList(); return }
        if (hostsAt == lastHostsAt && _state.value.map { it.name }.toSet() == people.keys) return
        val fresh = hostsAt != lastHostsAt
        lastHostsAt = hostsAt
        val prefs = ctx.getSharedPreferences("presence", Context.MODE_PRIVATE)
        val active = hosts.filter { it.active }.map { it.mac.uppercase() }.toSet()
        val now = System.currentTimeMillis()
        val edit = prefs.edit()
        _state.value = people.map { (name, macs) ->
            val wasHome = prefs.getBoolean("home_$name", false)
            val seen = macs.any { it in active }
            if (seen) misses[name] = 0 else if (fresh) misses[name] = (misses[name] ?: 0) + 1
            val home = seen || (wasHome && (misses[name] ?: 0) < 2)
            var since = prefs.getLong("since_$name", now)
            if (home != wasHome || !prefs.contains("home_$name")) {
                since = now
                edit.putBoolean("home_$name", home).putLong("since_$name", now)
                if (home && prefs.contains("home_$name")) note(ctx, name)
            }
            Person(name, macs, home, since)
        }.sortedWith(compareByDescending<Person> { it.home }.thenBy { it.name.lowercase() })
        edit.apply()
    }

    private fun note(ctx: Context, name: String) {
        if (!Settings.presenceNotes || !Settings.overlay) return
        if (!ch.rolfwalker.hauszentrale.system.Device.isTv(ctx) || !ch.rolfwalker.hauszentrale.system.Device.canDrawOverlays(ctx)) return
        ch.rolfwalker.hauszentrale.system.WarningOverlay.presence(ctx, name)
    }
}
