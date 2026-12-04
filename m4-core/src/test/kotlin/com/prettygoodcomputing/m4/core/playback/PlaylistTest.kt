package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import com.prettygoodcomputing.m4.testing.K4Playback
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistTest {

    private val recording = K4Playback.load()

    private fun records(files: List<K4Playback.PlayFile>): Map<String, FileItem> =
        files.mapIndexed { index, file ->
            val url = "f$index.mp4"
            url to FileItem(url = url, duration = 600_000L, deleted = file.deleted, finished = file.finished, error = file.error)
        }.toMap()

    private fun playlist(records: Map<String, FileItem>) = Playlist(records.keys.toList())

    // K4's own answer where it stops: its enabled player in front, for the same files and current file
    private fun k4Answer(case: K4Playback.FindCase, pick: (K4Playback.FindCase) -> K4Playback.Outcome): Int {
        val outcome = pick(case)
        if (outcome.intendedDifference == null && outcome.error == null) return outcome.index!!
        if (outcome.error != null) return Playlist.PLAYLIST_ENDED
        val enabled = recording.nextAndPrevious.single {
            it.files == case.files && it.current == case.current && !it.disabled && !it.released && !it.backgroundController
        }
        return pick(enabled).index!!
    }

    private fun checkFind(pick: (K4Playback.FindCase) -> K4Playback.Outcome, find: (Playlist, Int, (String) -> FileItem) -> Int) {
        val cases = recording.nextAndPrevious
        check(cases.any { pick(it).intendedDifference != null })
        val wrong = cases.mapNotNull { case ->
            val records = records(case.files)
            val shown = find(playlist(records), case.current) { records.getValue(it) }
            val expected = k4Answer(case, pick)
            if (shown == expected) null else "${case.name}: M4 $shown, expected $expected"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    @Covers(112)
    fun nextSkipsDoneFilesAndStopsAfterOnePass() = checkFind({ it.next }) { list, current, record -> list.findNext(current, record) }

    @Test
    @Covers(114)
    fun previousSkipsDoneFilesAndStopsAfterOnePass() = checkFind({ it.previous }) { list, current, record -> list.findPrevious(current, record) }

    @Test
    @Covers(112, 114)
    fun nextAndPreviousNeverReturnTheCurrentFile() {
        val records = records(List(3) { K4Playback.PlayFile(deleted = false, finished = false, error = false) })
        val list = playlist(records)
        val onlyCurrent: (String) -> FileItem = { url -> records.getValue(url).copy(finished = url != "f1.mp4") }
        assertEquals(Playlist.PLAYLIST_ENDED, list.findNext(1, onlyCurrent))
        assertEquals(Playlist.PLAYLIST_ENDED, list.findPrevious(1, onlyCurrent))
        assertEquals(2, list.findNext(1) { records.getValue(it) })
        assertEquals(0, list.findPrevious(1) { records.getValue(it) })
    }

    @Test
    @Covers(112, 114, 122)
    fun movingToAFileStartsItAtItsResumePoint() {
        val records = mapOf(
            "f0.mp4" to FileItem(url = "f0.mp4", position = 100_000L, duration = 600_000L),
            "f1.mp4" to FileItem(url = "f1.mp4", position = 300_000L, duration = 2_400_000L, error = false),
            "f2.mp4" to FileItem(url = "f2.mp4", position = 595_000L, duration = 600_000L),
        )
        val list = playlist(records)
        val next = list.next(0, 600_000L) { records.getValue(it) }
        assertEquals(PlaylistMove.Play(1, "f1.mp4", 300_000L, records.getValue("f1.mp4")), next)
        val previousFromShort = list.previous(0, 600_000L) { records.getValue(it) }
        assertEquals(PlaylistMove.Play(2, "f2.mp4", 595_000L, records.getValue("f2.mp4")), previousFromShort)
        val previousFromLong = list.previous(0, 2_400_000L) { records.getValue(it) }
        assertEquals(PlaylistMove.Play(2, "f2.mp4", 0L, records.getValue("f2.mp4").copy(position = 0L)), previousFromLong)
    }

    @Test
    @Covers(113)
    fun withNoUnfinishedFileLeftThePlaylistEndsAndThePlayerCloses10MsLater() {
        val records = records(List(3) { K4Playback.PlayFile(deleted = false, finished = true, error = false) })
        val list = playlist(records)
        assertEquals(PlaylistMove.Ended, list.next(0, 600_000L) { records.getValue(it) })
        assertEquals(PlaylistMove.Ended, list.previous(0, 600_000L) { records.getValue(it) })

        val timers = FakeTimers()
        var closed = 0
        val closer = PlaylistEndCloser(timers) { closed++ }
        closer.playlistEnded()
        timers.advanceTo(9L)
        assertEquals(0, closed)
        timers.advanceTo(10L)
        assertEquals(1, closed)

        closer.playlistEnded()
        timers.advanceTo(15L)
        closer.playlistEnded()
        timers.advanceTo(24L)
        assertEquals(1, closed)
        timers.advanceTo(25L)
        assertEquals(2, closed)

        closer.playlistEnded()
        closer.cancel()
        timers.advanceTo(100L)
        assertEquals(2, closed)
    }

    @Test
    @Covers(115)
    fun theListStartsAtTheChosenFileAndWrapsRound() {
        val files = listOf("a", "b", "c", "d")
        assertEquals(listOf("c", "d", "a", "b"), Playlist.startingAt("c", files).urls)
        assertEquals(files, Playlist.startingAt("a", files).urls)
        assertEquals(listOf("d", "a", "b", "c"), Playlist.startingAt("d", files).urls)
        assertEquals(listOf("x", "a", "b", "c", "d"), Playlist.startingAt("x", files).urls)
        assertEquals(listOf("x"), Playlist.startingAt("x", emptyList()).urls)
        val playable: (String) -> FileItem = { FileItem(url = it) }
        assertEquals(0, Playlist.startingAt("c", files).findNext(3, playable))
        assertEquals(3, Playlist.startingAt("c", files).findPrevious(0, playable))
    }
}
