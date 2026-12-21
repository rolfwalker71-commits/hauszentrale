package ch.rolfwalker.hauszentrale.home

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Moon phase and position, computed on the device (no service, the location never leaves the box).
 * Low-precision series of the Astronomical Almanac: about 0.3° in position, a few minutes for rise, set and the phases.
 */
object Moon {
    data class Now(
        val illum: Double,       // 0..1
        val waxing: Boolean,
        val age: Double,         // days since new moon
        val distanceKm: Double,
        val alt: Double,         // degrees above the horizon (topocentric, with refraction)
        val az: Double,          // degrees from north
    ) {
        val name: String get() = phaseName(illum, waxing)
    }

    data class Event(val full: Boolean, val at: Instant, val distanceKm: Double) {
        /** A full or new moon closer than 360'000 km. */
        val superMoon get() = distanceKm < 360_000
    }

    private const val SYNODIC = 29.530588
    private fun rad(d: Double) = Math.toRadians(d)
    private fun norm(d: Double) = ((d % 360) + 360) % 360

    private fun days(t: Instant) = t.toEpochMilli() / 86_400_000.0 + 2440587.5 - 2451545.0

    /** Ecliptic longitude, latitude (deg) and horizontal parallax (deg) of the moon. */
    private fun moonEcl(d: Double): Triple<Double, Double, Double> {
        val t = d / 36525.0
        fun s(a: Double, b: Double) = sin(rad(a + b * t))
        fun c(a: Double, b: Double) = cos(rad(a + b * t))
        val lon = 218.32 + 481267.881 * t + 6.29 * s(135.0, 477198.87) - 1.27 * s(259.3, -413335.36) + 0.66 * s(235.7, 890534.22) +
            0.21 * s(269.9, 954397.74) - 0.19 * s(357.5, 35999.05) - 0.11 * s(186.5, 966404.03)
        val lat = 5.13 * s(93.3, 483202.02) + 0.28 * s(228.2, 960400.89) - 0.28 * s(318.3, 6003.15) - 0.17 * s(217.6, -407332.21)
        val par = 0.9508 + 0.0518 * c(135.0, 477198.87) + 0.0095 * c(259.3, -413335.36) + 0.0078 * c(235.7, 890534.22) + 0.0028 * c(269.9, 954397.74)
        return Triple(norm(lon), lat, par)
    }

    private fun sunLon(d: Double): Double {
        val l = 280.460 + 0.9856474 * d
        val g = rad(357.528 + 0.9856003 * d)
        return norm(l + 1.915 * sin(g) + 0.020 * sin(2 * g))
    }

    /** Moon minus sun longitude, 0..360 (0 new, 180 full). */
    private fun elong(d: Double) = norm(moonEcl(d).first - sunLon(d))

    fun distanceKm(t: Instant) = 6378.14 / sin(rad(moonEcl(days(t)).third))

    /** Altitude and azimuth at [t] for the place. */
    fun position(t: Instant, lat: Double, lon: Double): Pair<Double, Double> {
        val d = days(t)
        val (l, b, par) = moonEcl(d)
        val eps = rad(23.439 - 0.0000004 * d)
        val lr = rad(l); val br = rad(b)
        val ra = atan2(sin(lr) * cos(eps) - tan(br) * sin(eps), cos(lr))
        val dec = asin(sin(br) * cos(eps) + cos(br) * sin(eps) * sin(lr))
        val lst = rad(norm(280.46061837 + 360.98564736629 * d + lon))
        val h = lst - ra
        val phi = rad(lat)
        var alt = Math.toDegrees(asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(h)))
        val az = norm(Math.toDegrees(atan2(sin(h), cos(h) * sin(phi) - tan(dec) * cos(phi))) + 180)
        alt -= par * cos(rad(alt)) // seen from the surface, not the centre of the earth
        if (alt > -1) alt += 1.02 / 60 / tan(rad(alt + 10.3 / (alt + 5.11))) // refraction
        return alt to az
    }

    fun now(t: Instant, lat: Double, lon: Double): Now {
        val d = days(t)
        val (l, b, _) = moonEcl(d)
        val e = norm(l - sunLon(d))
        val cosPsi = cos(rad(b)) * cos(rad(e))
        val (alt, az) = position(t, lat, lon)
        return Now((1 - cosPsi) / 2, e < 180, e / 360 * SYNODIC, distanceKm(t), alt, az)
    }

    /** Next full ([full] true) or new moon after [from]. */
    fun next(from: Instant, full: Boolean): Event {
        val target = if (full) 180.0 else 0.0
        fun off(t: Instant): Double { val x = elong(days(t)) - target; return ((x + 540) % 360) - 180 } // -180..180
        var a = from
        var fa = off(a)
        while (true) {
            val b = a.plusSeconds(6 * 3600)
            val fb = off(b)
            if (fa < 0 && fb >= 0 && fb - fa < 90) {
                var lo = a; var hi = b
                repeat(30) { val m = lo.plusMillis((hi.toEpochMilli() - lo.toEpochMilli()) / 2); if (off(m) < 0) lo = m else hi = m }
                return Event(full, hi, distanceKm(hi))
            }
            a = b; fa = fb
        }
    }

    /** Moonrise and moonset on [day] (local), null when there is none that day. */
    fun riseSet(day: LocalDate, lat: Double, lon: Double, zone: ZoneId = ZoneId.systemDefault()): Pair<Instant?, Instant?> {
        val h0 = 0.125 // upper limb on the horizon, refraction and parallax already in position()
        val start = day.atStartOfDay(zone).toInstant()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant()
        var rise: Instant? = null; var set: Instant? = null
        var t = start
        var prev = position(t, lat, lon).first - h0 - 0.26
        while (t < end) {
            val n = t.plusSeconds(600)
            val cur = position(n, lat, lon).first - h0 - 0.26
            if ((prev < 0) != (cur < 0)) {
                var lo = t; var hi = n
                repeat(12) {
                    val m = lo.plusMillis((hi.toEpochMilli() - lo.toEpochMilli()) / 2)
                    val v = position(m, lat, lon).first - h0 - 0.26
                    if ((v < 0) == (prev < 0)) lo = m else hi = m
                }
                if (prev < 0) { if (rise == null) rise = hi } else { if (set == null) set = hi }
            }
            prev = cur; t = n
        }
        return rise to set
    }

    fun phaseName(illum: Double, waxing: Boolean) = when {
        illum < 0.02 -> "Neumond"
        illum > 0.98 -> "Vollmond"
        abs(illum - 0.5) < 0.06 -> if (waxing) "Erstes Viertel" else "Letztes Viertel"
        illum < 0.5 -> if (waxing) "Zunehmende Sichel" else "Abnehmende Sichel"
        else -> if (waxing) "Zunehmender Mond" else "Abnehmender Mond"
    }

    /** Full or new moon falling on [day] (local), for the header chip. */
    fun eventOn(day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Event? {
        val start = day.atStartOfDay(zone).toInstant()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant()
        return listOf(next(start, true), next(start, false)).firstOrNull { it.at < end }
    }
}
