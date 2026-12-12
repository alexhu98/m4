package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** K4's getBrightnessEvening steps and allowAdjustBrightness hours. */
class BrightnessTest {
    private fun steps(from: Int, brighter: Boolean, count: Int): List<Int> =
        generateSequence(from) { Brightness.next(it, brighter) }.drop(1).take(count).toList()

    @Test
    fun brighterStepsUpTo255() {
        assertEquals(listOf(26, 102, 204, 255, 255), steps(13, brighter = true, count = 5))
        assertEquals(204, Brightness.next(150, brighter = true))
        assertEquals(26, Brightness.next(20, brighter = true))
        assertEquals(255, Brightness.next(230, brighter = true))
    }

    @Test
    fun dimmerStepsDownTo13ThenBackTo26() {
        assertEquals(listOf(204, 102, 26, 13, 26), steps(255, brighter = false, count = 5))
        assertEquals(102, Brightness.next(150, brighter = false))
        assertEquals(204, Brightness.next(230, brighter = false))
        assertEquals(26, Brightness.next(0, brighter = false))
    }

    @Test
    fun anUnreadableBrightnessStepsTo13Brighter() {
        assertEquals(13, Brightness.next(-1, brighter = true))
        assertEquals(26, Brightness.next(-1, brighter = false))
    }

    @Test
    fun stepsAreWrittenFrom8To21() {
        assertFalse(Brightness.allowed(7))
        assertTrue(Brightness.allowed(8))
        assertTrue(Brightness.allowed(21))
        assertFalse(Brightness.allowed(22))
        assertFalse(Brightness.allowed(0))
    }

    @Test
    @Covers(257)
    fun theToggleStepsDimmerAndFromBelow26JumpsTo255() {
        assertEquals(listOf(204, 102, 26, 13), listOf(255, 204, 102, 26).map(Brightness::toggled))
        assertEquals(26, Brightness.toggled(30))
        assertEquals(204, Brightness.toggled(230))
        assertEquals(255, Brightness.toggled(25))
        assertEquals(255, Brightness.toggled(13))
        assertEquals(255, Brightness.toggled(0))
        assertEquals(255, Brightness.toggled(-1))
    }
}
