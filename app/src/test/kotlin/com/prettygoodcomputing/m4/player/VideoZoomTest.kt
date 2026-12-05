package com.prettygoodcomputing.m4.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.IntSize
import com.prettygoodcomputing.m4.core.player.ResizeMode
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The video's zoom on Robolectric at xhdpi on a 1600 x 800 px screen (PlayerFragment.kt:645-711, 1079-1145;
 * XorPlayerView.kt:229-245): each open fits or turns the video by ZoomRules.open in one 200 ms animation, the overlay
 * hidden meanwhile and drawn upright and full size outside the video, and the subtitles scaled in Fill. A 16:9 video
 * fills the screen 1600 x 900 px, cut 50 px top and bottom.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class VideoZoomTest {
    @get:Rule
    val compose = createComposeRule()

    private val controls = FakePlayerControls().apply { player = VideoSizePlayer(1920, 1080) }
    private val zoom = VideoZoomState()
    private var shown by mutableStateOf(true)

    // a new state per show, as MainActivity.play makes one with its overlay up; the zoom is kept across shows
    private fun show(clockRuns: Boolean = true, animates: Boolean = true) {
        compose.mainClock.autoAdvance = clockRuns
        compose.setContent {
            if (shown) {
                val state = remember { PlayerScreenState { 1_000_000L }.apply { showOverlay() } }
                PlayerScreen(controls, onFinish = {}, state = state, zoom = zoom)
            }
        }
        when {
            clockRuns -> compose.waitForIdle()
            animates -> startAnimation()
        }
    }

    private fun showAgain() {
        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
    }

    // the open's effect, then the animation's first frame
    private fun startAnimation() {
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        assertTrue(zoom.animating)
    }

    private fun advance(millis: Long) = compose.mainClock.advanceTimeBy(millis)

    private fun layer() = compose.onNodeWithTag(VIDEO_LAYER_TAG).fetchSemanticsNode().config[VideoLayerKey]

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun subtitleRatio() =
        compose.onNode(SemanticsMatcher.keyIsDefined(SubtitleRatioKey)).fetchSemanticsNode().config[SubtitleRatioKey]

    @Test
    @Covers(213)
    fun aFitOrZoomAnimatesOver200MsSwitchingTheModeFirstWhenSaved() {
        controls.url = T_FOLDER_FILE
        show(clockRuns = false)
        assertEquals("applyZoom saves at once", ResizeMode.FIT to 1.1f, controls.savedResizeMode to controls.savedScaleFactor)
        advance(100)
        val halfway = layer()
        assertTrue("halfway: ${halfway.scale}", halfway.scale > 1.02f && halfway.scale < 1.08f)
        assertEquals(ResizeMode.FIT, halfway.resizeMode)
        advance(120)
        assertEquals(VideoLayer(1.1f, 0.0f, 0.0f, ResizeMode.FIT), layer())
        assertFalse(zoom.animating)
    }

    @Test
    @Covers(213)
    fun aRememberedZoomSwitchesTheModeAtTheEnd() {
        controls.saveZoom(ResizeMode.FIT, 1.1f)
        show(clockRuns = false)
        advance(100)
        assertEquals(ResizeMode.ZOOM, layer().resizeMode)
        advance(120)
        assertEquals(VideoLayer(1.1f, 0.0f, 0.0f, ResizeMode.FIT), layer())
    }

    @Test
    @Covers(192)
    fun theOverlayIsHiddenWhileTheZoomAnimates() {
        controls.url = T_FOLDER_FILE
        show(clockRuns = false)
        compose.onNodeWithTag(TIME_PANEL_TAG).assertDoesNotExist()
        advance(100)
        compose.onNodeWithTag(TIME_PANEL_TAG).assertDoesNotExist()
        advance(120)
        compose.onNodeWithTag(TIME_PANEL_TAG).assertExists()
    }

    @Test
    fun withNoChangeTheOverlayShowsAtOnce() {
        show(clockRuns = false, animates = false)
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        assertFalse(zoom.animating)
        compose.onNodeWithTag(TIME_PANEL_TAG).assertExists()
    }

    @Test
    @Covers(193)
    fun theTextAndBarsStayUprightAndFullSizeOverATurnedZoomedVideo() {
        show()
        assertEquals(VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.ZOOM), layer())
        val timePanel = bounds(TIME_PANEL_TAG)
        val fileName = bounds(FILE_NAME_TAG)
        val seekBar = bounds(SEEK_BAR_TAG)
        controls.isRotated = true
        showAgain()
        assertEquals("turned -90 degrees at 1.8, the screen not wide", VideoLayer(1.8f, -90.0f, 0.0f, ResizeMode.FIT), layer())
        assertEquals(timePanel, bounds(TIME_PANEL_TAG))
        assertEquals(fileName, bounds(FILE_NAME_TAG))
        assertEquals(seekBar, bounds(SEEK_BAR_TAG))
    }

    @Test
    @Covers(214)
    fun inFillTheSubtitlesScaleToTheScreenAndInFitTheyKeepTheirSize() {
        show()
        assertEquals(IntSize(1600, 900), compose.onNodeWithTag(VIDEO_TAG).fetchSemanticsNode().size)
        assertEquals(1.1f * 800f / 900f, subtitleRatio(), 0.0001f)
        controls.savedWidth = 1440
        controls.savedHeight = 1080
        showAgain()
        assertEquals(ResizeMode.FIT, layer().resizeMode)
        assertEquals(1.0f, subtitleRatio())
    }

    private companion object {
        // a file in a "t" folder opens at the zoomed fit, 1.1
        const val T_FOLDER_FILE = "content://test/tree/primary%3At/document/primary%3At%2FSample%20Clip%2001.mp4"
    }
}
