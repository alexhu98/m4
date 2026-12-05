package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.testing.FakeTimers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The player window's rules: the screen kept on while playing and 15 min after a pause, the landscape lock, the side
 * picked when lying back, the padding and picture-in-picture.
 */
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

    @Test
    fun aLandscapeSideHeld500MsIsApplied() {
        val timers = FakeTimers()
        val applied = mutableListOf<LandscapeSide>()
        val listener = LandscapeSideListener(timers) { applied += it }
        listener.onOrientation(270)
        timers.advanceTo(LandscapeSideListener.LANDSCAPE_SIDE_DELAY - 1)
        assertEquals(emptyList<LandscapeSide>(), applied)
        listener.onOrientation(250)
        timers.advanceTo(LandscapeSideListener.LANDSCAPE_SIDE_DELAY)
        assertEquals("the same side keeps its wait", listOf(LandscapeSide.LANDSCAPE), applied)

        listener.onOrientation(90)
        timers.advanceTo(timers.now + 300)
        listener.onOrientation(-1)
        timers.advanceTo(timers.now + 1_000)
        assertEquals("flat cancels the wait", listOf(LandscapeSide.LANDSCAPE), applied)

        listener.onOrientation(100)
        timers.advanceTo(timers.now + 300)
        listener.onOrientation(280)
        timers.advanceTo(timers.now + 300)
        assertEquals("a new side starts over", listOf(LandscapeSide.LANDSCAPE), applied)
        timers.advanceTo(timers.now + 200)
        assertEquals(listOf(LandscapeSide.LANDSCAPE, LandscapeSide.LANDSCAPE), applied)

        listener.onOrientation(60)
        listener.cancel()
        timers.advanceTo(timers.now + 1_000)
        assertEquals(2, applied.size)

        listener.onOrientation(70)
        timers.advanceTo(timers.now + LandscapeSideListener.LANDSCAPE_SIDE_DELAY)
        assertEquals("the side read again after a cancel", LandscapeSide.REVERSE_LANDSCAPE, applied.last())
    }

    @Test
    fun landscapeSidesByTheAngle() {
        assertEquals(LandscapeSide.LANDSCAPE, LandscapeSideListener.sideOf(240))
        assertEquals(LandscapeSide.LANDSCAPE, LandscapeSideListener.sideOf(300))
        assertEquals(LandscapeSide.REVERSE_LANDSCAPE, LandscapeSideListener.sideOf(60))
        assertEquals(LandscapeSide.REVERSE_LANDSCAPE, LandscapeSideListener.sideOf(120))
        listOf(-1, 0, 59, 121, 180, 239, 301, 359).forEach { assertNull("$it degrees", LandscapeSideListener.sideOf(it)) }
    }

    @Test
    fun theSideIsAskedForOnlyWithAnUnturnedVideoShownFullScreenOnTheOtherSide() {
        val side = LandscapeSide.REVERSE_LANDSCAPE
        assertEquals(side, LandscapeSideListener.toRequest(side, playerShown = true, inPictureInPicture = false, rotated = false, ROTATION_90))
        assertEquals(side, LandscapeSideListener.toRequest(side, playerShown = true, inPictureInPicture = false, rotated = false, 0))
        assertNull("already shown", LandscapeSideListener.toRequest(side, true, false, false, ROTATION_270))
        assertEquals(LandscapeSide.LANDSCAPE, LandscapeSideListener.toRequest(LandscapeSide.LANDSCAPE, true, false, false, ROTATION_270))
        assertNull("already shown", LandscapeSideListener.toRequest(LandscapeSide.LANDSCAPE, true, false, false, ROTATION_90))
        assertNull("the list", LandscapeSideListener.toRequest(side, playerShown = false, false, false, ROTATION_90))
        assertNull("picture-in-picture", LandscapeSideListener.toRequest(side, true, inPictureInPicture = true, false, ROTATION_90))
        assertNull("a turned video", LandscapeSideListener.toRequest(side, true, false, rotated = true, ROTATION_90))
    }

    private companion object {
        const val ROTATION_90 = 1
        const val ROTATION_270 = 3
    }
}
