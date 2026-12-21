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

    @Test fun planetsAtOpposition() {
        // known oppositions: Mars 16.01.2025 (RA 7h59m), Jupiter 07.12.2024 (RA 4h58m), Saturn 21.09.2025 (RA 0h04m)
        val m = Astro.raDec("Mars", Instant.parse("2025-01-16T00:00:00Z")).first / 15
        val j = Astro.raDec("Jupiter", Instant.parse("2024-12-07T00:00:00Z")).first / 15
        val s = Astro.raDec("Saturn", Instant.parse("2025-09-21T00:00:00Z")).first / 15
        println("mars $m jupiter $j saturn $s")
        assertEquals(7.98, m, 0.15); assertEquals(4.97, j, 0.15); assertEquals(0.07, if (s > 12) s - 24 else s, 0.15)
    }
}
