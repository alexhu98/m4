package com.prettygoodcomputing.m4.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Test

/** The player's volume key rules, the volume bar's 5 s on K4's 1 s tick and the list's second volume down at 0. */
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
    @Covers(287)
    fun inTheListASecondVolumeDownAtZeroWithinFiveSecondsOfTheLastIsTheSecondPress() {
        var now = 1_000_000L
        val down = ListVolumeDown { now }
        assertFalse("the first press never is", down.press(volume = 0))
        now += ListVolumeDown.DOUBLE_TAP - 1
        assertTrue(down.press(volume = 0))
        now += 100
        assertTrue("a repeat after it is too", down.press(volume = 0))
        now += ListVolumeDown.DOUBLE_TAP
        assertFalse("5 s after the last isn't", down.press(volume = 0))
        now += 100
        assertFalse("above 0 isn't", down.press(volume = 1))
        now += 100
        assertTrue("the last press needn't have been at 0", down.press(volume = 0))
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
