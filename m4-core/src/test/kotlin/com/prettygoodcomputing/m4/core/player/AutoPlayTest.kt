package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.player.AutoPlay.Background
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** K4's MainActivity.onStart and PlayerService.handOffBackgroundPlayer: when M4 auto plays, and the pushed player's fate. */
class AutoPlayTest {
    private val first = "content://com.android.externalstorage.documents/tree/primary%3AFirst"
    private val second = "content://com.android.externalstorage.documents/tree/primary%3ASecond"
    private val inFirst = "$first/document/primary%3AFirst%2Fa.mp4"
    private val inSecond = "$second/document/primary%3ASecond%2Fb.mp4"

    private fun background(
        pushed: Boolean = true,
        autoPlay: Boolean = true,
        playing: Boolean = true,
        url: String = inFirst,
        firstFolder: String = first,
    ) = AutoPlay.background(pushed, autoPlay, playing, url, firstFolder)

    @Test
    fun autoPlayFromTheNotificationOrInSplitScreenUnlessCancelled() {
        assertTrue(AutoPlay.isOn(fromNotification = true, inMultiWindow = false, cancelled = false))
        assertTrue(AutoPlay.isOn(fromNotification = false, inMultiWindow = true, cancelled = false))
        assertFalse(AutoPlay.isOn(fromNotification = false, inMultiWindow = false, cancelled = false))
        assertFalse(AutoPlay.isOn(fromNotification = true, inMultiWindow = true, cancelled = true))
    }

    @Test
    @Covers(278)
    fun openingM4WithoutAutoPlayStopsThePushedPlayer() {
        assertEquals(Background.STOP, background(autoPlay = false))
        assertEquals(Background.STOP, background(autoPlay = false, url = inSecond))
        assertEquals(Background.STOP, background(autoPlay = false, playing = false))
    }

    @Test
    fun withAutoPlayAPlayingFileOfTheFirstFolderGoesBackToTheScreen() {
        assertEquals(Background.HAND_BACK, background())
        val streamingFolder = "http://192.0.2.1:8080/videos"
        assertEquals(Background.HAND_BACK, background(url = "$streamingFolder/c.mp4", firstFolder = streamingFolder))
    }

    @Test
    fun withAutoPlayAPausedFileOrOneOfAnotherFolderStops() {
        assertEquals(Background.STOP, background(playing = false))
        assertEquals(Background.STOP, background(url = inSecond))
        assertEquals(Background.STOP, background(url = inFirst, firstFolder = ""))
        assertEquals(Background.STOP, background(url = "", firstFolder = ""))
    }

    // the list's preload and the player screen's playlist aren't K4's background player
    @Test
    fun withNothingPushedNothingStops() {
        assertEquals(Background.NONE, background(pushed = false, autoPlay = false))
        assertEquals(Background.NONE, background(pushed = false))
    }
}
