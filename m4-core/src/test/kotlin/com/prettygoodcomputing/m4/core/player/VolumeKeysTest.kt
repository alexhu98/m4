package com.prettygoodcomputing.m4.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The player's volume key rules and the volume bar's 5 s on K4's 1 s tick. */
class VolumeKeysTest {
    @Test
    fun volumeUpResumesWhilePausedAndRaisesWhilePlaying() {
        assertEquals(VolumeKeyAction.RESUME, VolumeKeys.action(VolumeKey.UP, playing = false, volume = 0))
        assertEquals(VolumeKeyAction.RESUME, VolumeKeys.action(VolumeKey.UP, playing = false, volume = 15))
        assertEquals(VolumeKeyAction.RAISE, VolumeKeys.action(VolumeKey.UP, playing = true, volume = 0))
        assertEquals(VolumeKeyAction.RAISE, VolumeKeys.action(VolumeKey.UP, playing = true, volume = 15))
    }

    @Test
    fun volumeDownLowersAndAtZeroPausesOrClosesToTheList() {
        assertEquals(VolumeKeyAction.LOWER, VolumeKeys.action(VolumeKey.DOWN, playing = true, volume = 1))
        assertEquals(VolumeKeyAction.LOWER, VolumeKeys.action(VolumeKey.DOWN, playing = false, volume = 1))
        assertEquals(VolumeKeyAction.PAUSE, VolumeKeys.action(VolumeKey.DOWN, playing = true, volume = 0))
        assertEquals(VolumeKeyAction.CLOSE_TO_LIST, VolumeKeys.action(VolumeKey.DOWN, playing = false, volume = 0))
    }

    @Test
    fun volumeBarKeepsTheVolumeItWasShownWithAndHidesOnTheFirstTickPastFiveSeconds() {
        var now = 1_000_000L
        val bar = VolumeBarTimer { now }
        assertFalse(bar.isShown)
        bar.tick()
        assertFalse(bar.isShown)
        bar.show(volume = 4, maxVolume = 15)
        assertTrue(bar.isShown)
        assertEquals(4, bar.progress)
        assertEquals(15, bar.max)
        now += VolumeBarTimer.SHOW_TIME
        bar.tick()
        assertTrue(bar.isShown)
        bar.show(volume = 5, maxVolume = 15)
        now += VolumeBarTimer.SHOW_TIME + 1
        assertTrue("only a tick hides it", bar.isShown)
        bar.tick()
        assertFalse(bar.isShown)
        assertEquals(5, bar.progress)
    }
}
