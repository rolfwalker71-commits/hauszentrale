package ch.rolfwalker.hauszentrale.system

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import ch.rolfwalker.hauszentrale.home.Sky

/** Small weather symbols drawn by hand for the overlay over other apps (plain Android views, no Compose icons there). */
object WeatherGlyph {
    private val cache = HashMap<String, Bitmap>()
    private val SUN = Color.rgb(255, 210, 122)
    private val CLOUD = Color.rgb(221, 227, 234)
    private val WATER = Color.rgb(156, 199, 255)

    fun draw(sky: Sky, night: Boolean, size: Int): Bitmap = cache.getOrPut("$sky$night$size") {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); val s = size / 24f
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f * s; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        fun sun(cx: Float, cy: Float, r: Float) {
            fill.color = SUN; c.drawCircle(cx * s, cy * s, r * s, fill)
            line.color = SUN
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0); val r1 = r + 2f; val r2 = r + 4.2f
                c.drawLine((cx + r1 * Math.cos(a)).toFloat() * s, (cy + r1 * Math.sin(a)).toFloat() * s, (cx + r2 * Math.cos(a)).toFloat() * s, (cy + r2 * Math.sin(a)).toFloat() * s, line)
            }
        }
        fun moon(cx: Float, cy: Float, r: Float) {
            val p = Path().apply {
                addCircle(cx * s, cy * s, r * s, Path.Direction.CW)
                val cut = Path().apply { addCircle((cx + r * 0.55f) * s, (cy - r * 0.35f) * s, r * 0.85f * s, Path.Direction.CW) }
                op(cut, Path.Op.DIFFERENCE)
            }
            fill.color = Color.rgb(230, 225, 200); c.drawPath(p, fill)
        }
        fun cloud(dy: Float = 0f, color: Int = CLOUD) {
            fill.color = color
            c.drawCircle(8.5f * s, (13.5f + dy) * s, 4.5f * s, fill)
            c.drawCircle(14f * s, (10.5f + dy) * s, 6f * s, fill)
            c.drawRoundRect(RectF(4f * s, (13f + dy) * s, 21f * s, (18f + dy) * s), 2.5f * s, 2.5f * s, fill)
        }
        when (sky) {
            Sky.CLEAR -> if (night) moon(12f, 12f, 8f) else sun(12f, 12f, 5f)
            Sky.PARTLY -> { if (night) moon(9f, 8f, 5.5f) else sun(9f, 8.5f, 3.6f); cloud(3f) }
            Sky.CLOUDY -> cloud(1f)
            Sky.FOG -> { line.color = CLOUD; for ((i, y) in listOf(7f, 11.5f, 16f).withIndex()) c.drawLine((3f + i) * s, y * s, (21f - i) * s, y * s, line) }
            Sky.DRIZZLE, Sky.RAIN -> {
                cloud(-3f); line.color = WATER
                val drops = if (sky == Sky.RAIN) listOf(8f, 12.5f, 17f) else listOf(9f, 15f)
                drops.forEach { x -> c.drawLine(x * s, 17.5f * s, (x - 1.5f) * s, 21.5f * s, line) }
            }
            Sky.SNOW -> {
                cloud(-3f); fill.color = Color.WHITE
                listOf(8f to 18.5f, 12.5f to 21f, 17f to 18.5f).forEach { (x, y) -> c.drawCircle(x * s, y * s, 1.4f * s, fill) }
            }
            Sky.STORM -> {
                cloud(-3f, Color.rgb(180, 188, 198))
                fill.color = Color.rgb(255, 210, 90)
                c.drawPath(Path().apply { moveTo(13f * s, 14f * s); lineTo(9.5f * s, 19f * s); lineTo(12f * s, 19f * s); lineTo(10.5f * s, 23f * s); lineTo(15.5f * s, 17.5f * s); lineTo(13f * s, 17.5f * s); lineTo(14.5f * s, 14f * s); close() }, fill)
            }
        }
        b
    }
}
