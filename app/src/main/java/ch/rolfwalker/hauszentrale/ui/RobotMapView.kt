package ch.rolfwalker.hauszentrale.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.hauszentrale.home.RobotMap
import ch.rolfwalker.hauszentrale.home.RobotMaps
import ch.rolfwalker.hauszentrale.home.RobotStatus
import ch.rolfwalker.hauszentrale.ui.theme.Hz
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

private val ROOM_COLORS = intArrayOf(
    0xFF3B5B7A.toInt(), 0xFF3F6B5C.toInt(), 0xFF6A5A3C.toInt(), 0xFF5B4A72.toInt(), 0xFF3C6670.toInt(),
    0xFF6B4652.toInt(), 0xFF4E6A3E.toInt(), 0xFF5A5F70.toInt(), 0xFF70563F.toInt(), 0xFF3F5470.toInt(),
)

/** Rendered map: cropped, Y flipped; [x0]/[y1] are the grid bounds used to place overlays. */
private class MapImage(val bmp: ImageBitmap, val x0: Int, val y1: Int, val cw: Int, val ch: Int, val ids: IntArray, val labels: Map<Int, Pair<Float, Float>>)

private fun render(m: RobotMap, sel: List<Int>): MapImage? {
    var x0 = m.w; var x1 = -1; var y0 = m.h; var y1 = -1
    for (y in 0 until m.h) for (x in 0 until m.w) {
        val i = y * m.w + x
        if (m.px[i].toInt() != 0 || (m.rooms?.get(i)?.toInt() ?: 0) != 0) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
    }
    if (x1 < x0) return null
    x0 = (x0 - 4).coerceAtLeast(0); y0 = (y0 - 4).coerceAtLeast(0); x1 = (x1 + 4).coerceAtMost(m.w - 1); y1 = (y1 + 4).coerceAtMost(m.h - 1)
    val cw = x1 - x0 + 1; val ch = y1 - y0 + 1
    val colors = IntArray(cw * ch); val ids = IntArray(cw * ch)
    val sums = HashMap<Int, LongArray>()
    for (row in 0 until ch) {
        val gy = y1 - row
        for (col in 0 until cw) {
            val gx = x0 + col; val i = gy * m.w + gx; val o = row * cw + col
            val v = m.px[i].toInt(); val id = m.rooms?.get(i)?.toInt() ?: 0
            colors[o] = when {
                v == 1 -> 0xFFB7C0CC.toInt()
                id > 0 -> {
                    ids[o] = id
                    sums.getOrPut(id) { LongArray(3) }.let { it[0] += col.toLong(); it[1] += row.toLong(); it[2]++ }
                    if (id in sel) 0xFFE08A3C.toInt() else ROOM_COLORS[(id - 1).mod(ROOM_COLORS.size)]
                }
                v == 2 || v == 3 -> 0xFF2E3744.toInt()
                else -> 0
            }
        }
    }
    val bmp = Bitmap.createBitmap(colors, cw, ch, Bitmap.Config.ARGB_8888).asImageBitmap()
    val labels = sums.filterValues { it[2] > 40 }.mapValues { (_, s) -> (s[0].toFloat() / s[2]) to (s[1].toFloat() / s[2]) }
    return MapImage(bmp, x0, y1, cw, ch, ids, labels)
}

@Composable
fun RobotMapBox(r: RobotStatus, tv: Boolean, sel: List<Int>, toggle: ((Int) -> Unit)?) {
    LaunchedEffect(Unit) { RobotMaps.listen(10) }
    val st by RobotMaps.state.collectAsState()
    val map = st.map
    val img by produceState<MapImage?>(null, map, sel) { value = map?.let { withContext(Dispatchers.Default) { runCatching { render(it, sel) }.getOrNull() } } }
    val names = r.rooms.associate { it.id to it.name }
    val measurer = rememberTextMeasurer()
    Column(
        Modifier.padding(top = 10.dp).fillMaxWidth().background(Hz.glass, RoundedCornerShape(12.dp)).border(1.dp, Hz.glassBorder, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Karte", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Hz.muted, modifier = Modifier.weight(1f))
            Text(
                when {
                    st.live && st.pose != null -> "Live"
                    map != null -> "Stand ${Fmt.dateTime(java.time.Instant.ofEpochMilli(st.at).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime())}" + if (toggle != null && !tv) " · Raum antippen zum Wählen" else ""
                    else -> ""
                },
                fontSize = 10.5.sp, color = if (st.live && st.pose != null) Hz.okText else Hz.faint,
            )
        }
        val im = img
        if (map == null || im == null) {
            Text(
                if (st.live) "Der Roboter putzt, die Verbindung steht. Seinen ganzen Grundriss schickt er nur ab und zu, oft erst nach einigen Minuten (z. B. nach dem Mopp-Waschen). Dann erscheint er hier und bleibt gespeichert."
                else "Noch keine Karte. Der Roboter sendet seinen Grundriss nur, während er putzt, und nicht gleich zu Beginn: Sobald er ihn schickt, erscheint er hier live und bleibt danach gespeichert.",
                fontSize = 12.sp, color = Hz.muted,
            )
            return@Column
        }
        Box(Modifier.fillMaxWidth().height(if (tv) 300.dp else 320.dp)) {
            Canvas(
                Modifier.fillMaxWidth().height(if (tv) 300.dp else 320.dp).pointerInput(im, toggle) {
                    if (toggle == null) return@pointerInput
                    detectTapGestures { p ->
                        val k = minOf(size.width / im.cw.toFloat(), size.height / im.ch.toFloat())
                        val ox = (size.width - im.cw * k) / 2; val oy = (size.height - im.ch * k) / 2
                        val col = ((p.x - ox) / k).toInt(); val row = ((p.y - oy) / k).toInt()
                        if (col in 0 until im.cw && row in 0 until im.ch) im.ids[row * im.cw + col].takeIf { it > 0 && it in names }?.let(toggle)
                    }
                },
            ) {
                val k = minOf(size.width / im.cw, size.height / im.ch)
                val ox = (size.width - im.cw * k) / 2; val oy = (size.height - im.ch * k) / 2
                drawImage(im.bmp, IntOffset.Zero, IntSize(im.cw, im.ch), IntOffset(ox.toInt(), oy.toInt()), IntSize((im.cw * k).toInt(), (im.ch * k).toInt()), filterQuality = FilterQuality.None)
                fun toScreen(xcm: Int, ycm: Int): Offset {
                    val gx = (xcm - map.originX).toFloat() / map.res; val gy = (ycm - map.originY).toFloat() / map.res
                    return Offset(ox + (gx - im.x0 + 0.5f) * k, oy + (im.y1 - gy + 0.5f) * k)
                }
                if (st.trail.size > 1) {
                    val path = Path(); st.trail.forEachIndexed { i, (x, y) -> val o = toScreen(x, y); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
                    drawPath(path, Color(0x99FFFFFF), style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                im.labels.forEach { (id, c) ->
                    val name = names[id] ?: return@forEach
                    val t = measurer.measure(name, TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White))
                    drawText(t, topLeft = Offset(ox + c.first * k - t.size.width / 2f, oy + c.second * k - t.size.height / 2f))
                }
                map.dock?.let { (x, y) ->
                    val o = toScreen(x, y); val s = 7.dp.toPx()
                    drawRect(Color(0xFF47C68A), Offset(o.x - s / 2, o.y - s / 2), Size(s, s))
                }
                st.pose?.let { (x, y, th) ->
                    val o = toScreen(x, y); val rad = 7.dp.toPx(); val a = th / 100f
                    drawCircle(Color.White, rad, o)
                    drawCircle(Color(0xFFE08A3C), rad, o, style = Stroke(2.dp.toPx()))
                    drawLine(Color(0xFFE08A3C), o, Offset(o.x + cos(a) * rad, o.y - sin(a) * rad), 2.dp.toPx())
                }
            }
        }
    }
}

/** Small floor plan for the start page: rooms, dock, the robot and its trail; nothing when no map is saved yet. */
@Composable
fun RobotMapMini(modifier: Modifier = Modifier) {
    val st by RobotMaps.state.collectAsState()
    val map = st.map ?: return
    val img by produceState<MapImage?>(null, map) { value = withContext(Dispatchers.Default) { runCatching { render(map, emptyList()) }.getOrNull() } }
    val im = img ?: return
    Canvas(modifier) {
        val k = minOf(size.width / im.cw, size.height / im.ch)
        val ox = (size.width - im.cw * k) / 2; val oy = (size.height - im.ch * k) / 2
        drawImage(im.bmp, IntOffset.Zero, IntSize(im.cw, im.ch), IntOffset(ox.toInt(), oy.toInt()), IntSize((im.cw * k).toInt(), (im.ch * k).toInt()), filterQuality = FilterQuality.Low)
        fun toScreen(xcm: Int, ycm: Int): Offset {
            val gx = (xcm - map.originX).toFloat() / map.res; val gy = (ycm - map.originY).toFloat() / map.res
            return Offset(ox + (gx - im.x0 + 0.5f) * k, oy + (im.y1 - gy + 0.5f) * k)
        }
        if (st.live && st.trail.size > 1) {
            val path = Path(); st.trail.forEachIndexed { i, (x, y) -> val o = toScreen(x, y); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
            drawPath(path, Color(0x80FFFFFF), style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        map.dock?.let { (x, y) -> val o = toScreen(x, y); val s = 4.dp.toPx(); drawRect(Color(0xFF47C68A), Offset(o.x - s / 2, o.y - s / 2), Size(s, s)) }
        st.pose?.let { (x, y, _) ->
            val o = toScreen(x, y)
            drawCircle(Color.White, 3.5.dp.toPx(), o)
            drawCircle(Color(0xFFE08A3C), 3.5.dp.toPx(), o, style = Stroke(1.5.dp.toPx()))
        }
    }
}
