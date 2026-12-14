package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.playback.RecentlyTouched.Companion.TOUCHED_TIME
import com.prettygoodcomputing.m4.core.playback.RecentlyTouched.Companion.TOUCHED_TIME_SHORT
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// K4's PlayerController.interactive (PlayerController.kt:52-64, 1635-1636)
class RecentlyTouchedTest {
    private var now = 3_600_000L
    private val touched = RecentlyTouched { now }

    @Test
    @Covers(281)
    fun untouchedSinceThePhoneStartedOverTenMinutesAgo() {
        assertFalse(touched.isTouched(seekRepeat = false))
        assertFalse(touched.isTouched(seekRepeat = true))
    }

    @Test
    @Covers(281)
    fun asInK4TheFirstTenMinutesAfterThePhoneStartsCountAsTouched() {
        now = TOUCHED_TIME - 1
        assertTrue(touched.isTouched(seekRepeat = false))
        now = TOUCHED_TIME
        assertFalse(touched.isTouched(seekRepeat = false))
    }

    @Test
    @Covers(281)
    fun aTouchCountsUntilTheNextResumeAndThenForTenMinutesFromIt() {
        touched.touch()
        now += 2 * TOUCHED_TIME
        assertTrue("until the player resumes or moves on", touched.isTouched(seekRepeat = false))

        touched.clear()
        assertFalse(touched.isTouched(seekRepeat = false))

        touched.touch()
        now += 60_000L
        touched.clear()
        now += TOUCHED_TIME - 60_000L - 1
        assertTrue("the clear keeps the touch's time", touched.isTouched(seekRepeat = false))
        now += 1
        assertFalse(touched.isTouched(seekRepeat = false))
    }

    @Test
    @Covers(281)
    fun fiveMinutesWhileASeekRepeatRuns() {
        touched.touch()
        touched.clear()
        now += TOUCHED_TIME_SHORT - 1
        assertTrue(touched.isTouched(seekRepeat = true))
        now += 1
        assertFalse(touched.isTouched(seekRepeat = true))
        assertTrue("without the repeat, ten", touched.isTouched(seekRepeat = false))
    }

    @Test
    @Covers(281)
    fun aResetForgetsTheTouchAndItsTime() {
        touched.touch()
        touched.reset()
        assertFalse(touched.isTouched(seekRepeat = false))
    }
}
