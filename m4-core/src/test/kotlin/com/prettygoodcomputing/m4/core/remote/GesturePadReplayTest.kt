package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.RemoteGestures
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Every case K4's GesturePadRecordingTest recorded, replayed through M4's GesturePad. */
@RunWith(Parameterized::class)
class GesturePadReplayTest(private val name: String, private val case: RemoteGestures.Case) {

    private val environment = recording.environment

    @Test
    @Covers(370, 376, 377)
    fun matchesK4() {
        assertEquals(environment.palmSize, config.palmSize, 0.001f)
        assertEquals(environment.moveSlop, config.moveSlop, 0f)
        val timers = FakeTimers()
        val pad = GesturePad(config, timers)
        pad.height = environment.height.toFloat()
        val outputs = mutableListOf<RemoteGestures.Output>()
        pad.listener = object : GesturePad.Listener {
            override fun onFingerDown() {
                outputs += RemoteGestures.Output(timers.now, "fingerDown")
            }

            override fun onGesture(gesture: GesturePad.Gesture) {
                outputs += RemoteGestures.Output(timers.now, "gesture", gesture.name)
            }

            override fun onSwipe(gesture: GesturePad.Gesture, distance: Float, velocity: Float) {
                outputs += RemoteGestures.Output(timers.now, "swipe", gesture.name, distance = distance, velocity = velocity)
            }

            override fun onJump(distance: Float, velocity: Float) {
                outputs += RemoteGestures.Output(timers.now, "jump", distance = distance, velocity = velocity)
            }

            override fun onPinch(scale: Float, angle: Float) {
                outputs += RemoteGestures.Output(timers.now, "pinch", scale = scale, angle = angle)
            }
        }
        case.steps.forEach { step ->
            timers.advanceTo(step.t)
            val slowTap = step.slowTap
            val touchEnabled = step.touchEnabled
            when {
                slowTap != null -> pad.slowTap = slowTap
                touchEnabled != null -> pad.touchEnabled = touchEnabled
                else -> pad.onTouch(step.toTouchEvent())
            }
        }
        timers.advanceTo(case.end)
        assertEquals(case.outputs.map { it.withoutNumbers() }, outputs.map { it.withoutNumbers() })
        case.outputs.zip(outputs).forEach { (expected, actual) ->
            assertClose(expected.distance, actual.distance)
            assertClose(expected.velocity, actual.velocity)
            assertClose(expected.scale, actual.scale)
            assertClose(expected.angle, actual.angle)
        }
    }

    private fun RemoteGestures.Output.withoutNumbers() = copy(distance = null, velocity = null, scale = null, angle = null)

    private fun assertClose(expected: Float?, actual: Float?) {
        if (expected == null || actual == null) {
            assertEquals(expected, actual)
        } else {
            assertEquals(expected, actual, 0.0001f * maxOf(1f, kotlin.math.abs(expected)))
        }
    }

    private fun RemoteGestures.Step.toTouchEvent() = TouchEvent(
        action = when (action) {
            "down" -> TouchAction.DOWN
            "pointer_down" -> TouchAction.POINTER_DOWN
            "move" -> TouchAction.MOVE
            "pointer_up" -> TouchAction.POINTER_UP
            "up" -> TouchAction.UP
            "cancel" -> TouchAction.CANCEL
            else -> error("unknown action $action")
        },
        actionIndex = index ?: 0,
        pointers = pointers.orEmpty().map { TouchPointer(it.id, it.x, it.y, it.major) },
        canceled = canceled == true,
        velocityX = vx ?: 0f,
        velocityY = vy ?: 0f,
    )

    companion object {
        private val recording = RemoteGestures.load()
        private val config = recording.environment.let {
            PadConfig(it.density, it.xdpi, it.touchSlop, honorsCanceledFlag = it.sdk >= 33)
        }

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun cases() = recording.cases.map { arrayOf(it.name, it) }
    }
}
