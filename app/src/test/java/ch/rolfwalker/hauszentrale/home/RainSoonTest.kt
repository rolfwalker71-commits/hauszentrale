package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class RainSoonTest {
    private val t0 = LocalDateTime.of(2026, 12, 22, 20, 0)
    private fun w(temp: Double, vararg mm: Double) = Weather("X", temp, temp, Sky.CLOUDY, "", null, 0.0, "N", null, null, null, emptyList(),
        rain15 = mm.mapIndexed { i, v -> t0.plusMinutes(15L * (i + 1)) to v })

    @Test fun comesInHalfAnHour() {
        // 20:00–20:30 dry, 20:30–20:45 wet: starts in 30 min
        assertEquals(30 to false, w(5.0, 0.0, 0.0, 0.6, 1.0).rainSoon(t0))
        assertEquals(25 to false, w(5.0, 0.0, 0.0, 0.6, 1.0).rainSoon(t0.plusMinutes(5)))
    }
    @Test fun snowWhenCold() { assertEquals(15 to true, w(-2.0, 0.0, 0.4).rainSoon(t0)) }
    @Test fun nothingWhenRainingOrDryOrFar() {
        assertNull(w(5.0, 0.5, 0.5).rainSoon(t0))
        assertNull(w(5.0, 0.0, 0.0, 0.0, 0.0).rainSoon(t0))
        assertNull(w(5.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.8).rainSoon(t0))
        assertNull(w(5.0, 0.0, 0.1).rainSoon(t0))
    }
}
