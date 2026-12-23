package ch.rolfwalker.hauszentrale.sync

import ch.rolfwalker.hauszentrale.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * TV: what the paired phones last reported about themselves (battery, next alarm), per phone.
 * Only in memory; the phones report again with every battery change.
 */
object PhoneInfo {
    /** Kinds a box can switch off per phone ([Settings.notifyOff] holds "deviceId:kind"). */
    val KINDS = listOf("call" to "Anrufe", "msg" to "Nachrichten", "battery" to "Akku-Warnung", "alarm" to "Wecker in «Gute Nacht»")

    fun shows(deviceId: String, kind: String) = "$deviceId:$kind" !in Settings.notifyOff

    data class Battery(val name: String, val pct: Int, val at: Long)
    data class Alarm(val name: String, val ms: Long, val at: Long)

    private val _battery = MutableStateFlow<Map<String, Battery>>(emptyMap())
    val battery: StateFlow<Map<String, Battery>> = _battery
    private val _alarm = MutableStateFlow<Map<String, Alarm>>(emptyMap())
    val alarm: StateFlow<Map<String, Alarm>> = _alarm

    /** Returns true when the phone just became low (for a one-time card). */
    fun setBattery(id: String, name: String, pct: Int, low: Boolean): Boolean {
        val was = _battery.value.containsKey(id)
        _battery.value = if (low) _battery.value + (id to Battery(name, pct, System.currentTimeMillis())) else _battery.value - id
        return low && !was
    }

    fun setAlarm(id: String, name: String, ms: Long) {
        _alarm.value = if (ms > 0) _alarm.value + (id to Alarm(name, ms, System.currentTimeMillis())) else _alarm.value - id
    }

    /** Low phones reported within the last three hours, only those this box shows. */
    fun lowBatteries(): List<Battery> {
        val now = System.currentTimeMillis()
        return _battery.value.filter { (id, b) -> now - b.at < 3 * 3600_000L && shows(id, "battery") }.values.sortedBy { it.pct }
    }

    /** Alarms in the next 20 hours, only those this box shows. */
    fun nextAlarms(): List<Alarm> {
        val now = System.currentTimeMillis()
        return _alarm.value.filter { (id, a) -> a.ms > now && a.ms - now < 20 * 3600_000L && shows(id, "alarm") }.values.sortedBy { it.ms }
    }
}
