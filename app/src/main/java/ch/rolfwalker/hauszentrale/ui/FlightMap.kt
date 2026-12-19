package ch.rolfwalker.hauszentrale.ui

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.home.FlightState
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.tan

/**
 * Relief map of central Switzerland (±70 km around Altdorf), drawn offline from open terrain data
 * (AWS Terrain Tiles, zoom 10, about 104 m per pixel), with lakes, places and airfields.
 */
object ReliefMap {
    private const val Z = 10
    private const val ORIGIN_X = 136694.0
    private const val ORIGIN_Y = 91668.0
    const val SIZE = 1338
    /** Metres per map pixel at this latitude. */
    const val M_PER_PX = 104.5

    @Volatile private var image: ImageBitmap? = null

    /** RGB 565: about 3,6 MB in memory, only while the flight screen is open (kept for the next time). */
    fun image(ctx: Context): ImageBitmap? = image ?: runCatching {
        ctx.assets.open("backgrounds/flightmap.webp").use { s ->
            BitmapFactory.decodeStream(s, null, BitmapFactory.Options().apply { inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 })!!.asImageBitmap()
        }
    }.getOrNull()?.also { image = it }

    /** Map pixel of a position (Web Mercator, like the tiles). */
    fun px(lat: Double, lon: Double): Offset {
        val n = (1 shl Z) * 256.0
        val x = (lon + 180) / 360 * n - ORIGIN_X
        val y = (1 - ln(tan(Math.toRadians(lat)) + 1 / kotlin.math.cos(Math.toRadians(lat))) / PI) / 2 * n - ORIGIN_Y
        return Offset(x.toFloat(), y.toFloat())
    }

    enum class Kind { TOWN, AIRFIELD, PEAK }
    data class Place(val name: String, val lat: Double, val lon: Double, val kind: Kind)

    val places = listOf(
        Place("Flüelen", 46.9047, 8.6233, Kind.TOWN), Place("Erstfeld", 46.8186, 8.6503, Kind.TOWN),
        Place("Andermatt", 46.6356, 8.5939, Kind.TOWN), Place("Airolo", 46.5280, 8.6080, Kind.TOWN),
        Place("Luzern", 47.0502, 8.3093, Kind.TOWN), Place("Schwyz", 47.0207, 8.6530, Kind.TOWN),
        Place("Zug", 47.1662, 8.5155, Kind.TOWN), Place("Stans", 46.9580, 8.3660, Kind.TOWN),
        Place("Sarnen", 46.8960, 8.2461, Kind.TOWN), Place("Engelberg", 46.8199, 8.4036, Kind.TOWN),
        Place("Glarus", 47.0404, 9.0680, Kind.TOWN), Place("Einsiedeln", 47.1280, 8.7470, Kind.TOWN),
        Place("Meiringen", 46.7270, 8.1870, Kind.TOWN), Place("Disentis", 46.7050, 8.8510, Kind.TOWN),
        Place("Zürich", 47.3769, 8.5417, Kind.TOWN), Place("Rapperswil", 47.2260, 8.8180, Kind.TOWN),
        Place("LSZH Zürich", 47.4581, 8.5481, Kind.AIRFIELD), Place("LSME Emmen", 47.0924, 8.3052, Kind.AIRFIELD),
        Place("LSMA Alpnach", 46.9436, 8.2842, Kind.AIRFIELD), Place("LSMM Meiringen", 46.7433, 8.1100, Kind.AIRFIELD),
        Place("LSZC Buochs", 46.9744, 8.3969, Kind.AIRFIELD), Place("LSMF Mollis", 47.0789, 9.0648, Kind.AIRFIELD),
        Place("Bristen", 46.7350, 8.6930, Kind.PEAK), Place("Uri-Rotstock", 46.8530, 8.5320, Kind.PEAK),
        Place("Titlis", 46.7720, 8.4370, Kind.PEAK), Place("Tödi", 46.8110, 8.9150, Kind.PEAK),
        Place("Rigi", 47.0560, 8.4850, Kind.PEAK), Place("Pilatus", 46.9790, 8.2530, Kind.PEAK),
    )
}

/**
 * All aircraft on the relief map: north up, house in the middle (or the chosen aircraft when [zoom] > 1),
 * circle of the server's radius, short trails, labels.
 */
@Composable
fun FlightMap(st: FlightState, selected: String?, now: () -> Long, motion: PlaneMotion, zoom: Float, modifier: Modifier) {
    val ctx = LocalContext.current
    val img = remember { ReliefMap.image(ctx) }
    val tm = rememberCachedMeasurer()
    val town = TextStyle(fontSize = 9.sp, color = Color.White.copy(alpha = 0.55f))
    val field = TextStyle(fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, color = Hz.teal.copy(alpha = 0.75f))
    val peak = TextStyle(fontSize = 8.5.sp, color = Color(0xFFE8DCC0).copy(alpha = 0.6f))
    val planeName = TextStyle(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = Hz.text)
    val planeSub = TextStyle(fontSize = 8.sp, color = Hz.muted)
    val initials = TextStyle(fontSize = 7.sp, fontWeight = FontWeight.Bold, color = Color.White)
    val logoVersion by ch.rolfwalker.hauszentrale.net.Logos.version.collectAsStateWithLifecycle()
    Canvas(modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFF161C22)).border(1.dp, Hz.glassBorder, RoundedCornerShape(16.dp))) {
        val homeLat = if (st.homeLat != 0.0) st.homeLat else SkyGeo.EYE_LAT
        val homeLon = if (st.homeLon != 0.0) st.homeLon else SkyGeo.EYE_LON
        val t = now()
        val sel = st.planes.firstOrNull { it.hex == selected }
        val home = ReliefMap.px(homeLat, homeLon)
        val centre = if (zoom > 1f && sel != null) motion.pos(sel, t).let { (a, b) -> ReliefMap.px(a, b) } else home
        // the whole radius plus a margin fits the shorter side
        val spanPx = (st.radiusKm.coerceAtLeast(10.0) * 2.15 * 1000 / ReliefMap.M_PER_PX).toFloat() / zoom
        val k = minOf(size.width, size.height) / spanPx
        fun screen(p: Offset) = Offset(size.width / 2 + (p.x - centre.x) * k, size.height / 2 + (p.y - centre.y) * k)
        fun at(lat: Double, lon: Double) = screen(ReliefMap.px(lat, lon))

        img?.let { im ->
            translate(size.width / 2 - centre.x * k, size.height / 2 - centre.y * k) {
                scale(k, k, pivot = Offset.Zero) { drawImage(im) }
            }
        }
        // radius of the server
        val rPx = (st.radiusKm * 1000 / ReliefMap.M_PER_PX).toFloat() * k
        drawCircle(Color.White.copy(alpha = 0.22f), rPx, screen(home), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))))

        ReliefMap.places.forEach { pl ->
            val o = at(pl.lat, pl.lon)
            if (o.x < -40 || o.y < -20 || o.x > size.width + 40 || o.y > size.height + 20) return@forEach
            when (pl.kind) {
                ReliefMap.Kind.TOWN -> { drawCircle(Color.White.copy(alpha = 0.5f), 2.dp.toPx(), o); drawText(tm.measure(pl.name, town), topLeft = Offset(o.x + 4.dp.toPx(), o.y - 6.dp.toPx())) }
                ReliefMap.Kind.AIRFIELD -> {
                    val s = 4.dp.toPx()
                    drawLine(Hz.teal.copy(alpha = 0.8f), Offset(o.x - s, o.y + s * 0.5f), Offset(o.x + s, o.y - s * 0.5f), 2.dp.toPx(), StrokeCap.Round)
                    drawText(tm.measure(pl.name, field), topLeft = Offset(o.x + 6.dp.toPx(), o.y - 6.dp.toPx()))
                }
                ReliefMap.Kind.PEAK -> {
                    val s = 3.5.dp.toPx()
                    drawPath(Path().apply { moveTo(o.x, o.y - s); lineTo(o.x + s, o.y + s * 0.7f); lineTo(o.x - s, o.y + s * 0.7f); close() }, Color(0xFFE8DCC0).copy(alpha = 0.6f))
                    drawText(tm.measure(pl.name, peak), topLeft = Offset(o.x + 5.dp.toPx(), o.y - 6.dp.toPx()))
                }
            }
        }
        // the house
        val h = screen(home)
        drawCircle(Hz.accent.copy(alpha = 0.25f), 10.dp.toPx(), h)
        drawCircle(Hz.accent, 4.5.dp.toPx(), h)
        drawText(tm.measure("Zuhause", TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Hz.accent)), topLeft = Offset(h.x + 8.dp.toPx(), h.y - 6.dp.toPx()))

        val crowded = st.planes.size > 25 && zoom <= 1f
        st.planes.forEach { p ->
            val col = planeColor(p)
            val trail = st.trails[p.hex].orEmpty()
            val (la, lo) = motion.pos(p, t)
            val o = at(la, lo)
            if (trail.size > 1) {
                val path = Path()
                trail.forEachIndexed { i, (a, b) -> val q = at(a, b); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
                path.lineTo(o.x, o.y)
                drawPath(path, col.copy(alpha = 0.4f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
            }
            if (o.x < -20 || o.y < -20 || o.x > size.width + 20 || o.y > size.height + 20) return@forEach
            val isSel = p.hex == selected
            if (isSel) drawCircle(Hz.accent, 17.dp.toPx(), o, style = Stroke(2.5.dp.toPx()))
            drawPlane(o, motion.track(p, t).toFloat(), (if (isSel) 14f else 12.5f).dp.toPx(), if (p.onGround) col.copy(alpha = 0.45f) else col, p.helicopter)
            if (!crowded || isSel || p.special != null) {
                // label: logo disc, flight and altitude on a dark card next to the aircraft
                logoVersion.let { }
                val t1 = tm.measure(p.label, planeName)
                val sub = if (p.onGround) "am Boden" else p.altM?.let { (Math.round(it / 100.0) * 100).toString().let { s -> if (s.length > 3) s.dropLast(3) + "’" + s.takeLast(3) else s } + " m" }
                val t2 = sub?.let { tm.measure(it, planeSub) }
                val motion = listOfNotNull(p.track?.let { "${Math.round(it) % 360}°" }, p.speedKmh?.takeIf { !p.onGround }?.let { "${Math.round(it)} km/h" }).joinToString(" · ")
                val t3 = motion.takeIf { it.isNotEmpty() }?.let { tm.measure(it, planeSub) }
                val pad = 4.dp.toPx(); val d = 20.dp.toPx()
                val hasBadge = p.airlineLogo != null || p.airlineIcao != null
                val textW = maxOf(t1.size.width, t2?.size?.width ?: 0, t3?.size?.width ?: 0)
                val textH = t1.size.height + (t2?.size?.height ?: 0) + (t3?.size?.height ?: 0)
                val w = pad + (if (hasBadge) d + 5.dp.toPx() else 0f) + textW + pad + 2.dp.toPx()
                val hgt = maxOf(d, textH.toFloat()) + 2 * pad
                val left = (o.x + 18.dp.toPx()).coerceAtMost(size.width - w - 2)
                val top = o.y - hgt / 2
                drawRoundRect(Color(0xE6131820), Offset(left, top), androidx.compose.ui.geometry.Size(w, hgt), androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()))
                drawRoundRect(if (p.special != null || isSel) col.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.14f), Offset(left, top), androidx.compose.ui.geometry.Size(w, hgt), androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()), style = Stroke(1.dp.toPx()))
                var tx = left + pad
                if (hasBadge) {
                    val cc = Offset(left + pad + d / 2, o.y)
                    val logo = ch.rolfwalker.hauszentrale.net.Logos.get(p.airlineLogo)
                    if (logo != null) {
                        drawCircle(Color.White, d / 2, cc)
                        val ls = (d * 0.74f).toInt()
                        drawImage(logo, dstOffset = androidx.compose.ui.unit.IntOffset((cc.x - ls / 2).toInt(), (cc.y - ls / 2).toInt()), dstSize = androidx.compose.ui.unit.IntSize(ls, ls))
                    } else {
                        drawCircle(p.airlineColor?.let { Color(it) } ?: Color(0xFF3A4452), d / 2, cc)
                        p.airlineIcao?.let { val ti = tm.measure(it.take(2), initials); drawText(ti, topLeft = Offset(cc.x - ti.size.width / 2, cc.y - ti.size.height / 2)) }
                    }
                    tx += d + 5.dp.toPx()
                }
                val ty = o.y - textH / 2f
                drawText(t1, topLeft = Offset(tx, ty))
                t2?.let { drawText(it, topLeft = Offset(tx, ty + t1.size.height)) }
                t3?.let { drawText(it, topLeft = Offset(tx, ty + t1.size.height + (t2?.size?.height ?: 0))) }
            }
        }
        drawText(tm.measure("Relief: AWS Terrain Tiles (Mapzen) · Flugdaten: eigener Überflug-Server", TextStyle(fontSize = 7.5.sp, color = Color.White.copy(alpha = 0.35f))), topLeft = Offset(8.dp.toPx(), size.height - 14.dp.toPx()))
    }
}
