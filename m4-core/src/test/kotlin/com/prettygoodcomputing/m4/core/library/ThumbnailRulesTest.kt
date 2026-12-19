package com.prettygoodcomputing.m4.core.library

import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** K4's ThumbnailLoaderTest (8 cases, copied), and the rules K4's bind applies before it loads. Names are synthetic. */
class ThumbnailRulesTest {

    @Test
    fun thumbnailsFromAndroid11() {
        assertFalse(ThumbnailRules.isSupportedOn(27))
        assertFalse(ThumbnailRules.isSupportedOn(29))
        assertTrue(ThumbnailRules.isSupportedOn(30))
        assertTrue(ThumbnailRules.isSupportedOn(36))
    }

    @Test
    @Covers(14)
    fun thumbnailTime_usesPositionAfterThreeMinutes() {
        assertEquals(240_000L, ThumbnailRules.thumbnailTimeMs(240_000L, 600_000L))
        // exactly 3:00 is not past 3:00, falls back by duration
        assertEquals(180_000L, ThumbnailRules.thumbnailTimeMs(180_000L, 600_000L))
        assertEquals(180_000L, ThumbnailRules.thumbnailTimeMs(90_000L, 600_000L))
    }

    @Test
    @Covers(14)
    fun thumbnailTime_ignoresPositionWhenFinished() {
        assertEquals(180_000L, ThumbnailRules.thumbnailTimeMs(598_000L, 600_000L, true))
        assertEquals(10_000L, ThumbnailRules.thumbnailTimeMs(240_000L, 250_000L, true))
    }

    @Test
    @Covers(14)
    fun thumbnailTime_clampsPositionBeforeEnd() {
        assertEquals(598_000L, ThumbnailRules.thumbnailTimeMs(600_000L, 600_000L))
    }

    @Test
    @Covers(14)
    fun thumbnailTime_fallsBackByDuration() {
        assertEquals(180_000L, ThumbnailRules.thumbnailTimeMs(0L, 300_001L))
        assertEquals(10_000L, ThumbnailRules.thumbnailTimeMs(0L, 300_000L))
        assertEquals(10_000L, ThumbnailRules.thumbnailTimeMs(30_000L, 30_001L))
        assertEquals(0L, ThumbnailRules.thumbnailTimeMs(0L, 30_000L))
    }

    @Test
    @Covers(15)
    fun landscapeCropRect_takesMiddleOfMiddleThreeQuarters() {
        // 16:9 frame: middle 216 rows, then middle 384 columns
        assertEquals(listOf(64, 36, 384, 216), ThumbnailRules.landscapeCropRect(512, 288, 16.0f / 9.0f))
        assertEquals(listOf(94, 30, 324, 182), ThumbnailRules.landscapeCropRect(512, 243, 16.0f / 9.0f))
        assertEquals(listOf(42, 40, 427, 240), ThumbnailRules.landscapeCropRect(512, 320, 16.0f / 9.0f))
        // near square frame: full width, 225 rows centred in the middle 285
        assertEquals(listOf(0, 77, 400, 225), ThumbnailRules.landscapeCropRect(400, 380, 16.0f / 9.0f))
        // M4's 4:3: a 16:9 frame's middle 216 rows, 288 columns in the middle
        assertEquals(listOf(112, 36, 288, 216), ThumbnailRules.landscapeCropRect(512, 288, ThumbnailRules.ASPECT_RATIO))
    }

    @Test
    @Covers(15)
    fun faceCropRect_zoomsInOnFace() {
        // 2:1 frame: normal crop is 256x192 at 128,32, eyes 46 apart -> 230 wide
        val crop = listOf(128, 32, 256, 192)
        assertEquals(listOf(60, 37, 230, 173), ThumbnailRules.faceCropRect(512, crop, 174.66f, 100.0f, 46.0f))
        // small face: zoom stops at 2x
        assertEquals(listOf(136, 52, 128, 96), ThumbnailRules.faceCropRect(512, crop, 200.0f, 90.0f, 20.0f))
        // big face: never wider than the normal crop
        assertEquals(listOf(72, 32, 256, 192), ThumbnailRules.faceCropRect(512, crop, 200.0f, 90.0f, 100.0f))
    }

    @Test
    @Covers(15)
    fun faceCropRect_staysInsideFrameAndCropRows() {
        val crop = listOf(128, 32, 256, 192)
        // face at the top left corner
        assertEquals(listOf(0, 32, 230, 173), ThumbnailRules.faceCropRect(512, crop, 10.0f, 5.0f, 46.0f))
        // face at the bottom right corner
        assertEquals(listOf(282, 51, 230, 173), ThumbnailRules.faceCropRect(512, crop, 505.0f, 250.0f, 46.0f))
    }

    @Test
    @Covers(15)
    fun portraitCropRect_takesMiddleOfTopHalfOfCentrePortrait() {
        // 9:16 frame: top 256 rows, 162 high crop in the middle
        assertEquals(listOf(0, 47, 288, 162), ThumbnailRules.portraitCropRect(288, 512, 16.0f / 9.0f))
        // landscape frame: centre 162 wide portrait region, top 144 rows, 91 high crop in the middle
        assertEquals(listOf(175, 26, 162, 91), ThumbnailRules.portraitCropRect(512, 288, 16.0f / 9.0f))
        // taller than 9:16: full width, top 360 rows, 152 high crop in the middle
        assertEquals(listOf(0, 104, 270, 152), ThumbnailRules.portraitCropRect(270, 720, 16.0f / 9.0f))
    }

    @Test
    fun onlyM4Mp4AndMkvFilesOrPointersToThemAreSupported() {
        assertTrue(ThumbnailRules.isSupported(FileItem("content://probe/document/x%2Fclip.mp4")))
        assertTrue(ThumbnailRules.isSupported(FileItem("content://probe/document/x%2Fclip.M4")))
        assertTrue(ThumbnailRules.isSupported(FileItem("content://probe/document/x%2Fclip.mkv")))
        assertFalse(ThumbnailRules.isSupported(FileItem("content://probe/document/x%2Fclip.mp3")))
        assertFalse(ThumbnailRules.isSupported(FileItem("http://probe/x/clip.m3u8")))
        // a .streaming file takes its link's type, and has none before it is read
        val pointer = "content://probe/document/x%2Fclip.streaming"
        assertTrue(ThumbnailRules.isSupported(FileItem(pointer, streamingUrl = "http://probe/x/clip.mp4")))
        assertFalse(ThumbnailRules.isSupported(FileItem(pointer, streamingUrl = "http://probe/x/clip.mpd")))
        assertFalse(ThumbnailRules.isSupported(FileItem(pointer)))
        assertEquals("http://probe/x/clip.mp4", ThumbnailRules.sourceUrl(FileItem(pointer, streamingUrl = "http://probe/x/clip.mp4")))
    }

    @Test
    fun theKeyIsTheFileItsFrameTimeAndRotation() {
        val url = "content://probe/document/x%2Fclip.mp4"
        assertEquals("$url|240000|false", ThumbnailRules.cacheKey(FileItem(url, position = 240_000L, duration = 600_000L)))
        assertEquals("$url|180000|true", ThumbnailRules.cacheKey(FileItem(url, duration = 600_000L, rotated = true)))
        assertFalse(ThumbnailRules.canLoad(FileItem(url)))
        assertFalse(ThumbnailRules.canLoad(FileItem(url, duration = 600_000L, error = true)))
        assertTrue(ThumbnailRules.canLoad(FileItem(url, duration = 600_000L)))
    }

    @Test
    @Covers(16)
    fun aStreamingFailureIsTriedAgainAfterAMinuteALocalOneNever() {
        assertEquals(61_000L, ThumbnailRules.retryAt(streaming = true, now = 1_000L))
        assertEquals(Long.MAX_VALUE, ThumbnailRules.retryAt(streaming = false, now = 1_000L))
        assertEquals(61_000L, ThumbnailRules.retryAt(streaming = false, now = 1_000L, timedOut = true))
    }
}
