package com.prettygoodcomputing.m4.core.library

import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.K4Playback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaFilesTest {

    private val folder = "content://com.android.externalstorage.documents/tree/primary%3AMovies/document/primary%3AMovies%2F"

    @Test
    @Covers(97)
    fun onlyK4sFileTypesAreListed() {
        for (ext in listOf("m4", "mp4", "mp3", "m3", "streaming", "m3u8", "mpd", "MP4", "Mpd")) {
            assertTrue(ext, MediaFiles.isAccepted("${folder}clip.$ext"))
        }
        for (name in listOf("clip.mkv", "clip.avi", "clip.txt", "clip", "clip.mp4.part")) {
            assertFalse(name, MediaFiles.isAccepted("$folder$name"))
        }
        assertTrue(MediaFiles.isAccepted("http://192.0.2.1:8080/media/clip%20one.m3u8"))
    }

    @Test
    @Covers(97)
    fun hlsAndDashGetTheirOwnSourceAndEverythingElsePlaysAsAPlainFile() {
        val k4Sources = mapOf(
            "ProgressiveMediaSource\$Factory" to MediaSourceType.PROGRESSIVE,
            "HlsMediaSource\$Factory" to MediaSourceType.HLS,
            "DashMediaSource\$Factory" to MediaSourceType.DASH,
        )
        val cases = K4Playback.load().mediaItems.filter { it.intendedDifference == null }
        val wrong = cases.filter { MediaFiles.sourceType(it.url) != k4Sources.getValue(it.source) }.map { it.url }
        assertEquals(emptyList<String>(), wrong)
        assertEquals(k4Sources.values.toSet(), cases.map { k4Sources.getValue(it.source) }.toSet())
    }

    @Test
    @Covers(99)
    fun aFileNarrowerThanItIsTallIsPortrait() {
        assertTrue(MediaFiles.isPortrait(1080, 1920))
        assertFalse(MediaFiles.isPortrait(1920, 1080))
        assertFalse(MediaFiles.isPortrait(1080, 1080))
        assertFalse(MediaFiles.isPortrait(0, 0))
    }

    @Test
    @Covers(99)
    fun aScanSetsThePortraitMarkButTheServerNeverClearsIt() {
        assertTrue(MediaFiles.rotatedAfterScan(1080, 1920))
        assertFalse(MediaFiles.rotatedAfterScan(1920, 1080))
        assertTrue(MediaFiles.rotatedFromServer(rotated = false, width = 1080, height = 1920))
        assertTrue(MediaFiles.rotatedFromServer(rotated = true, width = 1920, height = 1080))
        assertFalse(MediaFiles.rotatedFromServer(rotated = false, width = 1920, height = 1080))
    }

    @Test
    @Covers(98)
    fun pointerFileHoldsTheLinkThenTheSizeThenTheDurationInSeconds() {
        assertEquals(
            StreamingPointer("http://192.0.2.1:8080/media/clip.mp4", 734003200L, 1_800_000L),
            MediaFiles.parseStreamingPointer(" http://192.0.2.1:8080/media/clip.mp4 \n734003200\r\n1800\n"),
        )
        assertEquals(StreamingPointer("http://192.0.2.1/a.mp4"), MediaFiles.parseStreamingPointer("http://192.0.2.1/a.mp4"))
        assertEquals(StreamingPointer("http://192.0.2.1/a.mp4", 5L), MediaFiles.parseStreamingPointer("http://192.0.2.1/a.mp4\n5"))
        assertEquals(StreamingPointer("http://192.0.2.1/a.mp4"), MediaFiles.parseStreamingPointer("http://192.0.2.1/a.mp4\nbig\n1800"))
        assertEquals(StreamingPointer("http://192.0.2.1/a.mp4", 5L), MediaFiles.parseStreamingPointer("http://192.0.2.1/a.mp4\n5\nlong"))
        assertEquals(StreamingPointer(""), MediaFiles.parseStreamingPointer(""))
    }

    @Test
    fun streamingLinksAndPointersAreToldApartByTheirText() {
        assertTrue(MediaFiles.isStreamingLink("http://192.0.2.1:8080/-/Movies"))
        assertFalse(MediaFiles.isStreamingLink("${folder}clip.streaming"))
        assertTrue(MediaFiles.isStreamingPointer("${folder}clip.streaming"))
        assertFalse(MediaFiles.isStreamingPointer("${folder}clip.mp4"))
    }
}
