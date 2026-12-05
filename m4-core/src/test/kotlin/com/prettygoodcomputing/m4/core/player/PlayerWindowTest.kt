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

    @Test
    fun aFullWideScreenPadsTheTextAndSeekBarByTheCutout() {
        assertEquals(PlayerInsets(cutoutPadding = 111), PlayerInsets.of(ScreenSize(2229, 1080, 111), false, ROTATION_90))
        assertEquals(PlayerInsets(cutoutPadding = 111), PlayerInsets.of(ScreenSize(2229, 1080, 111), false, PlayerInsets.ROTATION_270))
        assertEquals("in multi-window mode", PlayerInsets(), PlayerInsets.of(ScreenSize(2229, 1080, 111), true, ROTATION_90))
    }

    @Test
    fun aWideScreenPadsThePlayer120PxAwayFromTheNavigationBar() {
        val wide = ScreenSize(2150, 1080, 40)
        assertEquals(PlayerInsets(paddingLeft = 120), PlayerInsets.of(wide, false, ROTATION_90))
        assertEquals(PlayerInsets(paddingRight = 120), PlayerInsets.of(wide, false, PlayerInsets.ROTATION_270))
        assertEquals(PlayerInsets(), PlayerInsets.of(wide, true, ROTATION_90))
    }

    @Test
    fun splitScreenFitsTheVideoWithNoPaddingAndKeepsTheCutoutPadding() {
        assertEquals(PlayerInsets(fitsVideo = true), PlayerInsets.of(ScreenSize(1080, 1000, 111), true, ROTATION_90))
        assertEquals(
            PlayerInsets(cutoutPadding = 111, fitsVideo = true),
            PlayerInsets.of(ScreenSize(1080, 1000, 111), true, ROTATION_90, lastCutoutPadding = 111),
        )
    }

    @Test
    fun otherScreensHaveNoPadding() {
        assertEquals(PlayerInsets(), PlayerInsets.of(ScreenSize(2207, 1008, 133), false, ROTATION_90))
        assertEquals(PlayerInsets(), PlayerInsets.of(ScreenSize(1600, 800), false, ROTATION_90))
    }

    @Test
    fun pictureInPictureTakesTheVideosShapeWithin9To16And16To9() {
        assertEquals(PictureInPictureAspect(4, 3), PictureInPicture.aspect(rotated = false, 4, 3))
        assertEquals(PictureInPictureAspect(1920, 1080), PictureInPicture.aspect(rotated = false, 1920, 1080))
        assertEquals(PictureInPictureAspect(1080, 1920), PictureInPicture.aspect(rotated = false, 1080, 1920))
        assertEquals("wider than 16:9", PictureInPictureAspect(16, 9), PictureInPicture.aspect(rotated = false, 640, 288))
        assertEquals("narrower than 9:16", PictureInPictureAspect(9, 16), PictureInPicture.aspect(rotated = false, 144, 320))
        assertEquals("size unknown", PictureInPictureAspect(16, 9), PictureInPicture.aspect(rotated = false, 0, 0))
        assertEquals("no height", PictureInPictureAspect(16, 9), PictureInPicture.aspect(rotated = false, 640, 0))
        assertEquals("a turned video", PictureInPictureAspect(9, 16), PictureInPicture.aspect(rotated = true, 1920, 1080))
        assertEquals("a turned video, size unknown", PictureInPictureAspect(9, 16), PictureInPicture.aspect(rotated = true, 0, 0))
    }

    @Test
    fun pictureInPictureOnlyOutsideQuietMode() {
        assertTrue(PictureInPicture.isSupported(quietMode = false))
        assertFalse(PictureInPicture.isSupported(quietMode = true))
    }

    private companion object {
        const val ROTATION_90 = 1
    }
}
