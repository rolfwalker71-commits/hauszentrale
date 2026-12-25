package ch.rolfwalker.hauszentrale.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HockeySidesTest {
    @Test fun runningGameStays() {
        assertEquals(listOf(0, 1), hockeySides(false, false)); assertEquals(listOf(0, 1), hockeySides(true, true))
        assertEquals(listOf(0), hockeySides(true, false)); assertEquals(listOf(1), hockeySides(false, true))
    }
}
