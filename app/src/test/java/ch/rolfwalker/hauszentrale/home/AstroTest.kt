package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class AstroTest {
    @Test fun sunAtNoon() {
        val (alt, az) = Astro.sun(Instant.parse("2026-12-21T11:23:00Z"), 46.88, 8.64)
        println("sun $alt $az")
        assertEquals(19.7, alt, 0.5); assertEquals(180.0, az, 3.0)
    }

}
