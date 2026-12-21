package ch.rolfwalker.hauszentrale.home

import java.time.Instant
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Sun and bright stars for the sky over the landscape, computed on the device.
 * Sun after Paul Schlyter ("How to compute planetary positions"); star places J2000, precession left out (under 0,4°).
 */
object Astro {
    data class Body(val name: String, val alt: Double, val az: Double, val mag: Double, val planet: Boolean, val label: Boolean)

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

    /** Name, RA (hours), Dec (degrees), magnitude, labelled in the picture. */
    private val stars = listOf(
        Star("Sirius", 6.7525, -16.716, -1.46, true), Star("Arcturus", 14.261, 19.182, -0.05, true), Star("Wega", 18.6156, 38.784, 0.03, true),
        Star("Capella", 5.2782, 45.998, 0.08, true), Star("Rigel", 5.2423, -8.202, 0.13, true), Star("Prokyon", 7.655, 5.225, 0.34, true),
        Star("Beteigeuze", 5.9195, 7.407, 0.5, true), Star("Altair", 19.8464, 8.868, 0.77, true), Star("Aldebaran", 4.5987, 16.509, 0.85, true),
        Star("Spica", 13.4199, -11.161, 0.97, true), Star("Antares", 16.4901, -26.432, 1.06, true), Star("Pollux", 7.7553, 28.026, 1.14, true),
        Star("Fomalhaut", 22.9608, -29.622, 1.16, true), Star("Deneb", 20.6905, 45.280, 1.25, true), Star("Regulus", 10.1395, 11.967, 1.35, true),
        Star("Adhara", 6.9771, -28.972, 1.5, false), Star("Castor", 7.5767, 31.888, 1.58, false), Star("Shaula", 17.5601, -37.104, 1.62, false),
        Star("Bellatrix", 5.4189, 6.350, 1.64, false), Star("Elnath", 5.4382, 28.608, 1.65, false), Star("Oriongürtel", 5.6036, -1.202, 1.69, true),
        Star("Alnitak", 5.6793, -1.943, 1.74, false), Star("Mintaka", 5.5334, -0.299, 2.23, false), Star("Saiph", 5.7959, -9.670, 2.06, false),
        Star("Wezen", 7.1399, -26.393, 1.83, false), Star("Mirzam", 6.3783, -17.956, 1.98, false), Star("Kaus Australis", 18.4029, -34.385, 1.85, false),
        Star("Nunki", 18.9211, -26.297, 2.05, false), Star("Alphard", 9.4598, -8.659, 1.98, false), Star("Diphda", 0.7265, -17.987, 2.04, false),
        Star("Denebola", 11.8177, 14.572, 2.13, false), Star("Hamal", 2.1196, 23.463, 2.0, false), Star("Alhena", 6.6285, 16.399, 1.93, false),
        Star("Plejaden", 3.7914, 24.105, 1.6, true), Star("Menkar", 3.038, 4.09, 2.54, false), Star("Dubhe", 11.0621, 61.751, 1.79, false),
    )

    private data class Star(val name: String, val raH: Double, val dec: Double, val mag: Double, val label: Boolean)

    fun stars(t: Instant, lat: Double, lon: Double): List<Body> = stars.map { s ->
        val (alt, az) = horizontal(s.raH * 15, s.dec, t, lat, lon)
        Body(s.name, alt, az, s.mag, planet = false, label = s.label)
    }
}
