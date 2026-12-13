package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NextPlayIgnoreTest {
    private var now = 500_000L
    private val ignore = NextPlayIgnore { now }

    @Test
    @Covers(259)
    fun thePlayRightAfterACarsPickIsIgnoredUpTo1999Ms() {
        ignore.picked()
        now += 1_999

        assertTrue(ignore.ignoresPlay())
    }

    @Test
    @Covers(259)
    fun aPlay2sAfterThePickGoesOn() {
        ignore.picked()
        now += NextPlayIgnore.TIME_IGNORE_NEXT_ON_PLAY

        assertFalse(ignore.ignoresPlay())
    }

    @Test
    @Covers(259)
    fun onlyTheFirstPlayAfterThePickCountsIgnoredOrNot() {
        ignore.picked()
        assertTrue(ignore.ignoresPlay())
        assertFalse("the second goes on", ignore.ignoresPlay())

        ignore.picked()
        now += 3_000
        assertFalse(ignore.ignoresPlay())
        ignore.picked()
        assertTrue("a new pick waits again", ignore.ignoresPlay())
    }

    @Test
    fun withNoPickNothingIsIgnored() {
        assertFalse(ignore.ignoresPlay())
    }
}
