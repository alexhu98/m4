package com.prettygoodcomputing.m4.player

import android.graphics.Bitmap
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import com.prettygoodcomputing.m4.core.player.ResizeMode
import com.prettygoodcomputing.m4.core.player.ScreenSize
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The player's insets on Robolectric at the S26's 2340 x 1080 px and 3 px per dp (PlayerFragment.kt:860-922,
 * XorPlayerView.kt:474, 588, 628): the display K4 reads is passed in, as Robolectric has no cutout or bars. On the
 * S26 K4's display metrics leave out its 111 px cutout, 2229 px wide, a full wide screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
class ScreenInsetsTest {
    @get:Rule
    val compose = createComposeRule()

    private val controls = FakePlayerControls().apply { player = VideoSizePlayer(1920, 1080) }
    private val zoom = VideoZoomState()
    private var display by mutableStateOf(S26)

    private fun show() {
        compose.setContent {
            val state = remember { PlayerScreenState({ "85% 3:42" }) { 1_000_000L }.apply { showOverlay() } }
            PlayerScreen(controls, onFinish = {}, state = state, zoom = zoom, display = display)
        }
        compose.waitForIdle()
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun layer() = compose.onNodeWithTag(VIDEO_LAYER_TAG).fetchSemanticsNode().config[VideoLayerKey]

    private fun press(x: Float, y: Float) {
        compose.onNode(isRoot()).performTouchInput {
            down(Offset(x, y))
            up()
        }
        compose.waitForIdle()
    }

    private fun pressPanel(x: Float, y: Float) {
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput {
            down(Offset(x, y))
            up()
        }
        compose.waitForIdle()
    }

    @Test
    @Covers(195)
    fun onAFullWideScreenTheTextAndSeekBarMoveInByTheCutout() {
        show()
        val side = 4 * PX_PER_DP + CUTOUT
        assertEquals(side.toFloat(), bounds(INFO_BAR_TAG).left)
        assertEquals((WIDTH - side).toFloat(), bounds(TIME_PANEL_TAG).right)
        assertEquals(side.toFloat(), bounds(FILE_NAME_TAG).left)
        assertEquals((WIDTH - side).toFloat(), bounds(CLOCK_TAG).right)

        val y = HEIGHT - 35 * PX_PER_DP
        val left = 100 * PX_PER_DP + CUTOUT
        val image = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        assertNotWhite(image, left - 6, y)
        assertWhite(image, left + 2, y)
        assertWhite(image, WIDTH - left - 3, y)
        assertNotWhite(image, WIDTH - left + 6, y)

        press((left - 10).toFloat(), y.toFloat())
        assertEquals("outside the track", emptyList<String>(), controls.calls)
        press((WIDTH / 2).toFloat(), y.toFloat())
        assertEquals("on the press and on the lift", listOf("seekTo 300000", "seekTo 300000"), controls.calls)
    }

    @Test
    @Covers(216)
    fun onAWideScreenThePlayerIsPadded120PxAwayFromTheNavigationBar() {
        display = PlayerDisplay(WIDE, rotation = Surface.ROTATION_90)
        show()
        assertEquals(Rect(120f, 0f, WIDTH.toFloat(), (HEIGHT - 50 * PX_PER_DP).toFloat()), bounds(GESTURE_PANEL_TAG))
        assertEquals(120f, bounds(VIDEO_LAYER_TAG).left)
        assertEquals("no cutout padding", (120 + 4 * PX_PER_DP).toFloat(), bounds(INFO_BAR_TAG).left)

        display = PlayerDisplay(WIDE, rotation = Surface.ROTATION_270)
        compose.waitForIdle()
        assertEquals(Rect(0f, 0f, (WIDTH - 120).toFloat(), (HEIGHT - 50 * PX_PER_DP).toFloat()), bounds(GESTURE_PANEL_TAG))
        assertEquals((WIDTH - 120).toFloat(), bounds(VIDEO_LAYER_TAG).right)
        assertEquals((WIDTH - 120 - 4 * PX_PER_DP).toFloat(), bounds(TIME_PANEL_TAG).right)

        display = PlayerDisplay(WIDE, inMultiWindowMode = true, rotation = Surface.ROTATION_270)
        compose.waitForIdle()
        assertEquals("not in multi-window mode", WIDTH.toFloat(), bounds(GESTURE_PANEL_TAG).right)
    }

    @Test
    @Covers(215)
    fun inSplitScreenTheVideoIsFittedWithNoPadding() {
        display = PlayerDisplay(WIDE, rotation = Surface.ROTATION_90)
        show()
        assertEquals(ResizeMode.ZOOM, layer().resizeMode)
        assertEquals(120f, bounds(GESTURE_PANEL_TAG).left)

        display = PlayerDisplay(SPLIT, inMultiWindowMode = true)
        compose.waitForIdle()
        assertEquals(ResizeMode.FIT, layer().resizeMode)
        assertEquals(Rect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat()), bounds(VIDEO_LAYER_TAG))
        assertEquals(0f, bounds(GESTURE_PANEL_TAG).left)
        assertEquals("not saved", -1, controls.savedResizeMode)
    }

    @Test
    @Covers(215)
    fun splitScreenKeepsTheCutoutPaddingItHad() {
        show()
        display = PlayerDisplay(SPLIT, inMultiWindowMode = true)
        compose.waitForIdle()
        assertEquals((4 * PX_PER_DP + CUTOUT).toFloat(), bounds(INFO_BAR_TAG).left)
    }

    @Test
    @Covers(217)
    fun theEdgesAreTwiceTheCutoutWhenThatIsWiderThan30Dp() {
        show()
        pressPanel(2f * CUTOUT - 1, 300f)
        assertEquals("the left strip", emptyList<String>(), controls.calls)
        pressPanel(2f * CUTOUT + 1, 300f)
        assertEquals("the top seek column", listOf("seekForward"), controls.calls)
        controls.calls.clear()
        pressPanel(WIDTH - 2f * CUTOUT + 1, 300f)
        assertEquals("the right strip", emptyList<String>(), controls.calls)

        display = PlayerDisplay(ScreenSize(2229, 1080, 40))
        compose.waitForIdle()
        pressPanel(30f * PX_PER_DP - 1, 300f)
        assertEquals("30 dp is wider than twice a 40 px cutout", emptyList<String>(), controls.calls)
        pressPanel(30f * PX_PER_DP + 1, 300f)
        assertEquals(listOf("seekForward"), controls.calls)
    }

    private fun assertWhite(image: Bitmap, x: Int, y: Int) =
        assertEquals("($x, $y)", 0xFFFFFFFF.toInt(), image.getPixel(x, y))

    private fun assertNotWhite(image: Bitmap, x: Int, y: Int) {
        assertTrue(x in 0 until image.width)
        assertNotEquals("($x, $y)", 0xFFFFFFFF.toInt(), image.getPixel(x, y))
    }

    private companion object {
        const val PX_PER_DP = 3
        const val WIDTH = 2340
        const val HEIGHT = 1080
        const val CUTOUT = 111
        val S26 = PlayerDisplay(ScreenSize(2229, 1080, CUTOUT))
        val WIDE = ScreenSize(2160, 1080)
        val SPLIT = ScreenSize(1080, 1000, CUTOUT)
    }
}
