package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.playback.RemoteStarts.RestStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteStartsTest {
    private var now = 500_000L
    private val starts = RemoteStarts { now }

    @Test
    fun aJumpUnder1500MsAfterTheTapGoesFromWhereTheTapStarted() {
        starts.markJumpStart("a.mp4", 60_000L)
        now += RemoteStarts.JUMP_START_TIMEOUT - 1

        assertEquals(60_000L, starts.jumpFrom("a.mp4", 65_000L))
    }

    @Test
    fun aJump1500MsAfterTheTapGoesFromWhereTheFileIs() {
        starts.markJumpStart("a.mp4", 60_000L)
        now += RemoteStarts.JUMP_START_TIMEOUT

        assertEquals(65_000L, starts.jumpFrom("a.mp4", 65_000L))
    }

    @Test
    fun aJumpAfterTheTapMovedOnToTheNextFileGoesFromWhereThatFileIs() {
        starts.markJumpStart("a.mp4", 60_000L)

        assertEquals(0L, starts.jumpFrom("b.mp4", 0L))
    }

    @Test
    fun theJumpStartIsUsedUpByTheFirstJump() {
        starts.markJumpStart("a.mp4", 60_000L)
        starts.jumpFrom("b.mp4", 0L)

        assertEquals("used up even when the file had moved on", 65_000L, starts.jumpFrom("a.mp4", 65_000L))

        starts.markJumpStart("a.mp4", 60_000L)
        assertEquals(60_000L, starts.jumpFrom("a.mp4", 65_000L))
        assertEquals(65_000L, starts.jumpFrom("a.mp4", 65_000L))
    }

    @Test
    fun withNoTapAJumpGoesFromWhereTheFileIs() {
        assertEquals(65_000L, starts.jumpFrom("a.mp4", 65_000L))
        assertEquals(65_000L, starts.jumpFrom("", 65_000L))
    }

    @Test
    fun aRestUnder10sAfterTheTapGoesBackToItLessBeforeWithTheFinishedMarkAsItWas() {
        starts.markRestStart("a.mp4", 60_000L, finished = true)
        now += RemoteStarts.REST_START_TIMEOUT - 1

        assertEquals(RestStart("a.mp4", 50_000L, true), starts.takeRestStart(RemoteStarts.HOLD_REWIND))
    }

    @Test
    fun aRest10sAfterTheTapHasNothingToGoBackTo() {
        starts.markRestStart("a.mp4", 60_000L, finished = false)
        now += RemoteStarts.REST_START_TIMEOUT

        assertNull(starts.takeRestStart())
    }

    @Test
    fun theRewindStopsAtTheStartOfTheFile() {
        starts.markRestStart("a.mp4", 4_000L, finished = false)

        assertEquals(RestStart("a.mp4", 0L, false), starts.takeRestStart(RemoteStarts.HOLD_REWIND))
    }

    @Test
    fun withNoBeforeTheRestGoesBackToWhereTheTapStarted() {
        starts.markRestStart("a.mp4", 60_000L, finished = false)

        assertEquals(RestStart("a.mp4", 60_000L, false), starts.takeRestStart())
    }

    @Test
    fun theRestStartIsUsedUpWhenRead() {
        starts.markRestStart("a.mp4", 60_000L, finished = false)
        now += RemoteStarts.REST_START_TIMEOUT
        starts.takeRestStart()
        assertNull(starts.takeRestStart())

        starts.markRestStart("a.mp4", 60_000L, finished = false)
        starts.takeRestStart()
        assertNull(starts.takeRestStart())
    }

    @Test
    fun aNewTapMarksANewRestStart() {
        starts.markRestStart("a.mp4", 60_000L, finished = false)
        now += 5_000L
        starts.markRestStart("b.mp4", 1_000L, finished = true)
        now += 6_000L

        assertEquals(RestStart("b.mp4", 1_000L, true), starts.takeRestStart())
    }

    @Test
    fun withNoTapThereIsNoRestStart() {
        assertNull(starts.takeRestStart(RemoteStarts.HOLD_REWIND))
    }

    @Test
    fun aTapWithNoFileMarksNoRestStart() {
        starts.markRestStart("", 60_000L, finished = false)

        assertNull(starts.takeRestStart(RemoteStarts.HOLD_REWIND))
    }
}
