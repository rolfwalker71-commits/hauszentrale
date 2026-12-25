package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeAssistantParseTest {
    private val body = """
    [
      {"entity_id":"sensor.pixel_8_battery_level","state":"34","attributes":{"friendly_name":"Pixel 8 Akkustand","unit_of_measurement":"%"},"last_updated":"2026-12-23T17:00:00+00:00"},
      {"entity_id":"sensor.pixel_8_battery_state","state":"discharging","attributes":{}},
      {"entity_id":"sensor.pixel_8_next_alarm","state":"2026-12-24T03:30:00+00:00","attributes":{}},
      {"entity_id":"sensor.pixel_8_wifi_connection","state":"Walker","attributes":{}},
      {"entity_id":"sensor.galaxy_battery_level","state":"80","attributes":{"friendly_name":"Galaxy Battery Level"}},
      {"entity_id":"sensor.galaxy_battery_state","state":"charging","attributes":{}},
      {"entity_id":"sensor.galaxy_next_alarm","state":"unavailable","attributes":{}},
      {"entity_id":"sensor.galaxy_wifi_connection","state":"<not connected>","attributes":{}},
      {"entity_id":"sensor.door_battery_level","state":"90","attributes":{"friendly_name":"Tür Batterie"}}
    ]
    """

    @Test fun phones() {
        val l = HomeAssistant.parse(body)
        assertEquals(listOf("Galaxy", "Pixel 8"), l.map { it.name })
        val px = l.first { it.id == "pixel_8" }
        assertEquals(34, px.battery); assertEquals("Walker", px.wifi); assertEquals(false, px.charging)
        assertEquals(java.time.Instant.parse("2026-12-24T03:30:00Z"), px.nextAlarm)
        val g = l.first { it.id == "galaxy" }
        assertEquals(true, g.charging); assertNull(g.wifi); assertNull(g.nextAlarm)
    }

    @Test fun chargingFacts() {
        fun phone(state: String, power: String, rest: String) = HomeAssistant.parse("""[
          {"entity_id":"sensor.g_battery_level","state":"39","attributes":{"friendly_name":"G Battery level"}},
          {"entity_id":"sensor.g_battery_state","state":"$state","attributes":{}},
          {"entity_id":"binary_sensor.g_is_charging","state":"on","attributes":{}},
          {"entity_id":"sensor.g_charger_type","state":"ac","attributes":{}},
          {"entity_id":"sensor.g_battery_power","state":"$power","attributes":{}},
          {"entity_id":"sensor.g_remaining_charge_time","state":"$rest","attributes":{},"last_updated":"2026-12-25T22:00:00+00:00","last_reported":"2026-12-25T22:10:00+00:00"}]""").single()
        val c = phone("charging", "26.23", "56")
        assertEquals(26.23, c.watts!!, 0.001); assertEquals("ac", c.chargerType)
        assertEquals(java.time.Instant.parse("2026-12-25T23:06:00Z"), c.fullAt)
        val d = phone("discharging", "-3.01", "0")
        assertEquals(3.01, d.watts!!, 0.001); assertNull(d.fullAt)
        assertNull(phone("discharging", "26.23", "0").watts)
        assertEquals(true, phone("unknown", "26.23", "56").charging)
    }

    @Test fun alarmOrigin() {
        fun phone(pkg: String) = HomeAssistant.parse("""[
          {"entity_id":"sensor.g_battery_level","state":"39","attributes":{"friendly_name":"G Battery level"}},
          {"entity_id":"sensor.g_battery_state","state":"charging","attributes":{}},
          {"entity_id":"sensor.g_next_alarm","state":"2026-12-26T10:15:00+00:00","attributes":{"Package":"$pkg"}}]""").single()
        assertEquals(true, phone("com.sec.android.app.clockpackage").alarmIsClock)
        assertEquals(true, phone("com.google.android.deskclock").alarmIsClock)
        assertEquals(true, phone("").alarmIsClock)
        assertEquals(false, phone("com.samsung.android.calendar").alarmIsClock)
    }

    @Test fun history() {
        val h = HomeAssistant.parseHistory("""[[{"entity_id":"sensor.p_battery_level","state":"90","last_changed":"2026-12-23T10:00:00+00:00"},{"state":"85","last_changed":"2026-12-23T11:00:00+00:00"}],[{"entity_id":"sensor.p_battery_state","state":"charging","last_changed":"2026-12-23T10:00:00+00:00"}]]""")
        assertEquals(listOf("90", "85"), h["sensor.p_battery_level"]!!.points.map { it.second })
        assertEquals(java.time.Instant.parse("2026-12-23T11:00:00Z"), h["sensor.p_battery_level"]!!.points[1].first)
        assertEquals(1, h["sensor.p_battery_state"]!!.points.size)
    }

    @Test fun watchHeartRate() {
        fun watch(hr: String) = HomeAssistant.parse("""[
          {"entity_id":"sensor.w_battery_level","state":"94","attributes":{"friendly_name":"W Battery level"}},
          {"entity_id":"sensor.w_battery_state","state":"discharging","attributes":{}},
          {"entity_id":"sensor.w_network_type","state":"bluetooth","attributes":{}},
          {"entity_id":"sensor.w_wi_fi_signal_strength","state":"-1","attributes":{}},
          {"entity_id":"sensor.w_heart_rate","state":"$hr","attributes":{},"last_updated":"2026-12-25T22:35:00+00:00"}]""").single()
        val w = watch("69.0")
        assertEquals(true, w.watch)
        assertEquals(69, w.heartRate)
        assertEquals(java.time.Instant.parse("2026-12-25T22:35:00Z"), w.heartAt)
        assertEquals(listOf("Netz" to "über Bluetooth"), w.extras)
        val off = watch("unavailable")
        assertEquals(true, off.watch)
        assertEquals(null, off.heartRate)
        assertEquals(null, off.heartAt)
    }
}
