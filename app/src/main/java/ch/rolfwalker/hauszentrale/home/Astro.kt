package ch.rolfwalker.hauszentrale.home

import java.time.Instant
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The sun for the sky over the landscape, computed on the device.
 * Sun after Paul Schlyter ("How to compute planetary positions").
 */
object Astro {
    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)
    private fun norm(d: Double) = ((d % 360) + 360) % 360
    private fun jd(t: Instant) = t.toEpochMilli() / 86_400_000.0 + 2440587.5

    /** Altitude and azimuth (degrees, azimuth from north) of a place in the sky. */
    fun horizontal(raDeg: Double, decDeg: Double, t: Instant, lat: Double, lon: Double): Pair<Double, Double> {
        val lst = rad(norm(280.46061837 + 360.98564736629 * (jd(t) - 2451545.0) + lon))
        val h = lst - rad(raDeg); val dec = rad(decDeg); val phi = rad(lat)
        val alt = deg(asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(h)))
        val az = norm(deg(atan2(sin(h), cos(h) * sin(phi) - tan(dec) * cos(phi))) + 180)
        return alt to az
    }

    /** Geocentric ecliptic x, y (AU) of the sun. */
    private fun sunXY(d: Double): DoubleArray {
        val w = rad(282.9404 + 4.70935E-5 * d); val e = 0.016709 - 1.151E-9 * d; val m = rad(norm(356.0470 + 0.9856002585 * d))
        val ea = m + e * sin(m) * (1 + e * cos(m))
        val xv = cos(ea) - e; val yv = sqrt(1 - e * e) * sin(ea)
        val v = atan2(yv, xv); val r = sqrt(xv * xv + yv * yv)
        return doubleArrayOf(r * cos(v + w), r * sin(v + w), 0.0)
    }

    private fun toEquatorial(x: Double, y: Double, z: Double, d: Double): Pair<Double, Double> {
        val ecl = rad(23.4393 - 3.563E-7 * d)
        val ye = y * cos(ecl) - z * sin(ecl); val ze = y * sin(ecl) + z * cos(ecl)
        return norm(deg(atan2(ye, x))) to deg(atan2(ze, sqrt(x * x + ye * ye)))
    }

    fun sun(t: Instant, lat: Double, lon: Double): Pair<Double, Double> {
        val d = jd(t) - 2451543.5
        val s = sunXY(d)
        val (ra, dec) = toEquatorial(s[0], s[1], s[2], d)
        return horizontal(ra, dec, t, lat, lon)
    }

}
