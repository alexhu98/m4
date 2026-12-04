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

    private fun tapPlayPause() {
        buttons.press(MediaButton.PLAY_PAUSE, 0)
        buttons.release(MediaButton.PLAY_PAUSE)
    }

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
    fun pauseNextPreviousFastForwardRewindRecordAndAudioTrackDoNothing() {
        listOf(
            MediaButton.PAUSE,
            MediaButton.NEXT,
            MediaButton.PREVIOUS,
            MediaButton.FAST_FORWARD,
            MediaButton.REWIND,
            MediaButton.RECORD,
            MediaButton.AUDIO_TRACK,
        ).forEach {
            buttons.press(it, 0)
            buttons.release(it)
        }
        timers.advanceTo(DOUBLE_TAP * 2)
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    @Covers(251)
    fun playPausePlaysOnceNoSecondPressCanFollow() {
        tapPlayPause()
        timers.advanceTo(DOUBLE_TAP - 1)
        assertEquals(emptyList<String>(), calls)
        timers.advanceTo(DOUBLE_TAP)
        assertEquals(listOf("play"), calls)
    }

    @Test
    @Covers(251)
    fun aDoubleTapOfPlayPauseIsNextSoNothingPlays() {
        tapPlayPause()
        timers.advanceTo(DOUBLE_TAP - 1)
        tapPlayPause()
        timers.advanceTo(DOUBLE_TAP * 3)
        assertEquals(emptyList<String>(), calls)

        tapPlayPause()
        timers.advanceTo(DOUBLE_TAP * 5)
        assertEquals(listOf("play"), calls)
    }

    @Test
    fun playPauseWaitsFromItsRelease() {
        buttons.press(MediaButton.PLAY_PAUSE, 0)
        timers.advanceTo(DOUBLE_TAP * 2)
        assertEquals(emptyList<String>(), calls)
        buttons.release(MediaButton.PLAY_PAUSE)
        timers.advanceTo(DOUBLE_TAP * 3 - 1)
        assertEquals(emptyList<String>(), calls)
        timers.advanceTo(DOUBLE_TAP * 3)
        assertEquals(listOf("play"), calls)
    }

    @Test
    fun aHeldPlayPauseDoesNothing() {
        buttons.press(MediaButton.PLAY_PAUSE, 0)
        buttons.press(MediaButton.PLAY_PAUSE, 1)
        buttons.press(MediaButton.PLAY_PAUSE, 2)
        buttons.release(MediaButton.PLAY_PAUSE)
        timers.advanceTo(DOUBLE_TAP * 2)
        assertEquals(emptyList<String>(), calls)

        tapPlayPause()
        timers.advanceTo(DOUBLE_TAP * 4)
        assertEquals(listOf("play"), calls)
    }

    @Test
    fun anotherKeyPlaysTheWaitingPlayPauseAtOnceAndDropsAHeldOne() {
        tapPlayPause()
        buttons.press(MediaButton.STOP, 0)
        assertEquals(listOf("play", "stop"), calls)
        timers.advanceTo(DOUBLE_TAP * 2)
        assertEquals(listOf("play", "stop"), calls)

        buttons.press(MediaButton.PLAY_PAUSE, 0)
        buttons.press(MediaButton.NEXT, 0)
        buttons.release(MediaButton.PLAY_PAUSE)
        timers.advanceTo(DOUBLE_TAP * 4)
        assertEquals(listOf("play", "stop"), calls)
    }

    @Test
    fun cancelDropsAWaitingOrHeldPress() {
        tapPlayPause()
        buttons.cancel()
        timers.advanceTo(DOUBLE_TAP * 2)
        assertEquals(emptyList<String>(), calls)

        buttons.press(MediaButton.PLAY_PAUSE, 0)
        buttons.cancel()
        buttons.release(MediaButton.PLAY_PAUSE)
        timers.advanceTo(DOUBLE_TAP * 4)
        assertEquals(emptyList<String>(), calls)
    }

    private companion object {
        const val DOUBLE_TAP = 300L
    }
}
