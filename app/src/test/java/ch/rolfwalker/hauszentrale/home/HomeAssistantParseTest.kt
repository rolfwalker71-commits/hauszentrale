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

    @Test fun history() {
        val h = HomeAssistant.parseHistory("""[[{"entity_id":"sensor.p_battery_level","state":"90","last_changed":"2026-12-23T10:00:00+00:00"},{"state":"85","last_changed":"2026-12-23T11:00:00+00:00"}],[{"entity_id":"sensor.p_battery_state","state":"charging","last_changed":"2026-12-23T10:00:00+00:00"}]]""")
        assertEquals(listOf("90", "85"), h["sensor.p_battery_level"]!!.points.map { it.second })
        assertEquals(java.time.Instant.parse("2026-12-23T11:00:00Z"), h["sensor.p_battery_level"]!!.points[1].first)
        assertEquals(1, h["sensor.p_battery_state"]!!.points.size)
    }
}
