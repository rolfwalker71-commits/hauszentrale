package ch.rolfwalker.hauszentrale

import ch.rolfwalker.hauszentrale.home.Plane
import ch.rolfwalker.hauszentrale.home.pass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PassTest {
    private fun plane(distKm: Double, bearing: Double, track: Double, speed: Double = 600.0, ground: Boolean = false) = Plane(
        hex = "abcdef", callsign = "X", flight = null, reg = null, type = null, typeName = null, lat = 0.0, lon = 0.0, altM = 9_000.0,
        onGround = ground, speedKmh = speed, track = track, vrateMs = 0.0, squawk = null, category = null, military = false, emergency = null,
        distKm = distKm, bearing = bearing, airline = null, airlineIcao = null, airlineColor = null, airlineLogo = null,
        from = null, to = null, fromName = null, toName = null,
    )

    @Test fun headingStraightAtTheHouse() {
        // 20 km south, flying north at 600 km/h: over the house in 2 minutes
        val p = plane(20.0, 180.0, 0.0).pass(0)!!
        assertEquals(120_000.0, p.at.toDouble(), 1_000.0)
        assertEquals(0.0, p.closestKm, 0.01)
    }

    @Test fun passingNorthOfTheHouse() {
        // 1 km north and 10 km west, flying east: closest 1 km to the north after a minute
        val p = plane(Math.hypot(1.0, 10.0), Math.toDegrees(Math.atan2(-10.0, 1.0)) + 360, 90.0).pass(0)!!
        assertEquals(1.0, p.closestKm, 0.01)
        assertEquals(0.0, p.side, 1.0)
        assertEquals(60_000.0, p.at.toDouble(), 1_000.0)
    }

    @Test fun flyingAwayOrOnTheGroundIsNoPass() {
        assertNull(plane(20.0, 180.0, 180.0).pass(0))
        assertNull(plane(2.0, 180.0, 0.0, ground = true).pass(0))
        assertNull(plane(20.0, 180.0, 90.0).pass(0)) // misses by far
    }
}
