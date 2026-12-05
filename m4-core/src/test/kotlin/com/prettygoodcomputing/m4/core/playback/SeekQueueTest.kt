package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekQueueTest {
    private val timers = FakeTimers()
    private val seeks = mutableListOf<String>()
    private lateinit var queue: SeekQueue

    // the player's seekForward and seekBackward without the position update PlayerEngine's resume runs before each tap,
    // so taps can queue; each seek noted with the queue's fast flag
    private fun seekForward() {
        if (queue.forward()) {
            seeks += if (queue.fast) "F2" else "F"
            queue.seekStarted()
        }
    }

    private fun seekBackward() {
        if (queue.backward()) {
            seeks += "B"
            queue.seekStarted()
        }
    }

    init {
        queue = SeekQueue(timers, { timers.now }, ::seekForward, ::seekBackward)
    }

    private fun at(time: Long) = timers.advanceTo(time)

    // the player reaches STATE_READY at time, then the queue's 1 ms wait runs
    private fun readyAt(time: Long) {
        at(time)
        queue.onReady()
        at(time + SeekQueue.SEEK_REPEAT_DELAY_SHORT)
    }

    @Test
    @Covers(128)
    fun forwardTapsWhileASeekLoadsQueueUpToFiveAndRunOneAtATimeOnEachReady() {
        seekForward()
        repeat(7) { seekForward() }

        assertEquals(listOf("F"), seeks)
        assertEquals(5, queue.forwardCount)

        for (n in 1..5) {
            readyAt(n * 100L)
            assertEquals(n + 1, seeks.size)
            assertEquals(5 - n, queue.forwardCount)
        }
        readyAt(600L)
        assertEquals(List(6) { "F" }, seeks)
    }

    @Test
    @Covers(128)
    fun backTapsWhileASeekLoadsQueueUpToTwo() {
        seekBackward()
        repeat(4) { seekBackward() }

        assertEquals(2, queue.backwardCount)
        readyAt(100L)
        readyAt(200L)
        readyAt(300L)
        assertEquals(listOf("B", "B", "B"), seeks)
    }

    @Test
    @Covers(128)
    fun aTapTheOtherWayDropsTheQueuedTaps() {
        seekForward()
        repeat(3) { seekForward() }
        seekBackward()

        assertEquals(0, queue.forwardCount)
        assertEquals(1, queue.backwardCount)
        readyAt(100L)
        assertEquals(listOf("F", "B"), seeks)
    }

    @Test
    @Covers(128)
    fun aSeekHasLoadedOnADiscontinuityChangedTracksOrTheSecondPositionUpdate() {
        seekForward()
        queue.onPositionDiscontinuity()
        seekForward()
        queue.onTracksChanged()
        seekForward()
        queue.onPositionUpdate()
        seekForward()
        queue.onPositionUpdate()
        seekForward()

        assertEquals(List(4) { "F" }, seeks)
        assertEquals("the tap queued before the second update still waits for a ready", 1, queue.forwardCount)
        readyAt(100L)
        assertEquals(List(5) { "F" }, seeks)
    }

    @Test
    @Covers(128)
    fun aSeekToAnotherFileLoadsLikeAnyOtherAndPausingDropsTheQueue() {
        queue.fileSeekStarted()
        seekForward()
        seekForward()
        assertFalse(queue.ready)
        assertEquals(2, queue.forwardCount)

        queue.cancel()

        assertTrue(queue.ready)
        assertEquals(0, queue.forwardCount)
        readyAt(100L)
        assertEquals(emptyList<String>(), seeks)
    }

    @Test
    fun aRepeatSeeksOnEachReadyThreeHundredMillisecondsAfterTheLastSeekStarted() {
        at(1_000L)
        queue.startForwardRepeat()
        assertEquals(listOf("F"), seeks)

        at(1_120L)
        queue.onReady()
        at(1_299L)
        assertEquals("waits 300 ms from the seek", 1, seeks.size)
        at(1_300L)
        assertEquals(2, seeks.size)

        at(1_900L)
        queue.onReady()
        assertEquals("a slow load waits only 1 ms", 1L, queue.delay(1_900L))
        at(1_901L)
        assertEquals(3, seeks.size)
        assertEquals(1, queue.forwardCount)
        assertTrue(queue.repeat)
    }

    @Test
    fun fastDoublesTheRepeatsStepAndATapStopsTheRepeatAfterTheCountItLeft() {
        queue.startForwardRepeat()
        queue.toggleFast()
        readyAt(300L)
        assertEquals(listOf("F", "F2"), seeks)

        queue.onPositionDiscontinuity()
        seekForward()

        assertFalse(queue.repeat)
        assertFalse(queue.fast)
        assertEquals(listOf("F", "F2", "F"), seeks)
        readyAt(1_000L)
        readyAt(2_000L)
        readyAt(3_000L)
        assertEquals("as in K4, the repeat's count of 1 runs once more", listOf("F", "F2", "F", "F"), seeks)
    }

    @Test
    fun aBackwardRepeatRunsUntilCancelled() {
        queue.startBackwardRepeat()
        readyAt(300L)
        readyAt(600L)
        assertEquals(listOf("B", "B", "B"), seeks)

        queue.cancelPending()
        readyAt(900L)

        assertEquals(3, seeks.size)
        assertFalse(queue.repeat)
    }

    @Test
    fun releasingDropsAWaitingSeek() {
        seekForward()
        seekForward()
        at(100L)
        queue.onReady()

        queue.release()
        at(200L)

        assertEquals(listOf("F"), seeks)
    }
}
