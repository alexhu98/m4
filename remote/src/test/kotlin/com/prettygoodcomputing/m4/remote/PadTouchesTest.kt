package com.prettygoodcomputing.m4.remote

import android.view.MotionEvent
import com.prettygoodcomputing.m4.core.remote.GesturePad
import com.prettygoodcomputing.m4.core.remote.PadConfig
import com.prettygoodcomputing.m4.testing.FakeTimers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Android's MotionEvents through PadTouches into the pad, at density 1 on a 400 px pad. */
@RunWith(RobolectricTestRunner::class)
class PadTouchesTest {

    private val timers = FakeTimers()
    private val pad = GesturePad(PadConfig(density = 1f, xdpi = 160f, touchSlop = 8, honorsCanceledFlag = true), timers).apply {
        height = 400f
    }
    private val touches = PadTouches(pad)
    private val heard = mutableListOf<String>()

    init {
        pad.listener = object : GesturePad.Listener {
            override fun onFingerDown() {}

            override fun onGesture(gesture: GesturePad.Gesture) {
                heard += gesture.name
            }

            override fun onSwipe(gesture: GesturePad.Gesture, distance: Float, velocity: Float) {
                heard += "${gesture.name} ${distance.toInt()} ${if (velocity > 400f) "fast" else "slow"}"
            }

            override fun onJump(distance: Float, velocity: Float) {
                heard += "jump"
            }

            override fun onPinch(scale: Float, angle: Float) {
                heard += "pinch %.1f".format(scale)
            }
        }
    }

    private class Finger(val id: Int, val x: Float, val y: Float, val size: Float = 5f)

    private fun touch(time: Long, action: Int, vararg fingers: Finger, actionIndex: Int = 0, flags: Int = 0) {
        timers.advanceTo(time)
        val properties = fingers.map { MotionEvent.PointerProperties().apply { id = it.id; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = fingers.map { MotionEvent.PointerCoords().apply { x = it.x; y = it.y; touchMajor = it.size; pressure = 1f } }
        val event = MotionEvent.obtain(
            0L, time, action or (actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), fingers.size,
            properties.toTypedArray(), coords.toTypedArray(), 0, 0, 1f, 1f, 0, 0, 0, flags,
        )
        assertTrue(touches.onTouch(event))
        event.recycle()
    }

    @Test
    fun swipeGetsItsSpeedFromTheVelocityTrackerOnUp() {
        touch(0, MotionEvent.ACTION_DOWN, Finger(0, 200f, 100f))
        (1..5).forEach { touch(it * 10L, MotionEvent.ACTION_MOVE, Finger(0, 200f, 100f + it * 40f)) }
        touch(60, MotionEvent.ACTION_UP, Finger(0, 200f, 300f))
        assertEquals(listOf("SWIPE_DOWN 200 fast"), heard)
    }

    @Test
    fun slowSlideIsNoSwipe() {
        touch(0, MotionEvent.ACTION_DOWN, Finger(0, 200f, 100f))
        (1..5).forEach { touch(it * 400L, MotionEvent.ACTION_MOVE, Finger(0, 200f, 100f + it * 40f)) }
        touch(2400, MotionEvent.ACTION_UP, Finger(0, 200f, 300f))
        assertEquals(listOf("TAP"), heard)
    }

    @Test
    fun pinchReadsTheLiftingFingerToo() {
        touch(0, MotionEvent.ACTION_DOWN, Finger(0, 100f, 100f))
        touch(10, MotionEvent.ACTION_POINTER_DOWN, Finger(0, 100f, 100f), Finger(1, 200f, 100f), actionIndex = 1)
        touch(50, MotionEvent.ACTION_MOVE, Finger(0, 50f, 100f), Finger(1, 250f, 100f))
        touch(60, MotionEvent.ACTION_POINTER_UP, Finger(0, 50f, 100f), Finger(1, 300f, 100f), actionIndex = 1)
        assertEquals(listOf("pinch 2.5"), heard)
    }

    @Test
    fun touchTheSystemCanceledIsDropped() {
        touch(0, MotionEvent.ACTION_DOWN, Finger(0, 200f, 100f))
        touch(100, MotionEvent.ACTION_UP, Finger(0, 200f, 100f), flags = MotionEvent.FLAG_CANCELED)
        assertEquals(listOf("TAP"), heard)
        touch(200, MotionEvent.ACTION_DOWN, Finger(0, 200f, 100f))
        touch(300, MotionEvent.ACTION_UP, Finger(0, 200f, 100f))
        assertEquals(listOf("TAP", "TAP", "TAP_RELEASE"), heard)
    }

    @Test
    fun palmSizedContactIsIgnored() {
        touch(0, MotionEvent.ACTION_DOWN, Finger(0, 200f, 100f, size = 200f))
        touch(100, MotionEvent.ACTION_UP, Finger(0, 200f, 100f, size = 200f))
        timers.advanceTo(2000)
        assertEquals(emptyList<String>(), heard)
    }

    @Test
    fun touchBelowTheDividerIsBack() {
        touch(0, MotionEvent.ACTION_DOWN, Finger(0, 200f, 300f))
        touch(100, MotionEvent.ACTION_UP, Finger(0, 200f, 300f))
        assertEquals(listOf("BACK_TAP", "TAP_RELEASE"), heard)
    }
}
