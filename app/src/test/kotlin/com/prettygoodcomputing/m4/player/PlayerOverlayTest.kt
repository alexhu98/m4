package com.prettygoodcomputing.m4.player

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.prettygoodcomputing.m4.testing.Covers
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The player overlay on Robolectric at xhdpi (2 px per dp) on a 1600 x 800 px screen: the time panel, the file name and
 * the seek bar, where XorPlayerView draws them, the seek bar's drag, the 30 s hide on K4's 1 s tick, and the video in
 * Fill.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class PlayerOverlayTest {
    @get:Rule
    val compose = createComposeRule()

    private val controls = FakePlayerControls()
    private var now = 1_000_000L
    private val state = PlayerScreenState { now }
    private var screen = IntSize.Zero

    private fun show() {
        compose.setContent { PlayerScreen(controls, onFinish = {}, state = state) }
        compose.waitForIdle()
        screen = compose.onNode(isRoot()).fetchSemanticsNode().size
    }

    private fun idle(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    // a tap in the middle while playing toggles the overlay
    private fun tap() {
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { click(center) }
        idle(TAP_CONFIRM_MILLIS)
    }

    private fun drag(points: List<Offset>) {
        compose.onNode(isRoot()).performTouchInput {
            down(points.first())
            points.drop(1).forEach { moveTo(it) }
            up()
        }
        compose.waitForIdle()
    }

    private val seekBarY get() = screen.height - 35f * PX_PER_DP

    private fun node(tag: String): SemanticsNodeInteraction = compose.onNodeWithTag(tag)

    private fun bounds(tag: String) = node(tag).fetchSemanticsNode().boundsInRoot

    @Test
    @Covers(183)
    fun timePanelShowsThePositionOverTheDurationTopRight() {
        show()
        tap()
        node(TIME_PANEL_TAG).assertTextEquals("0:00\n10:00")
        assertEquals(screen.width - 4f * PX_PER_DP, bounds(TIME_PANEL_TAG).right)
        assertEquals(2f * PX_PER_DP, bounds(TIME_PANEL_TAG).top)
        controls.savedPosition = 3_723_000
        controls.savedDuration = 0
        node(TIME_PANEL_TAG).assertTextEquals("0:00\n10:00")
        idle(1_000)
        node(TIME_PANEL_TAG).assertTextEquals("1:02:03")
    }

    @Test
    @Covers(184)
    fun fileNameSitsBottomLeftCutWithAnEllipsisBeforeTheRightMargin() {
        show()
        tap()
        node(FILE_NAME_TAG).assertTextEquals("Sample Clip 01")
        assertEquals(4f * PX_PER_DP, bounds(FILE_NAME_TAG).left)
        assertEquals(screen.height - 2f * PX_PER_DP, bounds(FILE_NAME_TAG).bottom)
        assertTrue(!layout(FILE_NAME_TAG).isLineEllipsized(0))
        controls.url = "content://test/tree/primary%3AVideos/document/primary%3AVideos%2F" + "Long%20Name%20".repeat(30) + "End.mkv.streaming"
        idle(1_000)
        node(FILE_NAME_TAG).assertTextEquals("Long Name ".repeat(30) + "End.mkv")
        assertTrue(layout(FILE_NAME_TAG).isLineEllipsized(0))
        assertEquals(screen.width - 12f * PX_PER_DP, bounds(FILE_NAME_TAG).right)
    }

    private fun layout(tag: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node(tag).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    @Test
    @Covers(186)
    fun seekBarRunsAlongTheBottomWith100DpSideMargins() {
        controls.savedPosition = 300_000
        show()
        tap()
        val image = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        val y = seekBarY.toInt()
        val left = 100 * PX_PER_DP
        val right = screen.width - 100 * PX_PER_DP
        val thumb = screen.width / 2
        assertWhite(image, left + 2, y)
        assertWhite(image, right - 3, y)
        assertWhite(image, thumb - 20, y)
        assertWhite(image, thumb + 20, y)
        assertWhite(image, thumb, y - 8)
        assertBlack(image, left - 4, y)
        assertBlack(image, right + 4, y)
        assertBlack(image, thumb, y + 12)
        assertBlack(image, left + 100, y - 6)
        tap()
        node(SEEK_BAR_TAG).assertDoesNotExist()
    }

    private fun assertWhite(image: Bitmap, x: Int, y: Int) =
        assertEquals("($x, $y)", 0xFFFFFFFF.toInt(), image.getPixel(x, y))

    private fun assertBlack(image: Bitmap, x: Int, y: Int) =
        assertEquals("($x, $y)", 0xFF000000.toInt(), image.getPixel(x, y))

    @Test
    @Covers(171)
    fun draggingAlongTheSeekBarSeeksByTheSecond() {
        show()
        tap()
        val track = 1200f
        drag(listOf(Offset(200f + track / 4, seekBarY), Offset(200f + track / 3, seekBarY - 40f), Offset(screen.width - 10f, seekBarY)))
        assertEquals(listOf("seekTo 150000", "seekTo 200000", "seekTo 600000", "seekTo 600000"), controls.calls)
        node(TIME_PANEL_TAG).assertTextEquals("10:00\n10:00")
        controls.calls.clear()
        drag(listOf(Offset(150f, seekBarY), Offset(600f, seekBarY)))
        drag(listOf(Offset(600f, screen.height - 4f), Offset(700f, screen.height - 4f)))
        assertEquals("off the track and below its 25 dp", emptyList<String>(), controls.calls)
        controls.isPlaying = false
        drag(listOf(Offset(800f, seekBarY)))
        assertEquals(listOf("seekTo 300000", "seekTo 300000"), controls.calls)
        node(TIME_PANEL_TAG).assertTextEquals("0:00\n10:00")
        controls.isPlaying = true
        tap()
        controls.calls.clear()
        drag(listOf(Offset(800f, seekBarY)))
        assertEquals("not while the seek bar is hidden", emptyList<String>(), controls.calls)
        controls.savedDuration = 0
        tap()
        drag(listOf(Offset(800f, seekBarY)))
        assertEquals("not while the duration is unknown", emptyList<String>(), controls.calls)
    }

    @Test
    fun seekBarTakesADragForAsLongAsItIsDrawn() {
        show()
        tap()
        now += 30_001
        drag(listOf(Offset(800f, seekBarY)))
        assertEquals("drawn until the next tick", listOf("seekTo 300000", "seekTo 300000"), controls.calls)
    }

    @Test
    @Covers(189)
    fun overlayHidesOnItsOwn30SecondsAfterTheLastInteraction() {
        show()
        tap()
        now += 30_000
        idle(1_000)
        node(TIME_PANEL_TAG).assertExists()
        node(FILE_NAME_TAG).assertExists()
        node(SEEK_BAR_TAG).assertExists()
        now += 1
        idle(1_000)
        node(TIME_PANEL_TAG).assertDoesNotExist()
        node(FILE_NAME_TAG).assertDoesNotExist()
        node(SEEK_BAR_TAG).assertDoesNotExist()
        tap()
        now += 20_000
        drag(listOf(Offset(800f, seekBarY)))
        now += 25_000
        idle(1_000)
        node(TIME_PANEL_TAG).assertExists()
    }

    @Test
    @Covers(206)
    fun videoFillsTheScreenCuttingOffItsEdges() {
        controls.player = VideoSizePlayer(1920, 1080)
        show()
        assertEquals(IntSize(1600, 900), node(VIDEO_TAG).fetchSemanticsNode().size)
    }

    @Test
    fun aNarrowerVideoAlsoFillsTheWidth() {
        controls.player = VideoSizePlayer(640, 480)
        show()
        assertEquals(IntSize(1600, 1200), node(VIDEO_TAG).fetchSemanticsNode().size)
    }

    @Test
    fun nothingShowsWithoutAPlayingFile() {
        controls.url = ""
        show()
        tap()
        node(TIME_PANEL_TAG).assertDoesNotExist()
        node(FILE_NAME_TAG).assertDoesNotExist()
        node(SEEK_BAR_TAG).assertDoesNotExist()
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private class VideoSizePlayer(width: Int, height: Int) : SimpleBasePlayer(Looper.getMainLooper()) {
        private val state = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().add(Player.COMMAND_SET_VIDEO_SURFACE).build())
            .setVideoSize(VideoSize(width, height))
            .build()

        override fun getState() = state

        override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> = Futures.immediateVoidFuture()

        override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> = Futures.immediateVoidFuture()
    }

    private companion object {
        const val PX_PER_DP = 2
        const val TAP_CONFIRM_MILLIS = 1_000L
    }
}
