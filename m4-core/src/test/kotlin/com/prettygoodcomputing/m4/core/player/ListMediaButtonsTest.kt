package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import org.junit.Assert.assertEquals
import org.junit.Test

/** The list's media buttons on a virtual clock, with Android's 300 ms double tap time. */
class ListMediaButtonsTest {
    private val timers = FakeTimers()
    private val calls = mutableListOf<String>()
    private val buttons = ListMediaButtons(timers, DOUBLE_TAP, onPlay = { calls += "play" }, onStop = { calls += "stop" })

    @Test
    @Covers(251)
    fun playPlaysAndStopExitsAtOnce() {
        buttons.press(MediaButton.PLAY, 0)
        assertEquals(listOf("play"), calls)
        buttons.press(MediaButton.STOP, 0)
        assertEquals(listOf("play", "stop"), calls)
    }

    @Test
    @Covers(251)
    fun pauseNextPreviousFastForwardAndRewindDoNothing() {
        listOf(MediaButton.PAUSE, MediaButton.NEXT, MediaButton.PREVIOUS, MediaButton.FAST_FORWARD, MediaButton.REWIND)
            .forEach { buttons.press(it, 0) }
        timers.advanceTo(DOUBLE_TAP * 2)
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    @Covers(251)
    fun playPausePlaysOnceNoSecondPressCanFollow() {
        buttons.press(MediaButton.PLAY_PAUSE, 0)
        timers.advanceTo(DOUBLE_TAP - 1)
        assertEquals(emptyList<String>(), calls)
        timers.advanceTo(DOUBLE_TAP)
        assertEquals(listOf("play"), calls)
    }

    @Test
    @Covers(251)
    fun aDoubleTapOfPlayPauseIsNextSoNothingPlays() {
        buttons.press(MediaButton.PLAY_PAUSE, 0)
        timers.advanceTo(DOUBLE_TAP - 1)
        buttons.press(MediaButton.PLAY_PAUSE, 0)
        timers.advanceTo(DOUBLE_TAP * 3)
        assertEquals(emptyList<String>(), calls)

        buttons.press(MediaButton.PLAY_PAUSE, 0)
        timers.advanceTo(DOUBLE_TAP * 5)
        assertEquals(listOf("play"), calls)
    }

    @Test
    fun aHeldPlayPauseOrAnotherKeyPlaysTheWaitingPressAtOnce() {
        buttons.press(MediaButton.PLAY_PAUSE, 0)
        buttons.press(MediaButton.PLAY_PAUSE, 1)
        assertEquals(listOf("play"), calls)
        buttons.press(MediaButton.PLAY_PAUSE, 2)
        assertEquals(listOf("play"), calls)

        timers.advanceTo(DOUBLE_TAP * 2)
        buttons.press(MediaButton.PLAY_PAUSE, 0)
        buttons.press(MediaButton.STOP, 0)
        assertEquals(listOf("play", "play", "stop"), calls)
        timers.advanceTo(DOUBLE_TAP * 4)
        assertEquals(listOf("play", "play", "stop"), calls)
    }

    @Test
    fun cancelDropsAWaitingPress() {
        buttons.press(MediaButton.PLAY_PAUSE, 0)
        buttons.cancel()
        timers.advanceTo(DOUBLE_TAP * 2)
        assertEquals(emptyList<String>(), calls)
    }

    private companion object {
        const val DOUBLE_TAP = 300L
    }
}
