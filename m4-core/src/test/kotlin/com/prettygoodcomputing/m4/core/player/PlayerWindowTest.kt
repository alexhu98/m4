package com.prettygoodcomputing.m4.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The player window's rules: the screen kept on while playing and 15 min after a pause, and the landscape lock. */
class PlayerWindowTest {
    @Test
    fun theScreenStaysOnWhilePlayingAndFor15MinutesAfterAPause() {
        var now = 1_000_000L
        val timer = ScreenOnTimer { now }
        assertTrue(timer.keepOn(isPlaying = true))
        now += 60 * 60 * 1000L
        assertTrue("an hour of playing", timer.keepOn(isPlaying = true))

        assertTrue("the first paused tick starts the count", timer.keepOn(isPlaying = false))
        now += ScreenOnTimer.PAUSED_KEEP_SCREEN_ON_TIME - 1
        assertTrue(timer.keepOn(isPlaying = false))
        now += 1
        assertFalse("15 min paused", timer.keepOn(isPlaying = false))
        now += 60 * 60 * 1000L
        assertFalse(timer.keepOn(isPlaying = false))

        assertTrue("playing again", timer.keepOn(isPlaying = true))
        assertTrue("a new pause counts from its own start", timer.keepOn(isPlaying = false))
        now += ScreenOnTimer.PAUSED_KEEP_SCREEN_ON_TIME - 1
        assertTrue(timer.keepOn(isPlaying = false))
    }

    @Test
    fun aTurnedVideoLocksOneLandscapeSide() {
        assertEquals(PlayerOrientation.SENSOR_LANDSCAPE, PlayerOrientation.of(rotated = false))
        assertEquals(PlayerOrientation.LANDSCAPE, PlayerOrientation.of(rotated = true))
    }
}
