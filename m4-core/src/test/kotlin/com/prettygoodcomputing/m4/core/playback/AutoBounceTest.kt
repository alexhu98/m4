package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Worked from K4's PlayerController.recalculateAutoBounce (1057-1104), shouldAutoBounce (1106-1114) and
 * toggleSeekRepeatFast (872-885), with K4's working tree's 50 min for the others (P5-D03). The names are synthetic:
 * "AB ABC-001" is K4's JAV shape, "AB Other" a prefixed name and "Other 1" the other type. A forward seek is 30 s on a
 * file over 15 min, 60 s while fast.
 */
class AutoBounceTest {

    private val minute = 60_000L
    private val zstream = "http://192.0.2.1:8003/zstream/"
    private val jav = "AB ABC-001.mp4"
    private val prefixed = "AB Other.mp4"
    private val other = "Other 1.mp4"

    private val bounce = AutoBounce()
    private var fast = false
    private var toggles = 0
    private var quiet = true

    private fun asks(
        name: String,
        duration: Long,
        at: Long,
        nextDuration: Long = 60 * minute,
        repeat: Boolean = true,
        folder: String = zstream,
    ): Boolean = bounce.shouldBounce(
        url = folder + name,
        name = name,
        repeat = repeat,
        fast = fast,
        duration = duration,
        currentPosition = at,
        nextDuration = { nextDuration },
        toggleFast = {
            toggles++
            fast = !fast
        },
        quietMode = { quiet },
    )

    // the bounce position worked out from a ready at `at`
    private fun positionFor(name: String, duration: Long, at: Long = 0L, nextDuration: Long = 60 * minute): Long {
        bounce.reset()
        asks(name, duration, at, nextDuration)
        return bounce.position
    }

    private fun handToggle() {
        fast = !fast
        bounce.fastToggled(fast)
    }

    @Test
    @Covers(118)
    fun aFastPartIs45MinutesForJavAndPrefixedNamesAnd50ForTheOthersEndingAForwardSeekEarly() {
        fast = true
        assertEquals("180 min in 4 parts of 45", 45 * minute - 60_000L, positionFor(jav, 180 * minute))
        assertEquals("the same for a prefixed name", 45 * minute - 60_000L, positionFor(prefixed, 180 * minute))

        handToggle()
        handToggle()
        assertTrue("fast by hand stays on for the others", fast)
        assertEquals("180 min in 3 parts of 60", 60 * minute - 60_000L, positionFor(other, 180 * minute))
        assertEquals(0, toggles)
    }

    @Test
    @Covers(118)
    fun notFastThePartIsHalvedAndBeforeAReallyShortNextFileAJavPartIsHalved() {
        assertEquals("22.5 min parts, less 30 s", 22 * minute, positionFor(jav, 180 * minute))
        fast = true
        assertEquals("next 3 min: 22.5 min parts, less 60 s", 21 * minute + 30_000L, positionFor(jav, 180 * minute, nextDuration = 3 * minute))
        assertEquals("next over 3 min: 45", 44 * minute, positionFor(jav, 180 * minute, nextDuration = 3 * minute + 1))
        assertEquals("next unknown: 45", 44 * minute, positionFor(jav, 180 * minute, nextDuration = 0L))
    }

    @Test
    @Covers(118)
    fun aPartIsAtMost65MinutesAndASinglePartRunsToTheFilesEnd() {
        fast = true
        handToggle()
        handToggle()
        assertEquals("130 min in 2 parts of 65", 65 * minute - 60_000L, positionFor(other, 130 * minute))
        assertEquals("131 min: 65.5 is over, so 3 parts", 131 * minute / 3 - 60_000L, positionFor(other, 131 * minute))
        assertEquals("one part: the file's end", 60 * minute, positionFor(jav, 60 * minute))
        assertEquals("the parts are of what is left, from where it is", 30 * minute + 50 * minute - 60_000L, positionFor(jav, 180 * minute, at = 30 * minute))
    }

    @Test
    @Covers(118)
    fun inQuietModeAReadyPastThePositionMovesOnOnlyInZstreamDuringARepeat() {
        fast = true
        assertFalse(asks(jav, 180 * minute, at = 0L))
        val position = bounce.position
        assertFalse("at the position", asks(jav, 180 * minute, at = position))
        assertTrue("past it", asks(jav, 180 * minute, at = position + 1))
        assertFalse("past it with the repeat ended, where K4 moves on (P5-D71)", asks(jav, 180 * minute, at = position + 1, repeat = false))
        assertEquals("the position stays for the repeat", position, bounce.position)

        quiet = false
        assertFalse("not in quiet mode", asks(jav, 180 * minute, at = position + 1))

        quiet = true
        bounce.reset()
        assertFalse("xstream bounces (row 116) but has no auto bounce", asks(jav, 180 * minute, at = 100 * minute, folder = "http://192.0.2.1:8003/xstream/"))
        assertEquals(0L, bounce.position)

        assertFalse("no repeat", asks(jav, 180 * minute, at = 100 * minute, repeat = false))
        assertEquals(0L, bounce.position)

        assertFalse("one part never moves on", asks(jav, 60 * minute, at = 0L))
        assertFalse(asks(jav, 60 * minute, at = 59 * minute))
    }

    @Test
    @Covers(118)
    fun thePositionIsWorkedOutOnceUntilAReset() {
        fast = true
        asks(jav, 180 * minute, at = 0L)
        assertEquals(44 * minute, bounce.position)
        asks(jav, 180 * minute, at = 30 * minute)
        assertEquals("kept", 44 * minute, bounce.position)

        bounce.reset()
        asks(jav, 180 * minute, at = 30 * minute)
        assertEquals("from the new place", 30 * minute + 49 * minute, bounce.position)
    }

    @Test
    @Covers(119)
    fun duringARepeatFastTurnsOffForTheOtherTypeAndBackOnForJavEvenOutOfQuietMode() {
        quiet = false
        fast = true
        assertFalse(asks(other, 175 * minute, at = 0L))
        assertFalse("off for the other type", fast)
        assertTrue(bounce.autoFast)
        assertEquals("175 min in 7 parts of its 50 min halved, less 30 s", 25 * minute - 30_000L, bounce.position)

        bounce.reset()
        asks(jav, 180 * minute, at = 0L)
        assertTrue("on again for JAV", fast)
        assertEquals(2, toggles)
        assertEquals("a fast JAV part", 44 * minute, bounce.position)
    }

    @Test
    @Covers(119)
    fun fastToggledByHandStaysAsItIsUntilAJavFile() {
        handToggle()
        asks(other, 180 * minute, at = 0L)
        assertTrue("on by hand, kept for the other type", fast)

        bounce.reset()
        asks(jav, 180 * minute, at = 0L)
        assertTrue(fast)
        assertFalse(bounce.autoFastCancelled)

        bounce.reset()
        asks(other, 180 * minute, at = 0L)
        assertFalse("after a JAV file, off for the other type again", fast)
        assertEquals(1, toggles)

        handToggle()
        handToggle()
        bounce.reset()
        asks(jav, 180 * minute, at = 0L)
        assertFalse("off by hand: a JAV file doesn't turn it on", fast)
        assertEquals(1, toggles)
    }

    @Test
    @Covers(119)
    fun aPrefixedNameKeepsFastButAJavFileAfterItTurnsItBackOn() {
        fast = true
        asks(prefixed, 180 * minute, at = 0L)
        assertTrue(fast)
        assertTrue(bounce.autoFast)

        fast = false
        bounce.reset()
        asks(jav, 180 * minute, at = 0L)
        assertTrue(fast)
        assertEquals(1, toggles)
    }

    @Test
    fun aHandToggleOnResetsThePositionAndOffKeepsIt() {
        asks(jav, 180 * minute, at = 0L)
        val position = bounce.position
        handToggle()
        assertEquals(0L, bounce.position)
        asks(jav, 180 * minute, at = 0L)
        handToggle()
        assertTrue(bounce.position > 0L)
        assertTrue(position > 0L)
    }

    @Test
    fun clearIsANewControllersState() {
        fast = true
        asks(other, 180 * minute, at = 0L)
        handToggle()
        bounce.clear()
        assertEquals(0L, bounce.position)
        assertFalse(bounce.autoFast)
        assertFalse(bounce.autoFastCancelled)
    }
}
