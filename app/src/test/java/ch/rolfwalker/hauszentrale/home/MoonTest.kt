package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class MoonTest {
    private fun near(a: Instant, b: Instant, min: Long) = Duration.between(a, b).abs().toMinutes() <= min

    @Test fun phases() {
        val full = Moon.next(Instant.parse("2026-01-01T00:00:00Z"), true)
        println("full " + full.at + " " + full.distanceKm)
        assertTrue(near(full.at, Instant.parse("2026-01-03T10:03:00Z"), 60))
        val nw = Moon.next(Instant.parse("2026-01-05T00:00:00Z"), false)
        println("new " + nw.at)
        assertTrue(near(nw.at, Instant.parse("2026-01-18T19:52:00Z"), 60))
        val dec = Moon.next(Instant.parse("2026-12-20T00:00:00Z"), true)
        println("dec full " + dec.at + " " + dec.distanceKm + " super=" + dec.superMoon)
    }

    @Test fun riseSetAltdorf() {
        val (r, s) = Moon.riseSet(LocalDate.of(2026, 12, 21), 46.88, 8.64, ZoneId.of("Europe/Zurich"))
        println("rise $r set $s")
        val n = Moon.now(Instant.parse("2026-12-21T21:00:00Z"), 46.88, 8.64)
        println(n)
        assertTrue(n.waxing && n.illum in 0.6..0.95)
    }
}
