package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.MediaSourceType
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.K4Playback
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayItemTest {

    private val cases = K4Playback.load().mediaItems
    private val folder = "content://com.android.externalstorage.documents/tree/primary%3AProbe%2Fmedia/document/primary%3AProbe%2Fmedia%2F"

    @Test
    fun filesPlayFromTheirOwnAddressAsInK4() {
        val same = cases.filter { it.intendedDifference == null }
        check(same.isNotEmpty())
        val wrong = same.mapNotNull { case ->
            val item = PlayItem.of(FileItem(url = case.url, streamingUrl = case.streamingUrl)) { it }
            val k4Source = when (case.source) {
                "HlsMediaSource\$Factory" -> MediaSourceType.HLS
                "DashMediaSource\$Factory" -> MediaSourceType.DASH
                "ProgressiveMediaSource\$Factory" -> MediaSourceType.PROGRESSIVE
                else -> error("unknown source ${case.source}")
            }
            if (item.uri == case.uri && item.mediaId == case.mediaId && item.sourceType == k4Source) null else "${case.url}: M4 $item"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    @Covers(98)
    fun aPointerFilePlaysTheServerUrlItHolds() {
        val pointers = cases.filter { it.intendedDifference != null }
        check(pointers.isNotEmpty())
        val wrong = pointers.mapNotNull { case ->
            val item = PlayItem.of(FileItem(url = case.url, streamingUrl = case.streamingUrl)) { it }
            if (item.uri == case.streamingUrl && item.mediaId == case.url) null else "${case.url}: M4 $item"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    @Covers(98)
    fun aPointerPlaysFromTheServerThatAnsweredWithTheSourceOfWhatPlays() {
        val pointer = FileItem(url = "${folder}clip.streaming", streamingUrl = "http://192.0.2.1:8080/media/clip.m3u8")
        val item = PlayItem.of(pointer) { it.replace("192.0.2.1", "192.0.2.2") }
        assertEquals(PlayItem("http://192.0.2.2:8080/media/clip.m3u8", pointer.url, "clip", MediaSourceType.HLS), item)
    }

    @Test
    fun aPointerWithNoServerUrlPlaysItselfAsK4Does() {
        val pointer = FileItem(url = "${folder}clip.streaming")
        assertEquals(PlayItem(pointer.url, pointer.url, "clip", MediaSourceType.PROGRESSIVE), PlayItem.of(pointer) { it })
    }

    @Test
    fun aStreamingFileIsResolvedAndNamedFromItsUrl() {
        val file = FileItem(url = "http://192.0.2.1:8080/media/Clip%20One.mpd", streamingUrl = "http://192.0.2.1:8080/media/Clip%20One.mpd")
        val item = PlayItem.of(file) { it.replace("192.0.2.1", "192.0.2.2") }
        assertEquals(PlayItem("http://192.0.2.2:8080/media/Clip%20One.mpd", file.url, "Clip One", MediaSourceType.DASH), item)
    }
}
