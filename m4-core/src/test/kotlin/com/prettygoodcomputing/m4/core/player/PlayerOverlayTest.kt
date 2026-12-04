package com.prettygoodcomputing.m4.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The overlay's rules: when the seek bar shows with it, what the time panel says, and the seek bar's track at 2 px per dp. */
class PlayerOverlayTest {
    @Test
    fun seekBarComesWithAShowAndGoesWhenTheOverlayHides() {
        var now = 0L
        val overlay = OverlayTimer { now }
        assertFalse(overlay.isSeekBarShown)
        overlay.show()
        assertTrue(overlay.isSeekBarShown)
        overlay.show(withSeekBar = false)
        assertTrue(overlay.isShown)
        assertFalse(overlay.isSeekBarShown)
        overlay.show()
        now += OverlayTimer.SHOW_TIME + 1
        assertFalse("it goes when the overlay hides", overlay.isSeekBarShown)
        overlay.tick()
        overlay.show(withSeekBar = false)
        assertFalse("a show without it leaves it hidden", overlay.isSeekBarShown)
        overlay.toggle()
        overlay.toggle()
        assertTrue("a toggle shows it with the seek bar", overlay.isSeekBarShown)
        overlay.hide()
        assertFalse(overlay.isSeekBarShown)
    }

    @Test
    fun timePanelIsThePositionOverTheDurationWhichIsLeftOutWhileUnknown() {
        assertEquals(listOf("0:00", "42:46"), OverlayText.timeLines(0, 2_566_000))
        assertEquals(listOf("38:15", "42:46"), OverlayText.timeLines(2_295_999, 2_566_000))
        assertEquals(listOf("1:02:03"), OverlayText.timeLines(3_723_000, 0))
        assertEquals(2_295, OverlayText.seconds(2_295_999))
    }

    @Test
    fun fileNameDropsTheFolderAndTheLastExtension() {
        assertEquals("Show 102.mkv", OverlayText.fileName("content://x/tree/primary%3AV/document/primary%3AV%2FShow%20102.mkv.streaming"))
        assertEquals("", OverlayText.fileName(""))
    }

    @Test
    fun seekBarTrackSits100DpInAnd35DpUpAndTakesTouchesWithin25Dp() {
        val track = SeekBarTrack(width = 1600f, height = 800f, density = 2f)
        assertEquals(200f, track.left)
        assertEquals(1400f, track.right)
        assertEquals(730f, track.centerY)
        assertTrue(track.hits(200f, 680f))
        assertTrue(track.hits(1400f, 780f))
        assertFalse(track.hits(199.9f, 730f))
        assertFalse(track.hits(800f, 679.9f))
        assertFalse(track.hits(800f, 780.1f))
        assertEquals(0, track.progressAt(100f, 600))
        assertEquals(150, track.progressAt(500f, 600))
        assertEquals(149, track.progressAt(499.9f, 600))
        assertEquals(600, track.progressAt(1500f, 600))
        assertEquals(800f, track.thumbX(300, 600))
    }
}
