package com.prettygoodcomputing.m4.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The gesture rules' edges at 320 dpi (2 px per dp): 48 dp and 64 dp scale, 1000 px/s doesn't. */
class PlayerGesturesTest {
    private val gestures = PlayerGestures(densityDpi = 320)

    private fun fling(dx: Float, dy: Float, vx: Float, vy: Float, duration: Long = 600_000L) =
        gestures.fling(500f, 300f, 500f + dx, 300f + dy, vx, vy, duration)

    @Test
    fun middleHalfIsTheCentreWithBothEdgesOutside() {
        assertEquals(PanelZone.ANY, gestures.zone(200f, 800))
        assertEquals(PanelZone.CENTER, gestures.zone(200.5f, 800))
        assertEquals(PanelZone.CENTER, gestures.zone(599.5f, 800))
        assertEquals(PanelZone.ANY, gestures.zone(600f, 800))
    }

    @Test
    fun swipeNeedsMoreThan96PxAndMoreThan1000PxPerSecond() {
        assertEquals(GestureAction.None, fling(96f, 0f, 5000f, 0f))
        assertEquals(GestureAction.Jump(97f, 5000f), fling(97f, 0f, 5000f, 0f))
        assertEquals(GestureAction.None, fling(300f, 0f, 1000f, 0f))
        assertEquals(GestureAction.Jump(-300f, -1001f), fling(-300f, 0f, -1001f, 0f))
    }

    @Test
    fun theFasterAxisDecidesAndATieIsSideways() {
        assertEquals(GestureAction.Jump(200f, 2000f), fling(200f, 200f, 2000f, 2000f))
        assertEquals(GestureAction.Exit, fling(0f, 200f, 1999f, 2000f))
        assertEquals("a sideways swipe too short in x is nothing", GestureAction.None, fling(50f, 200f, 2000f, 1000f))
    }

    @Test
    fun diagonalNeedsMoreThan128PxSideways() {
        assertEquals(GestureAction.Exit, fling(128f, -200f, 1000f, -3000f))
        assertEquals(GestureAction.PlayPrevious(markFinished = false), fling(129f, -200f, 1000f, -3000f))
        assertEquals(GestureAction.PlayPrevious(markFinished = true), fling(-129f, -200f, -1000f, -3000f))
        assertEquals(GestureAction.PlayNext(markFinished = false), fling(129f, 200f, 1000f, 3000f))
        assertEquals(GestureAction.PlayNext(markFinished = true), fling(-129f, 200f, -1000f, 3000f))
    }

    @Test
    fun noSwipeWithoutASavedDuration() {
        assertEquals(GestureAction.None, fling(300f, 0f, 3000f, 0f, duration = 0L))
        assertEquals(GestureAction.None, fling(0f, 300f, 0f, 3000f, duration = 0L))
    }

    @Test
    fun tapsAndPressesActOnlyInTheCentre() {
        assertEquals(GestureAction.ToggleOverlay, gestures.tap(PanelZone.CENTER, playing = true))
        assertEquals(GestureAction.CloseToList, gestures.tap(PanelZone.CENTER, playing = false))
        assertEquals(GestureAction.None, gestures.tap(PanelZone.ANY, playing = false))
        assertEquals(GestureAction.PauseOrResume, gestures.doubleTap(PanelZone.CENTER))
        assertEquals(GestureAction.None, gestures.doubleTap(PanelZone.ANY))
        assertEquals(GestureAction.CloseToList, gestures.longPress(PanelZone.CENTER))
        assertEquals(GestureAction.None, gestures.longPress(PanelZone.ANY))
    }

    @Test
    fun overlayShowsFor30SecondsAndTogglesOnThatRule() {
        var now = 0L
        val overlay = OverlayTimer { now }
        assertFalse(overlay.isShown)
        overlay.toggle()
        assertTrue(overlay.isShown)
        now = OverlayTimer.SHOW_TIME
        assertTrue(overlay.isShown)
        now++
        assertFalse(overlay.isShown)
        overlay.show()
        overlay.toggle()
        assertFalse(overlay.isShown)
    }
}
