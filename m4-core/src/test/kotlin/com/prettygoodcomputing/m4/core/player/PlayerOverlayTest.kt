package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.core.library.UnfinishedCounts
import com.prettygoodcomputing.m4.testing.Covers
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
        assertFalse(overlay.isSeekBarShown(held = false, repeat = false))
        overlay.show()
        assertTrue(overlay.isSeekBarShown(held = false, repeat = false))
        overlay.show(withSeekBar = false)
        assertTrue(overlay.isShown)
        assertFalse(overlay.isSeekBarShown(held = false, repeat = false))
        overlay.show()
        now += OverlayTimer.SHOW_TIME + 1
        assertFalse("it goes when the overlay hides", overlay.isSeekBarShown(held = false, repeat = false))
        overlay.tick(held = false)
        overlay.show(withSeekBar = false)
        assertFalse("a show without it leaves it hidden", overlay.isSeekBarShown(held = false, repeat = false))
        overlay.toggle(held = false)
        overlay.toggle(held = false)
        assertTrue("a toggle shows it with the seek bar", overlay.isSeekBarShown(held = false, repeat = false))
        overlay.hide(held = false)
        assertFalse(overlay.isSeekBarShown(held = false, repeat = false))
    }

    @Test
    fun aHeldOverlayStaysVisibleAndItsSeekBarFollowsK4sUpdateControls() {
        var now = 0L
        val overlay = OverlayTimer { now }
        assertTrue("held, it shows before any show", overlay.isVisible(held = true))
        assertFalse("but with no seek bar", overlay.isSeekBarShown(held = true, repeat = false))
        overlay.show(withSeekBar = false)
        overlay.hide(held = true)
        assertFalse(overlay.isShown)
        assertTrue("a hide while held leaves it visible", overlay.isVisible(held = true))
        assertTrue("and brings the seek bar", overlay.isSeekBarShown(held = true, repeat = false))
        assertFalse("never during a repeat", overlay.isSeekBarShown(held = true, repeat = true))
        overlay.tick(held = true)
        assertTrue("the tick leaves it while visible", overlay.isSeekBarShown(held = true, repeat = false))
        overlay.tick(held = false)
        assertFalse(overlay.isSeekBarShown(held = true, repeat = false))
        overlay.show()
        now += OverlayTimer.SHOW_TIME + 1
        overlay.tick(held = true)
        assertTrue("past its 30 s a held overlay keeps it", overlay.isSeekBarShown(held = true, repeat = false))
        assertFalse("until no longer held", overlay.isSeekBarShown(held = false, repeat = false))
    }

    @Test
    fun anUpdateAfterATwistSetsTheSeekBarAsAShowWouldAndKeepsThe30S() {
        var now = 0L
        val overlay = OverlayTimer { now }
        overlay.show(withSeekBar = false)
        now += 10_000
        overlay.update(held = false)
        assertTrue(overlay.isSeekBarShown(held = false, repeat = false))
        now += OverlayTimer.SHOW_TIME - 10_000 + 1
        assertFalse("the 30 s still run from the show", overlay.isShown)
        overlay.update(held = false)
        assertFalse(overlay.isSeekBarShown(held = true, repeat = false))
    }

    @Test
    fun theOverlayIsHeldNearTheStartAndEndAndDuringARepeatOrSpeedUp() {
        val long = 30 * 60_000L
        val short = 10 * 60_000L
        assertTrue(OverlayHold.holds(0, long, repeat = false, speed = 1f))
        assertTrue(OverlayHold.holds(59_999, long, repeat = false, speed = 1f))
        assertFalse(OverlayHold.holds(60_000, long, repeat = false, speed = 1f))
        assertFalse(OverlayHold.holds(long - 120_000, long, repeat = false, speed = 1f))
        assertTrue(OverlayHold.holds(long - 119_999, long, repeat = false, speed = 1f))
        assertTrue(OverlayHold.holds(9_999, short, repeat = false, speed = 1f))
        assertFalse(OverlayHold.holds(10_000, short, repeat = false, speed = 1f))
        assertFalse(OverlayHold.holds(short - 15_000, short, repeat = false, speed = 1f))
        assertTrue(OverlayHold.holds(short - 14_999, short, repeat = false, speed = 1f))
        assertTrue("15 min is short", OverlayHold.holds(15 * 60_000L - 14_999, 15 * 60_000L, repeat = false, speed = 1f))
        assertTrue("an unknown duration is long", OverlayHold.holds(59_999, 0, repeat = false, speed = 1f))
        assertFalse("and never near its end", OverlayHold.holds(600_000, 0, repeat = false, speed = 1f))
        assertTrue(OverlayHold.holds(300_000, long, repeat = true, speed = 1f))
        assertTrue(OverlayHold.holds(300_000, long, repeat = false, speed = 3f))
        assertFalse(OverlayHold.holds(300_000, long, repeat = false, speed = 1f))
    }

    @Test
    fun timePanelIsThePositionOverTheDurationWhichIsLeftOutWhileUnknown() {
        assertEquals(listOf("0:00", "42:46"), OverlayText.timeLines(0, 2_566_000))
        assertEquals(listOf("38:15", "42:46"), OverlayText.timeLines(2_295_999, 2_566_000))
        assertEquals(listOf("1:02:03"), OverlayText.timeLines(3_723_000, 0))
        assertEquals(2_295, OverlayText.seconds(2_295_999))
    }

    @Test
    fun timePanelLeadsWithTheSpeedAndMarksAFastForwardRepeatOnBothLines() {
        assertEquals(listOf("3x 38:15", "42:46"), OverlayText.timeLines(2_295_000, 2_566_000, speed = 3f))
        assertEquals(listOf("6x 38:15", "42:46"), OverlayText.timeLines(2_295_000, 2_566_000, speed = 6f))
        assertEquals(listOf("38:15 >>", "42:46 >>"), OverlayText.timeLines(2_295_000, 2_566_000, fastForwardRepeat = true))
        assertEquals("an unknown duration still gets its mark", listOf("38:15 >>", " >>"), OverlayText.timeLines(2_295_000, 0, fastForwardRepeat = true))
    }

    @Test
    fun infoBarSaysTurnedPausedTheVideoSizeAndTheFileSize() {
        val mb = 1024L * 1024L
        assertEquals(listOf("1920  x 960", "984M"), OverlayText.infoLines(false, null, 1920, 960, 984 * mb + 5))
        assertEquals(listOf("\u21B1 Paused", "1920  x 960", "984M"), OverlayText.infoLines(true, "Paused", 1920, 960, 984 * mb))
        assertEquals(listOf("\u21B1 1920  x 960", "984M"), OverlayText.infoLines(true, null, 1920, 960, 984 * mb))
        assertEquals("no size while either side is unknown", listOf("Paused", "984M"), OverlayText.infoLines(false, "Paused", 1920, 0, 984 * mb))
        assertEquals("no file size while unknown", listOf("\u21B1 "), OverlayText.infoLines(true, null, 0, 0, 0))
        assertEquals(emptyList<String>(), OverlayText.infoLines(false, null, 0, 0, 0))
    }

    @Test
    @Covers(411)
    fun infoBarPutsTheFoldersUnfinishedJavAndOtherCountsUnderTheFileSize() {
        val mb = 1024L * 1024L
        assertEquals(listOf("1920  x 960", "984M", "10:4"), OverlayText.infoLines(false, null, 1920, 960, 984 * mb, UnfinishedCounts(10, 4)))
        assertEquals(listOf("\u21B1 Paused", "1920  x 960", "984M", "10:0"), OverlayText.infoLines(true, "Paused", 1920, 960, 984 * mb, UnfinishedCounts(10, 0)))
        assertEquals("under the video's size while the file size is unknown", listOf("1920  x 960", "0:3"),
            OverlayText.infoLines(false, null, 1920, 960, 0, UnfinishedCounts(0, 3)))
        assertEquals("none without both types", listOf("1920  x 960", "984M"), OverlayText.infoLines(false, null, 1920, 960, 984 * mb, null))
    }

    @Test
    fun timePanelPutsTheFoldersAudioEffectsOnALineUnderTheDuration() {
        assertEquals(listOf("38:15", "42:46", "Normalize"), OverlayText.timeLines(2_295_000, 2_566_000, effectsLabel = "Normalize"))
        assertEquals("the speed and the mark stay on the time lines", listOf("3x 38:15 >>", "42:46 >>", "Loud"),
            OverlayText.timeLines(2_295_000, 2_566_000, speed = 3f, fastForwardRepeat = true, effectsLabel = "Loud"))
        assertEquals("under the position while the duration is unknown", listOf("38:15", "Loud"), OverlayText.timeLines(2_295_000, 0, effectsLabel = "Loud"))
        assertEquals("off says nothing", listOf("38:15", "42:46"), OverlayText.timeLines(2_295_000, 2_566_000, effectsLabel = ""))
        val mb = 1024L * 1024L
        assertEquals("and the info bar ends with the file size", listOf("1920  x 960", "984M"), OverlayText.infoLines(false, null, 1920, 960, 984 * mb))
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

    @Test
    fun seekBarTrackMovesInByTheCutoutPaddingOnBothSides() {
        val track = SeekBarTrack(width = 1600f, height = 800f, density = 2f, cutoutPadding = 50f)
        assertEquals(250f, track.left)
        assertEquals(1350f, track.right)
        assertFalse(track.hits(249.9f, 730f))
        assertTrue(track.hits(250f, 730f))
        assertFalse(track.hits(1350.1f, 730f))
        assertEquals(0, track.progressAt(200f, 550))
        assertEquals(550, track.progressAt(1350f, 550))
    }
}
