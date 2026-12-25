package ch.rolfwalker.hauszentrale.ui

import org.junit.Assert.assertTrue
import org.junit.Test

class DropsTest {
    /** On a grid the step from one drop to the next is always the same; the drops must not show that at any time. */
    private fun mostCommonStep(sec: Double, speed: (Float) -> Float): Int {
        val p = (0 until 80).map { i ->
            val (y, turn) = Drops.fall(i, sec, speed(Drops.rnd(i, 0, 2)), 1120f)
            Drops.rnd(i, turn, 3) to y / 1120f
        }
        // whichever distance between two numbers: count the pairs with the same shift (wrapped, in 20 x 20 fields)
        return (1..12).maxOf { d -> (0 until 80 - d).groupingBy { i ->
            fun f(a: Float) = (((a % 1f + 1f) % 1f) * 20).toInt()
            f(p[i + d].first - p[i].first) to f(p[i + d].second - p[i].second)
        }.eachCount().values.max() }
    }

    @Test fun `rain and snow never line up`() {
        for (s in 0..7200 step 7) {
            assertTrue("rain $s", mostCommonStep(s.toDouble()) { 700f + it * 400f } < 8)
            assertTrue("snow $s", mostCommonStep(s.toDouble()) { 60f + it * 80f } < 8)
        }
    }

    @Test fun `values stay in range after days`() {
        for (i in 0 until 80) for (s in listOf(0.0, 59.0, 3600.0, 864000.0)) {
            val (y, turn) = Drops.fall(i, s, 1100f, 1120f)
            assertTrue(y in 0f..1120f && turn >= 0 && Drops.rnd(i, turn, 3) in 0f..1f)
        }
    }
}
