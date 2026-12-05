package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** K4's PanelShadeTest, its five cases as they are, then the settings the player uses and the shader's first pick. */
class PanelShadeTest {

    private val settings = PanelShade.Settings(whiteBelow = 0.4f, blackAbove = 0.6f, hold = 3000L)

    @Test
    fun firstChoiceIsByTheMiddle() {
        assertTrue(PanelShade.first(0.49f, 0L).whiteText)
        assertFalse(PanelShade.first(0.5f, 0L).whiteText)
    }

    @Test
    @Covers(198)
    fun staysWithinTheBand() {
        val white = PanelShade(true, 0L)
        assertFalse(white.update(0.6f, 10000L, settings))
        assertTrue(white.whiteText)
        val black = PanelShade(false, 0L)
        assertFalse(black.update(0.4f, 10000L, settings))
        assertFalse(black.whiteText)
    }

    @Test
    @Covers(198)
    fun switchesPastEachEdge() {
        val white = PanelShade(true, 0L)
        assertTrue(white.update(0.61f, 10000L, settings))
        assertFalse(white.whiteText)
        assertEquals(10000L, white.switchTime)
        val black = PanelShade(false, 0L)
        assertTrue(black.update(0.39f, 10000L, settings))
        assertTrue(black.whiteText)
    }

    @Test
    @Covers(198)
    fun holdBlocksASwitchUntilItHasPassed() {
        val shade = PanelShade(true, 1000L)
        assertFalse(shade.update(0.9f, 3999L, settings))
        assertTrue(shade.whiteText)
        assertTrue(shade.update(0.9f, 4000L, settings))
    }

    @Test
    fun noHoldIsTheBandAlone() {
        val bandOnly = settings.copy(hold = 0L)
        val shade = PanelShade(true, 1000L)
        assertTrue(shade.update(0.9f, 1000L, bandOnly))
        assertTrue(shade.update(0.1f, 1000L, bandOnly))
        assertTrue(shade.whiteText)
    }

    @Test
    @Covers(198)
    fun thePlayerSwitchesToBlackAboveSixtyAndToWhiteBelowFortyPercentAtMostEverySixHundredMilliseconds() {
        val player = PanelSampler.SETTINGS
        val shade = PanelShade(true, 0L)
        assertFalse(shade.update(0.6f, 600L, player))
        assertFalse(shade.update(0.61f, 599L, player))
        assertTrue(shade.update(0.61f, 600L, player))
        assertFalse(shade.whiteText)
        assertFalse(shade.update(0.4f, 1200L, player))
        assertFalse(shade.update(0.39f, 1199L, player))
        assertTrue(shade.update(0.39f, 1200L, player))
        assertTrue(shade.whiteText)
    }

    @Test
    @Covers(199)
    fun beforeTheFirstSampleTheShaderPicksFromTheCentresOfAThreeByEightGrid() {
        val points = mutableListOf<Pair<Float, Float>>()
        PanelGrid.whiteText(0f, 0f, 160f, 30f) { x, y -> points += x to y; 0f }
        val xs = listOf(10f, 30f, 50f, 70f, 90f, 110f, 130f, 150f)
        val ys = listOf(5f, 15f, 25f)
        assertEquals(xs.flatMap { x -> ys.map { y -> x to y } }, points)

        val offset = mutableListOf<Pair<Float, Float>>()
        PanelGrid.whiteText(100f, 200f, 116f, 203f) { x, y -> offset += x to y; 0f }
        assertEquals(100f + 1f to 200f + 0.5f, offset.first())
        assertEquals(116f - 1f to 203f - 0.5f, offset.last())
    }

    @Test
    @Covers(199)
    fun beforeTheFirstSampleAnAverageUpToHalfGivesWhiteTextAndAboveItBlack() {
        assertTrue(PanelGrid.whiteText(0f, 0f, 80f, 30f) { _, _ -> 0.2f })
        assertFalse(PanelGrid.whiteText(0f, 0f, 80f, 30f) { _, _ -> 0.8f })
        assertTrue(PanelGrid.whiteText(0f, 0f, 80f, 30f) { _, _ -> 0.5f })
        assertFalse(PanelGrid.whiteText(0f, 0f, 80f, 30f) { _, _ -> 0.51f })
        assertFalse(PanelShade.first(0.5f, 0L).whiteText)

        // the left five columns black and the right three white average 3 / 8, so white text
        assertTrue(PanelGrid.whiteText(0f, 0f, 80f, 30f) { x, _ -> if (x > 50f) 1f else 0f })
        // the left three black and the right five white average 5 / 8, so black text
        assertFalse(PanelGrid.whiteText(0f, 0f, 80f, 30f) { x, _ -> if (x > 30f) 1f else 0f })
    }
}
