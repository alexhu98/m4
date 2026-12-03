package com.prettygoodcomputing.m4.core.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GestureMathTest {

    @Test
    fun fastUpwardSwipeIsUp() {
        assertEquals(GestureMath.Swipe.Up(false, 100f, 800f), GestureMath.classifySwipe(10f, -100f, 50f, -800f))
    }

    @Test
    fun fastDownwardSwipeIsDown() {
        assertEquals(GestureMath.Swipe.Down(false, 100f, 800f), GestureMath.classifySwipe(10f, 100f, 50f, 800f))
    }

    @Test
    fun verticalSwipeDriftingLeftPastTheDiagonalDriftDriftsLeft() {
        assertEquals(GestureMath.Swipe.Down(true, 150f, 900f), GestureMath.classifySwipe(-70f, 150f, -300f, 900f))
        assertEquals(GestureMath.Swipe.Up(true, 150f, 900f), GestureMath.classifySwipe(-70f, -150f, -300f, -900f))
    }

    @Test
    fun verticalSwipeDriftingRightOrBarelyLeftDoesNotDriftLeft() {
        assertEquals(GestureMath.Swipe.Down(false, 150f, 900f), GestureMath.classifySwipe(70f, 150f, 300f, 900f))
        assertEquals(GestureMath.Swipe.Up(false, 150f, 900f), GestureMath.classifySwipe(-60f, -150f, -300f, -900f))
    }

    @Test
    fun fastSidewaysSwipeIsAJump() {
        assertEquals(GestureMath.Swipe.Sideways(-120f, -900f), GestureMath.classifySwipe(-120f, 5f, -900f, 30f))
    }

    @Test
    fun equalVelocitiesCountAsSideways() {
        assertEquals(GestureMath.Swipe.Sideways(100f, 600f), GestureMath.classifySwipe(100f, 100f, 600f, 600f))
    }

    @Test
    fun shortOrSlowSwipeIsNothing() {
        assertNull(GestureMath.classifySwipe(0f, 40f, 0f, 800f))
        assertNull(GestureMath.classifySwipe(0f, 100f, 0f, 300f))
    }

    @Test
    fun spreadIsTheRatioOfTheSpans() {
        assertEquals(1.5f, GestureMath.getSpread(100f, 0f, 150f, 0f)!!, 0.0001f)
        assertEquals(0.5f, GestureMath.getSpread(0f, 200f, 0f, 100f)!!, 0.0001f)
    }

    @Test
    fun fingersLandingTogetherHaveNoSpread() {
        assertNull(GestureMath.getSpread(0f, 0f, 100f, 0f))
    }

    @Test
    fun turnIsInDegrees() {
        assertEquals(90f, GestureMath.getTurn(1f, 0f, 0f, 1f), 0.001f)
        assertEquals(-90f, GestureMath.getTurn(1f, 0f, 0f, -1f), 0.001f)
    }

    @Test
    fun turnTakesTheShorterWayRound() {
        val down170 = Math.toRadians(170.0)
        val nowMinus170 = Math.toRadians(-170.0)
        val turn = GestureMath.getTurn(
            Math.cos(down170).toFloat(), Math.sin(down170).toFloat(),
            Math.cos(nowMinus170).toFloat(), Math.sin(nowMinus170).toFloat()
        )
        assertEquals(20f, turn, 0.01f)
    }

    @Test
    fun topLeftCornerIsASixtyDpSquare() {
        assertEquals(true, GestureMath.isInTopLeftCorner(10f, 10f))
        assertEquals(true, GestureMath.isInTopLeftCorner(0f, 59f))
        assertEquals(true, GestureMath.isInTopLeftCorner(45f, 45f))
        assertEquals(false, GestureMath.isInTopLeftCorner(61f, 10f))
        assertEquals(false, GestureMath.isInTopLeftCorner(10f, 61f))
        assertEquals(false, GestureMath.isInTopLeftCorner(400f, 0f))
    }
}
