package com.prettygoodcomputing.m4.player

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The text shader's mask at the S26's 2340 x 1080 px and 3.0 density with its 111 px cutout: K4's boxes, by
 * XorPlayerView.applyTextShader's keys and order, each text panel 4 dp and the cutout in from its side and 2 dp from the
 * top or bottom, the seek bar 100 dp and the cutout in and 35 dp up, the volume bar 240 dp wide and centred, every box
 * grown by half its outline: 1 px round text, at any density, as K4's, 0.5 dp round the bars.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OverlayMaskTest {
    private val width = 2340
    private val height = 1080
    private val cutout = 111
    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val content = OverlayContent(
        shown = true,
        timeLines = listOf("38:15", "42:46"),
        fileName = "Sample Show 102.mkv",
        seekBarShown = true,
        seekBarMax = 2566,
        seekBarProgress = 2295,
        volumeBarShown = true,
        volumeBarMax = 15,
        volumeBarProgress = 9,
        infoLines = listOf("1920  x 960", "984M"),
        clock = "85% 3:42",
    )

    @Test
    fun theBoxesAreK4sInK4sOrder() {
        val boxes = OverlayMask(3f).draw(bitmap, content, cutout)
        assertEquals(
            listOf("panel false true", "panel false false", "panel true false", "panel true true", "seek", "volume"),
            boxes.map { it.first },
        )
        val box = boxes.toMap()
        assertEquals(12f + cutout - 1f, box.getValue("panel false true").left)
        assertEquals(5f, box.getValue("panel false true").top)
        assertEquals(12f + cutout - 1f, box.getValue("panel false false").left)
        assertEquals(height - 5f, box.getValue("panel false false").bottom)
        assertEquals(width - 12f - cutout + 1f, box.getValue("panel true false").right)
        assertEquals(width - 12f - cutout + 1f, box.getValue("panel true true").right)
        assertEquals(5f, box.getValue("panel true true").top)
        assertEquals(RectF(300f + cutout - 1.5f, height - 120f - 1.5f, width - 300f - cutout + 1.5f, height - 90f + 1.5f), box.getValue("seek"))
        val volume = box.getValue("volume")
        assertEquals((width - 720f) / 2f - 1.5f, volume.left)
        assertEquals((width + 720f) / 2f + 1.5f, volume.right)
        assertEquals(18f + 3f, volume.bottom - volume.top)
    }

    // across each row of the info bar, every run of outline (green) from the clear mask to a glyph (red): K4's 2 px
    // stroke kept off the glyph leaves about 1 px, where 2 dp would leave 3 px at this density
    @Test
    @Covers(409)
    fun theTextsOutlineIsK4s1PxOutsideTheGlyphsAtAnyDensity() {
        OverlayMask(3f).draw(bitmap, content.copy(timeLines = emptyList(), fileName = "", clock = "", seekBarShown = false, volumeBarShown = false), cutout)
        val runs = mutableListOf<Int>()
        for (y in 0 until 60) {
            var run = -1
            for (x in 0 until width / 2) {
                val pixel = bitmap.getPixel(x, y)
                when {
                    Color.alpha(pixel) < 64 -> run = 0
                    Color.red(pixel) >= 128 -> { if (run > 0) runs += run; run = -1 }
                    run >= 0 -> run++
                }
            }
        }
        assertTrue("edges found: ${runs.size}", runs.size >= 20)
        assertTrue("outline runs $runs", runs.sorted()[runs.size / 2] <= 2)
    }

    @Test
    fun aHiddenOverlayLeavesTheVolumeBarAlone() {
        val boxes = OverlayMask(3f).draw(bitmap, content.copy(shown = false), cutout)
        assertEquals(listOf("volume"), boxes.map { it.first })
    }
}
