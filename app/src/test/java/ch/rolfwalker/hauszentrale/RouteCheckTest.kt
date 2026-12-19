package ch.rolfwalker.hauszentrale

import ch.rolfwalker.hauszentrale.home.Flights
import ch.rolfwalker.hauszentrale.home.Plane
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteCheckTest {
    private fun plane(lat: Double, lon: Double, track: Double, from: String, fLat: Double, fLon: Double, to: String, tLat: Double, tLon: Double) = Plane(
        hex = "abcdef", callsign = "X", flight = null, reg = null, type = null, typeName = null, lat = lat, lon = lon, altM = 11_000.0,
        onGround = false, speedKmh = 850.0, track = track, vrateMs = 0.0, squawk = null, category = null, military = false, emergency = null,
        distKm = 1.0, bearing = 0.0, airline = null, airlineIcao = null, airlineColor = null, airlineLogo = null,
        from = from, to = to, fromName = from, toName = to, fromLat = fLat, fromLon = fLon, toLat = tLat, toLon = tLon,
    )

    @Test fun reusedCallsignRouteIsDropped() {
        // FR1EG over Altdorf heading south, database says Sevilla → London Stansted
        val p = Flights.checked(plane(46.88, 8.64, 180.0, "SVQ", 37.418, -5.893, "STN", 51.885, 0.235))
        assertNull(p.to)
        assertEquals("SVQ → STN", p.routeDoubt)
    }

    @Test fun fittingRouteStays() {
        // LX 16 west of Lucerne, Zürich → New York
        val p = Flights.checked(plane(46.95, 8.0, 290.0, "ZRH", 47.4581, 8.5481, "JFK", 40.6413, -73.7781))
        assertEquals("JFK", p.to)
        assertNull(p.routeDoubt)
    }

    @Test fun nearAirportsNotChecked() {
        // just after take-off at Zürich, turning south first
        val p = Flights.checked(plane(47.3, 8.6, 180.0, "ZRH", 47.4581, 8.5481, "LHR", 51.47, -0.4543))
        assertEquals("LHR", p.to)
    }
}
