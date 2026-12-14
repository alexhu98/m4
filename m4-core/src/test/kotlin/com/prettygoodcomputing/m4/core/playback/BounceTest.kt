package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Worked from K4's PlayerController.shouldBounce (399-422), playNext (434-441) and shouldStopPlayNextIfNowSingleFileType
 * (424-432), with DataStore.hasBothFileTypes and getUnfinishedFileCount (865-873). The names are synthetic: "AB ABC-00n"
 * is K4's JAV shape, "Other n" the other type.
 */
class BounceTest {

    private val minute = 60_000L
    private val offset = PlaybackRules.seekForwardOffset(30 * minute)

    private fun jav(folder: String, n: Int) = "${folder}AB ABC-00$n.mp4"

    private fun other(folder: String, n: Int) = "${folder}Other $n.mp4"

    private class Records(urls: List<String>, duration: Long, position: Long) {
        val items = urls.associateWith { FileItem(url = it, duration = duration, position = position) }.toMutableMap()
        val playlist = Playlist(urls)
        val record: (String) -> FileItem = { items.getValue(it) }

        fun change(url: String, change: (FileItem) -> FileItem) {
            items[url] = change(items.getValue(url))
        }
    }

    private fun records(vararg urls: String, duration: Long = 30 * minute, position: Long = 5 * minute) =
        Records(urls.toList(), duration, position)

    private fun Records.nextIndex(current: Int, fastOffset: Int = offset) =
        Bounce.nextIndex(playlist, current, playlist.urls[current], record, fastOffset)

    private val zstream = "http://192.0.2.1:8003/zstream/"

    @Test
    @Covers(116)
    fun inABounceFolderNextPlaysThePreviousFileWhenTheNextIsTheSameTypeAndThePreviousTheOther() {
        val r = records(jav(zstream, 0), other(zstream, 1), other(zstream, 2))
        assertEquals(0, r.nextIndex(1))

        val javs = records(other(zstream, 0), jav(zstream, 1), jav(zstream, 2))
        assertEquals("the same for JAV files", 0, javs.nextIndex(1))
    }

    @Test
    @Covers(116)
    fun theBounceFoldersAreZstreamXstreamAndTheXFolderAndNoOther() {
        val x = "content://com.android.externalstorage.documents/tree/primary%3Ax/document/primary%3Ax%2F"
        val y = "content://com.android.externalstorage.documents/tree/primary%3Ay/document/primary%3Ay%2F"
        val folders = mapOf(
            zstream to 0,
            "http://192.0.2.1:8003/xstream/" to 0,
            x to 0,
            "http://192.0.2.1:8003/ystream/" to 2,
            y to 2,
        )
        for ((folder, expected) in folders) {
            val r = records(jav(folder, 0), other(folder, 1), other(folder, 2))
            assertEquals(folder, expected, r.nextIndex(1))
        }
        assertTrue(Bounce.isBounceFolder(x + "Other 1.mp4"))
        assertFalse(Bounce.isBounceFolder(y + "Other 1.mp4"))
    }

    @Test
    @Covers(116)
    fun noBounceWhenTheNextIsTheOtherTypeOrThePreviousIsTheSameType() {
        val nextOther = records(other(zstream, 0), other(zstream, 1), jav(zstream, 2))
        assertEquals(2, nextOther.nextIndex(1))

        val allOther = records(other(zstream, 0), other(zstream, 1), other(zstream, 2))
        assertEquals(2, allOther.nextIndex(1))
    }

    @Test
    @Covers(116)
    fun noBounceForAPlayingFileUnderThreeMinutes() {
        val r = records(jav(zstream, 0), other(zstream, 1), other(zstream, 2))
        r.change(other(zstream, 1)) { it.copy(duration = PlaybackRules.REALLY_SHORT_DURATION - 1) }
        assertEquals(2, r.nextIndex(1))

        r.change(other(zstream, 1)) { it.copy(duration = PlaybackRules.REALLY_SHORT_DURATION) }
        assertEquals(0, r.nextIndex(1))

        r.change(other(zstream, 1)) { it.copy(duration = 0L) }
        assertEquals("never played: no bounce", 2, r.nextIndex(1))
    }

    @Test
    @Covers(116)
    fun aFileOverFortyMinutesBouncesOnlyFromFifteenMinutesLessAForwardSeek() {
        val playing = other(zstream, 1)
        val r = records(jav(zstream, 0), playing, other(zstream, 2), duration = PlaybackRules.NORMAL_DURATION + 1)
        val longOffset = PlaybackRules.seekForwardOffset(PlaybackRules.NORMAL_DURATION + 1)
        val fastOffset = PlaybackRules.seekForwardOffset(PlaybackRules.NORMAL_DURATION + 1, fast = true)
        assertEquals(30_000, longOffset)
        assertEquals(60_000, fastOffset)

        r.change(playing) { it.copy(position = PlaybackRules.SHORT_DURATION - longOffset - 1) }
        assertEquals(2, r.nextIndex(1, longOffset))
        r.change(playing) { it.copy(position = PlaybackRules.SHORT_DURATION - longOffset) }
        assertEquals(0, r.nextIndex(1, longOffset))

        r.change(playing) { it.copy(position = PlaybackRules.SHORT_DURATION - fastOffset) }
        assertEquals("fast doubles the seek", 2, r.nextIndex(1, longOffset))
        assertEquals(0, r.nextIndex(1, fastOffset))

        r.change(playing) { it.copy(position = 0L, duration = PlaybackRules.NORMAL_DURATION) }
        assertEquals("40 min or less bounces from the start", 0, r.nextIndex(1, longOffset))
    }

    @Test
    @Covers(116)
    fun nextAndPreviousSkipFinishedRemovedAndFailedFiles() {
        val r = records(jav(zstream, 0), other(zstream, 1), other(zstream, 2), jav(zstream, 3), other(zstream, 4))
        r.change(other(zstream, 1)) { it.copy(finished = true) }
        r.change(jav(zstream, 3)) { it.copy(deleted = true) }
        assertEquals("previous of 2 is 0, past the finished 1; next is 4, past the removed 3", 0, r.nextIndex(2))

        r.change(jav(zstream, 0)) { it.copy(error = true) }
        assertEquals("no other type left behind", 4, r.nextIndex(2))

        r.change(other(zstream, 4)) { it.copy(finished = true) }
        assertEquals(Playlist.PLAYLIST_ENDED, r.nextIndex(2))
    }

    @Test
    @Covers(117)
    fun withOneTypeLeftNextStopsUnlessTheNextFileLastsOneMillisecondToSixtyFiveMinutes() {
        val folder = "http://192.0.2.1:8003/t/"
        val r = records(other(folder, 0), other(folder, 1), other(folder, 2))
        val stops = { Bounce.stopsWhenOneTypeLeft(r.playlist, 0, r.record) }
        val next = other(folder, 1)

        r.change(next) { it.copy(duration = 0L) }
        assertTrue("never played", stops())
        r.change(next) { it.copy(duration = 1L) }
        assertFalse(stops())
        r.change(next) { it.copy(duration = Bounce.AUTO_BOUNCE_PART_LENGTH_MAX) }
        assertFalse(stops())
        r.change(next) { it.copy(duration = Bounce.AUTO_BOUNCE_PART_LENGTH_MAX + 1) }
        assertTrue(stops())
        r.change(next) { it.copy(duration = Bounce.AUTO_BOUNCE_PART_LENGTH_MAX, position = Bounce.AUTO_BOUNCE_PART_LENGTH_MAX - 1) }
        assertFalse("by its duration, not what is left of it", stops())
    }

    @Test
    @Covers(117)
    fun nextGoesOnWhileBothTypesAreLeftAndCountsOnlyFilesNotFinishedRemovedOrFailed() {
        val folder = "http://192.0.2.1:8003/t/"
        val r = records(other(folder, 0), jav(folder, 1), other(folder, 2), duration = 0L)
        val stops = { Bounce.stopsWhenOneTypeLeft(r.playlist, 0, r.record) }
        assertFalse(stops())

        for (gone in listOf<(FileItem) -> FileItem>({ it.copy(finished = true) }, { it.copy(deleted = true) }, { it.copy(error = true) })) {
            r.change(jav(folder, 1)) { gone(FileItem(url = it.url)) }
            assertTrue(stops())
        }
    }

    @Test
    @Covers(117)
    fun withOneFileLeftNextGoesOnWhateverItLasts() {
        val folder = "http://192.0.2.1:8003/t/"
        val r = records(other(folder, 0), other(folder, 1), duration = 0L)
        r.change(other(folder, 0)) { it.copy(finished = true) }
        assertFalse(Bounce.stopsWhenOneTypeLeft(r.playlist, 0, r.record))

        r.change(other(folder, 1)) { it.copy(finished = true) }
        assertTrue("none left: stops, as the playlist's end does", Bounce.stopsWhenOneTypeLeft(r.playlist, 0, r.record))
    }
}
