package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import org.junit.Assert.assertEquals
import org.junit.Test

/** FaceDown on synthetic gravity values, on virtual time. */
class FaceDownTest {

    private val timers = FakeTimers()
    private val events = mutableListOf<String>()
    private val faceDown = FaceDown(timers, object : FaceDown.Listener {
        override fun onFaceDown() {
            events += "${timers.now} face down"
        }

        override fun onCoveredChanged(covered: Boolean) {
            events += "${timers.now} ${if (covered) "covered" else "uncovered"}"
        }
    })

    private fun gravity(vararg values: Pair<Long, Float>) {
        values.forEach { (time, z) ->
            timers.advanceTo(time)
            faceDown.onGravityChanged(z)
        }
    }

    @Test
    @Covers(393)
    fun belowMinusEightIsFaceDown() {
        gravity(0L to 9.8f, 100L to -7.9f, 200L to -8f, 300L to -8.01f)
        assertEquals(listOf("300 covered"), events)
    }

    @Test
    @Covers(393)
    fun staysFaceDownUntilAboveMinusFive() {
        gravity(0L to -9.8f, 100L to -6f, 200L to -5f, 300L to -4.99f)
        assertEquals(listOf("0 covered", "300 uncovered"), events)
    }

    @Test
    @Covers(393)
    fun slightlyTiltedPhoneDoesNotFlicker() {
        gravity(0L to -9.8f, 1000L to -7f, 1100L to -8.5f, 1200L to -6.5f, 1300L to -8.2f, 1400L to -5.5f)
        timers.advanceTo(2000)
        assertEquals(listOf("0 covered", "500 face down"), events)
    }

    @Test
    @Covers(393)
    fun tiltedFaceUpPhoneStaysUncovered() {
        gravity(0L to 0f, 100L to -4f, 200L to -7.5f, 300L to -6f)
        timers.advanceTo(2000)
        assertEquals(emptyList<String>(), events)
    }

    @Test
    @Covers(395)
    fun faceDownIsReportedAfterHalfASecond() {
        gravity(1000L to -9.8f)
        timers.advanceTo(1499)
        assertEquals(listOf("1000 covered"), events)
        timers.advanceTo(1500)
        assertEquals(listOf("1000 covered", "1500 face down"), events)
        timers.advanceTo(10000)
        assertEquals(2, events.size)
    }

    @Test
    @Covers(395)
    fun phonePassingThroughFaceDownIsNotReported() {
        gravity(0L to 9.8f, 1000L to -9.5f, 1499L to -3f)
        timers.advanceTo(5000)
        assertEquals(listOf("1000 covered", "1499 uncovered"), events)
    }

    @Test
    fun turningFaceDownAgainStartsTheHalfSecondAgain() {
        gravity(0L to -9.8f, 300L to 0f, 400L to -9.8f)
        timers.advanceTo(5000)
        assertEquals(listOf("0 covered", "300 uncovered", "400 covered", "900 face down"), events)
    }

    @Test
    fun stoppingFaceDownUncoversWithoutReporting() {
        gravity(0L to -9.8f)
        timers.advanceTo(200)
        faceDown.stop()
        timers.advanceTo(5000)
        faceDown.stop()
        assertEquals(listOf("0 covered", "200 uncovered"), events)
    }

    @Test
    fun stoppingFromTheCoveredCallbackReportsNoFaceDown() {
        val reports = mutableListOf<String>()
        lateinit var stopping: FaceDown
        stopping = FaceDown(timers, object : FaceDown.Listener {
            override fun onFaceDown() {
                reports += "face down"
            }

            override fun onCoveredChanged(covered: Boolean) {
                reports += if (covered) "covered" else "uncovered"
                if (covered) {
                    stopping.stop()
                }
            }
        })
        stopping.onGravityChanged(-9.8f)
        timers.advanceTo(5000)
        assertEquals(listOf("covered", "uncovered"), reports)
    }
}
