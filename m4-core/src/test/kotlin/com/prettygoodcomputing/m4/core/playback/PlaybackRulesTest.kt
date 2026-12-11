package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.K4Playback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRulesTest {

    private val recording = K4Playback.load()

    private fun <T> checkAll(cases: List<T>, mismatch: (T) -> String?) {
        check(cases.isNotEmpty())
        assertEquals(emptyList<String>(), cases.mapNotNull(mismatch))
    }

    @Test
    @Covers(122)
    fun theResumePointMatchesK4() = checkAll(recording.startPositions) { case ->
        val item = FileItem(url = "clip.mp4", position = case.position, duration = case.duration, finished = case.finished, error = case.error)
        val start = PlaybackRules.startPoint(item, case.playingDuration)
        val shown = listOf(start.position, start.item.position, start.item.finished, start.item.error)
        val k4 = listOf(case.start, case.positionAfter, case.finishedAfter, case.errorAfter)
        if (shown == k4) null else "$case: M4 $shown"
    }

    @Test
    @Covers(122)
    fun playingAFileAgainKeepsTheRestOfItsRecord() {
        val item = FileItem(url = "clip.mp4", position = 300_000L, duration = 600_000L, error = true, fileSize = 5L, width = 1920, height = 1080)
        assertEquals(item.copy(error = false), PlaybackRules.startPoint(item, 600_000L).item)
    }

    @Test
    fun nearTheEndMatchesK4() = checkAll(recording.nearEnding) { case ->
        val shown = PlaybackRules.nearEnding(case.position, case.duration, case.playingDuration)
        if (shown == case.nearEnding) null else "$case: M4 $shown"
    }

    @Test
    @Covers(125, 126)
    fun theSeekStepsMatchK4() = checkAll(recording.offsets) { case ->
        val shown = listOf(
            PlaybackRules.nearEndingOffset(case.duration),
            PlaybackRules.seekForwardOffset(case.duration),
            PlaybackRules.seekForwardOffset(case.duration, fast = true),
            PlaybackRules.seekBackwardOffset(case.duration),
        )
        val k4 = listOf(case.nearEndingOffset, case.seekForward, case.seekForwardFast, case.seekBackward)
        if (shown == k4) null else "$case: M4 $shown"
    }

    @Test
    @Covers(125)
    fun aSeekForwardMovesByTheStepAndStopsShortOfTheEnd() {
        checkAll(recording.offsets.filter { it.duration > 3L * it.seekForwardFast }) { case ->
            val shown = listOf(PlaybackRules.seekForward(0L, case.duration), PlaybackRules.seekForward(0L, case.duration, fast = true))
            val k4 = listOf(SeekAction.SeekTo(case.seekForward.toLong()), SeekAction.SeekTo(case.seekForwardFast.toLong()))
            if (shown == k4) null else "$case: M4 $shown"
        }
        assertEquals(SeekAction.SeekTo(2_390_000L), PlaybackRules.seekForward(2_380_000L, 2_400_000L))
        assertEquals(SeekAction.SeekTo(597_000L), PlaybackRules.seekForward(590_000L, 600_000L))
        assertEquals(SeekAction.None, PlaybackRules.seekForward(0L, 0L))
    }

    @Test
    @Covers(127)
    fun aSeekForwardInTheLastSecondsMarksTheFileFinishedAndPlaysTheNext() {
        assertEquals(SeekAction.PlayNext(2_390_001L), PlaybackRules.seekForward(2_390_001L, 2_400_000L))
        assertEquals(SeekAction.SeekTo(2_390_000L), PlaybackRules.seekForward(2_390_000L, 2_400_000L))
        assertEquals(SeekAction.PlayNext(597_001L), PlaybackRules.seekForward(597_001L, 600_000L))
        assertEquals(SeekAction.SeekTo(597_000L), PlaybackRules.seekForward(597_000L, 600_000L))
        assertEquals(SeekAction.PlayNext(2_400_000L), PlaybackRules.seekForward(2_400_000L, 2_400_000L, fast = true))
    }

    @Test
    @Covers(126)
    fun aSeekBackwardIsFrameExactAndNeverBeforeTheStart() {
        checkAll(recording.offsets) { case ->
            val shown = PlaybackRules.seekBackward(100_000L, case.duration)
            val k4 = SeekAction.SeekTo(100_000L - case.seekBackward, exact = true)
            if (shown == k4) null else "$case: M4 $shown"
        }
        assertEquals(SeekAction.SeekTo(0L, exact = true), PlaybackRules.seekBackward(14_999L, 2_400_000L))
        assertEquals(SeekAction.SeekTo(0L, exact = true), PlaybackRules.seekBackward(0L, 0L))
    }

    @Test
    @Covers(123)
    fun aFileIsMarkedFinishedTwiceTheNearEndingOffsetFromItsEnd() {
        assertTrue(PlaybackRules.finishedAt(2_380_000L, 2_400_000L))
        assertFalse(PlaybackRules.finishedAt(2_379_999L, 2_400_000L))
        assertTrue(PlaybackRules.finishedAt(894_000L, 900_000L))
        assertFalse(PlaybackRules.finishedAt(893_999L, 900_000L))
        assertFalse(PlaybackRules.finishedAt(5_000L, 0L))
        assertFalse(PlaybackRules.finishedAt(5_000L, Long.MIN_VALUE + 1))
        checkAll(recording.offsets.filter { it.duration > 2L * it.nearEndingOffset }) { case ->
            val edge = case.duration - 2L * case.nearEndingOffset
            val shown = listOf(PlaybackRules.finishedAt(edge, case.duration), PlaybackRules.finishedAt(edge - 1, case.duration))
            if (shown == listOf(true, false)) null else "$case: M4 $shown"
        }
    }

    @Test
    @Covers(130)
    fun theSwipeJumpMatchesK4() = checkAll(recording.seekPositions) { case ->
        val shown = PlaybackRules.seekPosition(case.start, case.duration, case.distance, case.velocity)
        if (shown == case.position) null else "$case: M4 $shown"
    }

    @Test
    @Covers(130)
    fun aSwipeRightNearTheEndPlaysTheNextFile() {
        assertEquals(SeekAction.PlayNext(2_395_000L), PlaybackRules.jump(2_395_000L, 2_400_000L, 120f, 0f, 2_400_000L))
        assertEquals(SeekAction.SeekTo(2_395_000L), PlaybackRules.jump(2_385_000L, 2_400_000L, 120f, 0f, 2_400_000L))
        assertEquals(SeekAction.SeekTo(2_385_000L), PlaybackRules.jump(2_395_000L, 2_400_000L, -120f, 0f, 2_400_000L))
        assertEquals(SeekAction.SeekTo(2_390_000L), PlaybackRules.jump(2_380_000L, 2_400_000L, 600f, 0f, 2_400_000L))
        assertEquals(SeekAction.PlayNext(597_500L), PlaybackRules.jump(597_500L, 600_000L, 60f, 0f, 600_000L))
        assertEquals(SeekAction.None, PlaybackRules.jump(0L, 0L, 120f, 0f, 0L))
    }

    @Test
    @Covers(134)
    fun theBufferIsAQuarterOfTheHeap() {
        assertEquals(128 * 1024 * 1024, PlaybackRules.targetBufferBytes(512L * 1024 * 1024))
        assertEquals(Int.MAX_VALUE, PlaybackRules.targetBufferBytes(16L * 1024 * 1024 * 1024))
    }

    @Test
    fun anErrorMovesFiveMinutesOnOrFinishesTheFileNearItsEnd() {
        val item = FileItem(url = "clip.mp4", position = 60_000L, duration = 2_400_000L)
        assertEquals(item.copy(position = 360_000L, error = true), PlaybackRules.afterError(item, 2_400_000L))
        val late = item.copy(position = 2_100_000L)
        assertEquals(late.copy(finished = true, error = true), PlaybackRules.afterError(late, 2_400_000L))
    }

    @Test
    fun theLastThreeSecondsEndTheFile() {
        assertTrue(PlaybackRules.isEnding(597_001L, 600_000L))
        assertFalse(PlaybackRules.isEnding(597_000L, 600_000L))
        assertFalse(PlaybackRules.isEnding(5_000L, 0L))
    }

    @Test
    @Covers(120)
    fun aFileOfThreeMinutesOrLessFlowsIntoAReadyNextFileWithoutASkip() {
        var asked = 0
        val ready = { asked++; true }
        assertTrue(PlaybackRules.flowsIntoNext(180_000L, ready))
        assertTrue(PlaybackRules.flowsIntoNext(1L, ready))
        assertFalse(PlaybackRules.flowsIntoNext(180_000L) { false })
        assertEquals(2, asked)
        assertFalse(PlaybackRules.flowsIntoNext(180_001L, ready))
        assertFalse(PlaybackRules.flowsIntoNext(0L, ready))
        assertEquals("the next file is asked only after a file of 3 min or less", 2, asked)
    }

    @Test
    fun nextEndsAFastRepeatForAFileUnderThreeMinutesOrNeverPlayed() {
        assertTrue(PlaybackRules.endsFastRepeat(179_999L))
        assertTrue(PlaybackRules.endsFastRepeat(0L))
        assertFalse(PlaybackRules.endsFastRepeat(180_000L))
    }

    @Test
    fun savesComeOneUpdateFurtherApartEachTimeUpToFifteen() {
        val cadence = SaveCadence()
        val saves = (1..200).filter { cadence.onPositionUpdate() }
        assertEquals(listOf(1, 3, 6, 10, 15), saves.take(5))
        assertEquals(15, saves[saves.size - 1] - saves[saves.size - 2])
        cadence.reset()
        assertTrue(cadence.onPositionUpdate())
        assertFalse(cadence.onPositionUpdate())
    }

    @Test
    fun speedStepsFromOneToThreeToSixAndBackToOne() {
        val steps = generateSequence(PlaybackRules.PLAYBACK_SPEED_NORMAL, PlaybackRules::stepSpeed).take(4).toList()
        assertEquals(listOf(1f, 3f, 6f, 1f), steps)
    }

    @Test
    fun aPreparedPlaylistIsTheSameFilesInAnyOrder() {
        assertTrue(PlaybackRules.sameFiles(listOf("a", "b", "c"), listOf("c", "a", "b")))
        assertFalse("a file more", PlaybackRules.sameFiles(listOf("a", "b"), listOf("a", "b", "c")))
        assertFalse("a file less", PlaybackRules.sameFiles(listOf("a", "b", "c"), listOf("a", "b")))
        assertFalse("another file", PlaybackRules.sameFiles(listOf("a", "b"), listOf("a", "c")))
    }

    @Test
    @Covers(245)
    fun anExitStopsTheService2sLaterOr10sIfItNeverReachedTheForeground() {
        assertEquals(2_000L, PlaybackRules.serviceStopDelay(foregroundStarted = true))
        assertEquals(10_000L, PlaybackRules.serviceStopDelay(foregroundStarted = false))
    }
}
