package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The panels' sampling on a virtual clock, with frame copies of one grey or of columns of grey. */
class PanelSamplerTest {
    private val timers = FakeTimers()
    private val sampleTimes = mutableListOf<Long>()
    private var switches = 0
    private var frame: PanelFrame? = grey(0.2f)
    private val sampler = PanelSampler(
        timers,
        { timers.now },
        takeFrame = { sampleTimes += timers.now; frame },
        onSwitch = { switches++ },
    )

    @Test
    @Covers(197)
    fun aFrameIsSampledAtOnceAndThenEveryFiveHundredMillisecondsUntilStopped() {
        sampler.start()
        assertTrue(sampler.isSampling)
        timers.advanceTo(0)
        assertEquals(listOf(0L), sampleTimes)
        timers.advanceTo(499)
        assertEquals(listOf(0L), sampleTimes)
        timers.advanceTo(1_500)
        assertEquals(listOf(0L, 500L, 1_000L, 1_500L), sampleTimes)

        sampler.start()
        timers.advanceTo(1_999)
        assertEquals(listOf(0L, 500L, 1_000L, 1_500L), sampleTimes)

        sampler.stop()
        assertFalse(sampler.isSampling)
        timers.advanceTo(10_000)
        assertEquals(4, sampleTimes.size)
    }

    @Test
    @Covers(197)
    fun theCopyIsASixthOfTheVideoViewAndAtLeastOnePixel() {
        assertEquals(390, PanelSampler.copySide(2340))
        assertEquals(180, PanelSampler.copySide(1080))
        assertEquals(1, PanelSampler.copySide(11))
        assertEquals(2, PanelSampler.copySide(12))
        assertEquals(1, PanelSampler.copySide(0))
    }

    @Test
    @Covers(197)
    fun aPanelsBrightnessIsTheAverageOfTheCopysPixelsUnderItsBox() {
        val grey = grey(0.5f)
        assertEquals(128 / 255f, PanelSampler.averageLuma(grey, box(0f, 0f, 12f, 6f)), 1e-4f)

        val red = PanelFrame(2, 1, IntArray(2) { 0xFFFF0000.toInt() }, emptyList())
        assertEquals(0.299f, PanelSampler.averageLuma(red, box(0f, 0f, 2f, 1f)), 1e-4f)

        // black columns 0-5 and white 6-11: the box over columns 3-8 is half white, its edges' pixels counted whole
        val halves = PanelFrame(12, 6, IntArray(72) { if (it % 12 < 6) BLACK else WHITE }, emptyList())
        assertEquals(0.5f, PanelSampler.averageLuma(halves, box(3f, 0f, 9f, 6f)), 1e-4f)
        assertEquals(0.5f, PanelSampler.averageLuma(halves, box(3.5f, 1.5f, 8.5f, 4.5f)), 1e-4f)

        // a box reaching past the copy's edge is divided by its whole area, so it reads darker
        val white = PanelFrame(12, 6, IntArray(72) { WHITE }, emptyList())
        assertEquals(0.5f, PanelSampler.averageLuma(white, box(6f, 0f, 18f, 6f)), 1e-4f)
        assertEquals(0f, PanelSampler.averageLuma(white, box(4f, 4f, 4f, 6f)), 0f)
    }

    @Test
    @Covers(197, 198)
    fun eachPanelIsPickedByTheMiddleFirstThenHeldSixHundredMillisecondsSoTheNextSampleCannotSwitchIt() {
        frame = PanelFrame(12, 6, IntArray(72) { if (it % 12 < 6) BLACK else WHITE }, listOf(
            box(0f, 0f, 6f, 6f, "panel false true"),
            box(6f, 0f, 12f, 6f, "panel true true"),
        ))
        sampler.start()
        assertNull(sampler.whiteText("panel false true"))
        timers.advanceTo(0)
        assertEquals(true, sampler.whiteText("panel false true"))
        assertEquals(false, sampler.whiteText("panel true true"))
        assertEquals(1, switches)

        frame = PanelFrame(12, 6, IntArray(72) { if (it % 12 < 6) WHITE else BLACK }, frame!!.boxes)
        timers.advanceTo(500)
        assertEquals(true, sampler.whiteText("panel false true"))
        assertEquals(false, sampler.whiteText("panel true true"))
        assertEquals(1, switches)

        timers.advanceTo(1_000)
        assertEquals(false, sampler.whiteText("panel false true"))
        assertEquals(true, sampler.whiteText("panel true true"))
        assertEquals(2, switches)

        timers.advanceTo(2_000)
        assertEquals(2, switches)
    }

    @Test
    @Covers(200)
    fun hiddenForMoreThanASecondThePanelsColoursAreWorkedOutAgain() {
        frame = grey(0.2f, listOf(box(0f, 0f, 12f, 6f, "panel")))
        sampler.start()
        timers.advanceTo(0)
        assertEquals(true, sampler.whiteText("panel"))

        frame = grey(0.55f, frame!!.boxes)
        timers.advanceTo(100)
        sampler.stop()
        timers.advanceTo(1_100)
        sampler.start()
        timers.advanceTo(1_100)
        assertEquals(true, sampler.whiteText("panel"))

        timers.advanceTo(1_200)
        sampler.stop()
        timers.advanceTo(2_201)
        sampler.start()
        assertNull(sampler.whiteText("panel"))
        timers.advanceTo(2_201)
        assertEquals(false, sampler.whiteText("panel"))
        assertEquals(2, switches)
    }

    @Test
    fun noFrameSkipsTheSampleButKeepsTheTimer() {
        frame = null
        sampler.start()
        timers.advanceTo(0)
        assertEquals(0, switches)
        frame = grey(0.8f, listOf(box(0f, 0f, 12f, 6f, "panel")))
        timers.advanceTo(500)
        assertEquals(false, sampler.whiteText("panel"))
        assertEquals(1, switches)
    }

    @Test
    fun aStopAndStartFromOnSwitchLeavesOneTimerWhichTheNextStopEnds() {
        frame = grey(0.2f, listOf(box(0f, 0f, 12f, 6f, "panel")))
        lateinit var restarting: PanelSampler
        var restarted = false
        restarting = PanelSampler(timers, { timers.now }, takeFrame = { sampleTimes += timers.now; frame }, onSwitch = {
            if (!restarted) {
                restarted = true
                restarting.stop()
                restarting.start()
            }
        })
        restarting.start()
        timers.advanceTo(1_000)
        assertEquals(listOf(0L, 0L, 500L, 1_000L), sampleTimes)

        restarting.stop()
        timers.advanceTo(10_000)
        assertEquals(4, sampleTimes.size)
    }

    @Test
    fun clearForgetsEveryShade() {
        frame = grey(0.8f, listOf(box(0f, 0f, 12f, 6f, "panel")))
        sampler.start()
        timers.advanceTo(0)
        sampler.clear()
        assertNull(sampler.whiteText("panel"))
        frame = grey(0.2f, frame!!.boxes)
        timers.advanceTo(500)
        assertEquals(true, sampler.whiteText("panel"))
    }

    private fun box(left: Float, top: Float, right: Float, bottom: Float, key: String = "panel") =
        PanelBox(key, left, top, right, bottom)

    private fun grey(luma: Float, boxes: List<PanelBox> = emptyList()): PanelFrame {
        val level = Math.round(luma * 255)
        val pixel = (0xFF shl 24) or (level shl 16) or (level shl 8) or level
        return PanelFrame(12, 6, IntArray(72) { pixel }, boxes)
    }

    private companion object {
        const val BLACK = 0xFF000000.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
    }
}
