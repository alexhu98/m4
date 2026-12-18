package com.prettygoodcomputing.m4.player

import android.content.pm.ActivityInfo
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.prettygoodcomputing.m4.core.player.ResizeMode
import com.prettygoodcomputing.m4.testing.Covers
import java.time.Duration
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
 * Two fingers on the player on Robolectric at xhdpi on a 1600 x 800 px screen (PlayerFragment.kt:1068-1112,
 * 1440-1442, 1553-1571): a pinch steps the fit at its second finger's lift through Android's ScaleGestureDetector, a
 * twist turns the video through K4's RotateGestureDetector, and a swipe within 1.5 s of a pinch does nothing. The
 * pinch and twist fingers stay in the middle half, where a finger down does nothing, and over 340 px apart, the scale
 * detector's least span at 27 mm; one case puts a finger in the left edge, within the rotate detector's edge slop, and
 * two a finger on the seek bar's strip, the 50 dp below the panel's 700 px, which the panel doesn't count as its own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class PinchAndTwistTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val controls = FakePlayerControls().apply { player = VideoSizePlayer(1920, 1080) }
    private var now = 1_000_000L
    private val state = PlayerScreenState { now }
    private val zoom = VideoZoomState()
    private val finishes = mutableListOf<Boolean>()

    private fun show() {
        compose.setContent { PlayerScreen(controls, onFinish = { finishes += it }, state = state, zoom = zoom) }
        compose.waitForIdle()
    }

    private fun layer() = compose.onNodeWithTag(VIDEO_LAYER_TAG).fetchSemanticsNode().config[VideoLayerKey]

    private fun saved() = controls.savedResizeMode to controls.savedScaleFactor

    private fun panel(block: TouchInjectionScope.() -> Unit) {
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput(block)
        compose.waitForIdle()
    }

    // two fingers from one pair of points to another in steps, then held still and lifted, the second finger first
    private fun twoFingers(from: Pair<Offset, Offset>, to: Pair<Offset, Offset>) = panel {
        down(0, from.first)
        down(1, from.second)
        for (step in 1..STEPS) {
            val fraction = step.toFloat() / STEPS
            updatePointerTo(0, lerp(from.first, to.first, fraction))
            updatePointerTo(1, lerp(from.second, to.second, fraction))
            move()
        }
        advanceEventTime(HOLD_MILLIS)
        move()
        up(1)
        advanceEventTime(HOLD_MILLIS)
        up(0)
    }

    private fun lerp(a: Offset, b: Offset, fraction: Float) = a + (b - a) * fraction

    private fun pinchIn() = twoFingers(WIDE, NARROW)

    private fun pinchOut() = twoFingers(NARROW, WIDE)

    // a quarter turn about the middle, the fingers as far apart at its end as at its start, so the pinch it also makes
    // stays between 0.5x and 1.8x and zooms nothing, though it starts the 1.5 s after a pinch
    private fun twist() = twoFingers(
        Offset(500f, 350f) to Offset(1100f, 350f),
        Offset(800f, 50f) to Offset(800f, 650f),
    )

    private fun swipeRight() = panel { swipe(Offset(500f, 350f), Offset(1100f, 350f), 100) }

    @Test
    @Covers(167)
    fun pinchingInStepsFillToTheZoomedFitThenToExactFitAndSavesEach() {
        show()
        assertEquals(VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.ZOOM), layer())
        pinchIn()
        assertEquals(VideoLayer(1.1f, 0.0f, 0.0f, ResizeMode.FIT), layer())
        assertEquals(ResizeMode.FIT to 1.1f, saved())
        pinchIn()
        assertEquals(VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.FIT), layer())
        assertEquals(ResizeMode.FIT to 1.0f, saved())
        pinchIn()
        assertEquals("exact fit stays", VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.FIT), layer())
        assertEquals(emptyList<String>(), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(168)
    fun pinchingOutStepsExactFitToTheZoomedFitThenToFillAndSavesEach() {
        controls.saveZoom(ResizeMode.FIT, 1.0f)
        show()
        assertEquals(VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.FIT), layer())
        pinchOut()
        assertEquals(VideoLayer(1.1f, 0.0f, 0.0f, ResizeMode.FIT), layer())
        assertEquals(ResizeMode.FIT to 1.1f, saved())
        pinchOut()
        assertEquals(VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.ZOOM), layer())
        assertEquals(ResizeMode.ZOOM to 1.0f, saved())
        pinchOut()
        assertEquals("Fill stays", VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.ZOOM), layer())
        assertEquals(emptyList<String>(), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(169)
    fun aTwistTurnsTheVideoAndItsRecordAndASecondTurnsThemBack() {
        show()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, compose.activity.requestedOrientation)
        twist()
        assertTrue(controls.isRotated)
        assertEquals("turned -90 degrees at 1.8, the screen not wide", VideoLayer(1.8f, -90.0f, 0.0f, ResizeMode.FIT), layer())
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, compose.activity.requestedOrientation)
        assertEquals("a turn isn't saved as a zoom", -1 to 0.0f, saved())
        twist()
        assertFalse(controls.isRotated)
        assertEquals(VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.ZOOM), layer())
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, compose.activity.requestedOrientation)
        assertEquals(emptyList<String>(), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    fun aTwistSetsTheSeekBarAsAShowWouldWithoutMovingTheOverlays30S() {
        show()
        state.showOverlay(withSeekBar = false)
        now += 20_000
        twist()
        compose.onNodeWithTag(SEEK_BAR_TAG).assertExists()
        now += 11_000
        assertFalse(state.overlayShown)
    }

    @Test
    @Covers(165)
    fun aSwipeWithin1Point5SOfAPinchIsIgnored() {
        show()
        pinchIn()
        assertEquals("the pinch's own lift isn't a swipe", emptyList<String>(), controls.calls)
        now += 1_400
        swipeRight()
        assertEquals(emptyList<String>(), controls.calls)
        assertFalse("nor shows the overlay", state.overlayShown)
        now += 100
        swipeRight()
        assertEquals(listOf("jump 600 right"), controls.calls)
        assertTrue(state.overlayShown)
    }

    // the remote's pinch, which MainActivity's remote commands pass to the screen's state
    private fun remotePinch(scaleFactor: Float, rotation: Float) {
        compose.runOnIdle { state.pinch(scaleFactor, rotation) }
        compose.waitForIdle()
    }

    @Test
    @Covers(333)
    fun theRemotesPinchFitsUnderHalfAndZoomsOver1Point8AsTwoFingersDo() {
        show()
        remotePinch(0.4f, 0f)
        assertEquals(VideoLayer(1.1f, 0.0f, 0.0f, ResizeMode.FIT), layer())
        assertEquals(ResizeMode.FIT to 1.1f, saved())
        remotePinch(0.4f, 0f)
        assertEquals(VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.FIT), layer())
        remotePinch(1.0f, 0f)
        assertEquals("between 0.5x and 1.8x nothing", VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.FIT), layer())
        remotePinch(2.0f, 0f)
        assertEquals(VideoLayer(1.1f, 0.0f, 0.0f, ResizeMode.FIT), layer())
        remotePinch(2.0f, 0f)
        assertEquals(VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.ZOOM), layer())
        assertEquals(ResizeMode.ZOOM to 1.0f, saved())
        assertEquals(emptyList<String>(), controls.calls)
    }

    @Test
    @Covers(333)
    fun theRemotesTwistPast45DegreesTurnsTheVideoWhateverItsSpread() {
        show()
        remotePinch(1.0f, 30f)
        remotePinch(1.0f, 350f)
        assertFalse("45 degrees or less either way turns nothing", controls.isRotated)
        assertEquals(VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.ZOOM), layer())

        remotePinch(0.4f, 90f)
        assertTrue(controls.isRotated)
        assertEquals("turned, not fitted", VideoLayer(1.8f, -90.0f, 0.0f, ResizeMode.FIT), layer())
        assertEquals("a turn isn't saved as a zoom", -1 to 0.0f, saved())
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, compose.activity.requestedOrientation)
        remotePinch(2.0f, -300f)
        assertFalse(controls.isRotated)
        assertEquals(VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.ZOOM), layer())
    }

    @Test
    @Covers(333)
    fun aSwipeRightAfterTheRemotesPinchStillJumps() {
        show()
        remotePinch(0.4f, 0f)
        swipeRight()
        assertEquals(listOf("jump 600 right"), controls.calls)
    }

    @Test
    fun theRemotesPinchDoesNothingOnceTheScreenIsGone() {
        var shown by mutableStateOf(true)
        compose.setContent { if (shown) PlayerScreen(controls, onFinish = { finishes += it }, state = state, zoom = zoom) }
        compose.waitForIdle()
        shown = false
        compose.waitForIdle()
        remotePinch(0.4f, 90f)
        assertFalse(controls.isRotated)
        assertEquals(-1 to 0.0f, saved())
    }

    @Test
    fun oneFingerLeftAfterATwoFingerTouchAtTheScreensEdgeMovesAndSwipesAsUsual() {
        show()
        panel {
            down(0, Offset(5f, 350f))
            down(1, Offset(800f, 350f))
            up(0)
            moveBy(1, Offset(10f, 0f))
            advanceEventTime(HOLD_MILLIS)
            move()
            up(1)
        }
        assertEquals(emptyList<String>(), controls.calls)
        swipeRight()
        assertEquals(listOf("jump 600 right"), controls.calls)
    }

    @Test
    fun aFingerOnTheSeekBarsStripTakesNoPartInAPinch() {
        show()
        twoFingers(Offset(1180f, 780f) to Offset(420f, 80f), Offset(1180f, 780f) to Offset(900f, 480f))
        assertEquals(VideoLayer(1.0f, 0.0f, 0.0f, ResizeMode.ZOOM), layer())
        assertEquals(-1 to 0.0f, saved())
    }

    @Test
    fun aTapOnThePanelCountsWhileAFingerRestsOnTheSeekBarsStrip() {
        show()
        panel {
            down(0, Offset(800f, 760f))
            down(1, Offset(800f, 350f))
            up(1)
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
        panel { up(0) }
        assertTrue(state.overlayShown)
    }

    private companion object {
        const val STEPS = 10
        const val HOLD_MILLIS = 200L

        // about 930 px and 390 px apart about the middle
        val WIDE = Offset(420f, 80f) to Offset(1180f, 620f)
        val NARROW = Offset(640f, 240f) to Offset(960f, 460f)
    }
}
