package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.playback.FocusRules.Action
import com.prettygoodcomputing.m4.core.playback.FocusRules.Change
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Test

class FocusRulesTest {
    private var now = 1_000_000L
    private val rules = FocusRules { now }

    private fun change(change: Change, playing: Boolean = true, active: Boolean = true) = rules.onChange(change, playing, active)

    @Test
    @Covers(228)
    fun aFullLossStopsWhateverPlaysAndTheSoundComingBackResumesNothing() {
        assertEquals(Action.STOP, change(Change.LOSS))
        assertEquals(Action.STOP, change(Change.LOSS, playing = false))
        assertEquals(Action.NONE, change(Change.GAIN, playing = false))
    }

    @Test
    @Covers(229)
    fun aCallPausesAndTheSoundComingBackWithin60SecondsResumes() {
        assertEquals(Action.PAUSE, change(Change.LOSS_TRANSIENT))
        now += FocusRules.MAX_RESUME_TIME - 1
        assertEquals(Action.RESUME, change(Change.GAIN, playing = false))
        assertEquals("only once", Action.NONE, change(Change.GAIN, playing = false))
    }

    @Test
    @Covers(229)
    fun theSoundComingBack60SecondsOrMoreAfterTheLossLeavesItPaused() {
        assertEquals(Action.PAUSE, change(Change.LOSS_TRANSIENT))
        now += FocusRules.MAX_RESUME_TIME
        assertEquals(Action.NONE, change(Change.GAIN, playing = false))
    }

    @Test
    @Covers(229)
    fun duckingPausesOnlyWhilePlayingAndResumesWithin60Seconds() {
        assertEquals(Action.NONE, change(Change.LOSS_TRANSIENT_CAN_DUCK, playing = false))
        assertEquals("nothing was paused by the loss", Action.NONE, change(Change.GAIN, playing = false))

        assertEquals(Action.PAUSE, change(Change.LOSS_TRANSIENT_CAN_DUCK))
        now += 30_000L
        assertEquals(Action.RESUME, change(Change.GAIN, playing = false))
    }

    @Test
    @Covers(229)
    fun aShortLossResumesOnlyAPlayerItPausedTimedFromTheLatestLoss() {
        assertEquals("paused already: K4 still pauses it", Action.PAUSE, change(Change.LOSS_TRANSIENT, playing = false))
        assertEquals(Action.NONE, change(Change.GAIN, playing = false))

        assertEquals(Action.PAUSE, change(Change.LOSS_TRANSIENT))
        now += 50_000L
        assertEquals("a second loss while paused keeps the resume", Action.PAUSE, change(Change.LOSS_TRANSIENT, playing = false))
        now += 50_000L
        assertEquals("timed from the second loss", Action.RESUME, change(Change.GAIN, playing = false))
    }

    @Test
    @Covers(229)
    fun aResumeOrStopInBetweenOrAReleasedPlayerCancelsTheResume() {
        assertEquals(Action.PAUSE, change(Change.LOSS_TRANSIENT))
        rules.clearResume()
        assertEquals(Action.NONE, change(Change.GAIN))

        assertEquals(Action.PAUSE, change(Change.LOSS_TRANSIENT))
        assertEquals(Action.NONE, change(Change.GAIN, playing = false, active = false))

        assertEquals(Action.NONE, change(Change.LOSS_TRANSIENT, active = false))
        assertEquals(Action.NONE, change(Change.GAIN, playing = false))

        assertEquals(Action.PAUSE, change(Change.LOSS_TRANSIENT))
        assertEquals(Action.STOP, change(Change.LOSS))
        rules.clearResume()
        assertEquals(Action.NONE, change(Change.GAIN, playing = false))
    }
}
