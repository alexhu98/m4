package com.prettygoodcomputing.m4.player

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The video's zoom on Robolectric at xhdpi on a 1600 x 800 px screen (PlayerFragment.kt:645-711, 1079-1145;
 * XorPlayerView.kt:229-245): each open fits or turns the video by ZoomRules.open at once, the remote's pinch and twist
 * in one 200 ms animation, the overlay hidden meanwhile and drawn upright and full size outside the video, and the
 * subtitles scaled in Fill. A 16:9 video fills the screen 1600 x 900 px, cut 50 px top and bottom.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class VideoZoomTest {
    @get:Rule
    val compose = createComposeRule()

    private val controls = FakePlayerControls().apply { player = VideoSizePlayer(1920, 1080) }
    private val zoom = VideoZoomState()
    private var shown by mutableStateOf(true)
    private var state = PlayerScreenState()

    // a new state per show, as MainActivity.play makes one with its overlay up; the zoom is kept across shows
    private fun show(clockRuns: Boolean = true) {
        compose.mainClock.autoAdvance = clockRuns
        compose.setContent {
            if (shown) {
                state = remember { PlayerScreenState { 1_000_000L }.apply { showOverlay() } }
                PlayerScreen(controls, onFinish = {}, state = state, zoom = zoom)
            }
        }
        if (clockRuns) compose.waitForIdle() else frames()
    }

    private fun showAgain() {
        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
    }

    // the open's or the pinch's effect, then the animation's first frame
    private fun frames() = repeat(3) { compose.mainClock.advanceTimeByFrame() }

    // the remote's pinch or, past 45 degrees, twist
    private fun pinch(scaleFactor: Float, rotation: Float = 0.0f) {
        compose.runOnUiThread {
            state.pinch(scaleFactor, rotation)
            Snapshot.sendApplyNotifications()
        }
        frames()
        assertTrue(zoom.animating)
    }

    // the next file, as the playlist moves on with the screen up
    private fun next(url: String, rotated: Boolean = false) {
        compose.runOnUiThread {
            controls.url = url
            controls.isRotated = rotated
            state.updateControls(controls)
            Snapshot.sendApplyNotifications()
        }
    }

    // each frame's layer until the open's effect has run, so a frame between the two zooms would show
    private fun layersOverFrames(): List<VideoLayer> = List(3) {
        compose.mainClock.advanceTimeByFrame()
        layer()
    }

    private fun advance(millis: Long) = compose.mainClock.advanceTimeBy(millis)

    private fun layer() = compose.onNodeWithTag(VIDEO_LAYER_TAG).fetchSemanticsNode().config[VideoLayerKey]

    // the player's change, its onEvents posted to the front of the main looper, before the next frame
    private fun player(change: () -> Unit) {
        compose.runOnUiThread(change)
        shadowOf(Looper.getMainLooper()).idle()
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
    }

    private fun covered() = compose.onAllNodesWithTag(VIDEO_SHUTTER_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun subtitleRatio() =
        compose.onNode(SemanticsMatcher.keyIsDefined(SubtitleRatioKey)).fetchSemanticsNode().config[SubtitleRatioKey]

    @Test
    @Covers(213)
    fun aFitOrZoomAnimatesOver200MsSwitchingTheModeFirstWhenSaved() {
        controls.url = T_FOLDER_FILE
        show(clockRuns = false)
        assertEquals(VideoLayer(1.1f, 0.0f, 0.0f, ResizeMode.FIT), layer())
        pinch(2.0f)
        assertEquals("applyZoom saves at once", ResizeMode.ZOOM to 1.0f, controls.savedResizeMode to controls.savedScaleFactor)
        advance(100)
        val halfway = layer()
        assertTrue("halfway: ${halfway.scale}", halfway.scale > 1.02f && halfway.scale < 1.08f)
        assertEquals(ResizeMode.ZOOM, halfway.resizeMode)
        advance(120)
        assertEquals(VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.ZOOM), layer())
        assertFalse(zoom.animating)
    }

    @Test
    @Covers(213)
    fun aTurnSwitchesTheModeAtTheEnd() {
        show(clockRuns = false)
        pinch(1.0f, rotation = 90.0f)
        advance(100)
        val halfway = layer()
        assertTrue("halfway: ${halfway.rotation}", halfway.rotation < -10.0f && halfway.rotation > -80.0f)
        assertEquals(ResizeMode.ZOOM, halfway.resizeMode)
        advance(120)
        assertEquals(VideoLayer(1.8f, -90.0f, 0.0f, ResizeMode.FIT), layer())
    }

    @Test
    @Covers(192)
    fun theOverlayIsHiddenWhileTheZoomAnimates() {
        controls.url = T_FOLDER_FILE
        show(clockRuns = false)
        compose.onNodeWithTag(TIME_PANEL_TAG).assertExists()
        pinch(2.0f)
        compose.onNodeWithTag(TIME_PANEL_TAG).assertDoesNotExist()
        advance(100)
        compose.onNodeWithTag(TIME_PANEL_TAG).assertDoesNotExist()
        advance(120)
        compose.onNodeWithTag(TIME_PANEL_TAG).assertExists()
    }

    @Test
    fun withNoChangeTheOverlayShowsAtOnce() {
        show(clockRuns = false)
        assertFalse(zoom.animating)
        compose.onNodeWithTag(TIME_PANEL_TAG).assertExists()
    }

    @Test
    @Covers(413)
    fun aFileOpenedFromTheListShowsItsZoomAtOnceFromTheLastShows() {
        show()
        assertEquals(LAST_SHOWS, layer())
        shown = false
        compose.waitForIdle()
        controls.url = T_FOLDER_FILE
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            shown = true
            Snapshot.sendApplyNotifications()
        }
        val opened = VideoLayer(1.1f, 0.0f, 0.0f, ResizeMode.FIT)
        val layers = layersOverFrames()
        assertEquals(opened, layers.last())
        assertEquals("no frame between the two", emptyList<VideoLayer>(), layers.filter { it != opened && it != LAST_SHOWS })
        assertFalse(zoom.animating)
        compose.onNodeWithTag(TIME_PANEL_TAG).assertExists()
        advance(250)
        assertEquals(opened, layer())
    }

    @Test
    @Covers(413)
    fun theNextFileShowsItsZoomAtOnceCuttingAPinchStillAnimating() {
        show(clockRuns = false)
        pinch(0.4f)
        advance(100)
        next(TURNED_FILE, rotated = true)
        val turned = VideoLayer(1.8f, -90.0f, 0.0f, ResizeMode.FIT)
        val layers = layersOverFrames()
        assertEquals(turned, layers.last())
        assertEquals("no frame part way turned", emptyList<VideoLayer>(), layers.filter { it != turned && it.rotation != 0.0f })
        assertFalse(zoom.animating)
        compose.onNodeWithTag(TIME_PANEL_TAG).assertExists()
        advance(250)
        assertEquals("the pinch's end never shows", turned, layer())
    }

    @Test
    @Covers(413)
    fun theVideoIsCoveredFromAMoveToTheNextFileUntilItsFirstFrame() {
        controls.isRotated = true
        assertCoveredFromTheMoveUntilTheFirstFrame(
            TURNED_FILE,
            VideoLayer(1.8f, -90.0f, 0.0f, ResizeMode.FIT),
            T_FOLDER_FILE,
            VideoLayer(1.1f, 0.0f, 0.0f, ResizeMode.FIT),
        ) { controls.isRotated = false }
    }

    @Test
    @Covers(413)
    fun theVideoIsCoveredFromAMoveToANextFileAtAnotherScale() = assertCoveredFromTheMoveUntilTheFirstFrame(
        controls.url,
        LAST_SHOWS,
        TURNED_FILE,
        VideoLayer(1.5f, 0.0f, 0.0f, ResizeMode.ZOOM),
    ) {
        controls.savedResizeMode = ResizeMode.ZOOM
        controls.savedScaleFactor = 1.5f
    }

    @Test
    @Covers(413)
    fun theVideoIsCoveredFromAMoveFromFillToANextFileInFit() = assertCoveredFromTheMoveUntilTheFirstFrame(
        controls.url,
        LAST_SHOWS,
        T_FOLDER_FILE,
        VideoLayer(1.1f, 0.0f, 0.0f, ResizeMode.FIT),
    )

    @Test
    @Covers(413)
    fun theVideoIsCoveredFromAMoveFromFitToANextFileInFill() = assertCoveredFromTheMoveUntilTheFirstFrame(
        T_FOLDER_FILE,
        VideoLayer(1.1f, 0.0f, 0.0f, ResizeMode.FIT),
        TURNED_FILE,
        LAST_SHOWS,
    ) {
        controls.savedResizeMode = ResizeMode.ZOOM
        controls.savedScaleFactor = 1.0f
    }

    // the first file shown with its first frame, then a move to the next, whose zoom shows at once: covered in every
    // frame that shows the next file's zoom until its first frame, its tracks loaded meanwhile
    private fun assertCoveredFromTheMoveUntilTheFirstFrame(
        firstUrl: String,
        first: VideoLayer,
        nextUrl: String,
        next: VideoLayer,
        nextFile: () -> Unit = {},
    ) {
        assertTrue("the zoom changes", first != next)
        val player = PlaylistPlayer(listOf(firstUrl, nextUrl))
        controls.player = player
        controls.url = firstUrl
        show(clockRuns = false)
        assertEquals(first, layer())
        assertTrue("covered until the first file's first frame", covered())
        player(player::renderFirstFrame)
        frames()
        assertFalse("the first file's frame shows", covered())
        player {
            player.moveTo(1)
            controls.url = nextUrl
            nextFile()
            state.updateControls(controls)
        }
        val shown = List(3) {
            compose.mainClock.advanceTimeByFrame()
            layer() to covered()
        }
        assertEquals(next, shown.last().first)
        assertEquals("the last file's frame in the next one's zoom", emptyList<VideoLayer>(), shown.filter { !it.second && it.first != first }.map { it.first })
        player(player::loadTracks)
        frames()
        assertTrue("covered until the next file's first frame", covered())
        player(player::renderFirstFrame)
        frames()
        assertFalse("the next file's frame shows", covered())
        assertEquals(next, layer())
    }

    @Test
    @Covers(413)
    fun aNextFileWithSubtitlesButNoVideoKeepsTheLastFilesFrameCovered() {
        val player = PlaylistPlayer(listOf(TURNED_FILE, T_FOLDER_FILE))
        controls.player = player
        controls.url = TURNED_FILE
        controls.isRotated = true
        show(clockRuns = false)
        player(player::renderFirstFrame)
        frames()
        assertFalse("the first file's frame shows", covered())
        player {
            player.moveTo(1)
            controls.url = T_FOLDER_FILE
            controls.isRotated = false
            state.updateControls(controls)
        }
        frames()
        assertTrue("covered from the move", covered())
        player { player.loadTracks(video = false) }
        frames()
        assertTrue("PlayerView's shutter stays shut with no video track, subtitles or not", covered())
    }

    @Test
    @Covers(413)
    fun aFileWithSubtitlesButNoVideoFlowingIntoTheNextStaysCoveredUntilItsFirstFrame() {
        val lastUrl = controls.url
        val player = PlaylistPlayer(listOf(TURNED_FILE, T_FOLDER_FILE, lastUrl))
        controls.player = player
        controls.url = TURNED_FILE
        controls.isRotated = true
        show(clockRuns = false)
        player(player::renderFirstFrame)
        frames()
        assertFalse("the first file's frame shows", covered())
        player {
            player.moveTo(1)
            controls.url = T_FOLDER_FILE
            controls.isRotated = false
            state.updateControls(controls)
        }
        frames()
        player { player.loadTracks(video = false) }
        frames()
        assertTrue("covered with no video track", covered())
        player {
            player.flowTo(2)
            controls.url = lastUrl
            state.updateControls(controls)
        }
        val shown = List(3) {
            compose.mainClock.advanceTimeByFrame()
            covered()
        }
        assertEquals("the first file's frame in the next one's zoom", listOf(true, true, true), shown)
        player(player::renderFirstFrame)
        frames()
        assertFalse("the next file's frame shows", covered())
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

        const val TURNED_FILE = "content://test/tree/primary%3AVideos/document/primary%3AVideos%2FSample%20Clip%2002.mp4"

        // a 16:9 file outside a "t" folder opens in Fill at 1.0
        val LAST_SHOWS = VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.ZOOM)
    }
}
