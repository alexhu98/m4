package com.prettygoodcomputing.m4.player

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.IntSize
import com.prettygoodcomputing.m4.testing.Covers
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The player screen's gestures on Robolectric at xhdpi (2 px per dp), through Android's GestureDetector as in K4: what
 * each tap and swipe on the video asks of the player, and when the overlay shows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class PlayerScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private class FakeControls : PlayerControls {
        val calls = mutableListOf<String>()
        override var isPlaying = true
        override var savedDuration = 600_000L

        override fun pauseOrResume() {
            calls += "pauseOrResume"
        }

        override fun stop() {
            calls += "stop"
        }

        override fun jump(distance: Float, velocity: Float) {
            calls += "jump ${distance.toInt()} ${if (velocity > 0) "right" else "left"}"
        }

        override fun playPrevious(markFinished: Boolean) {
            calls += "playPrevious markFinished=$markFinished"
        }

        override fun playNext(markFinished: Boolean) {
            calls += "playNext markFinished=$markFinished"
        }
    }

    private val controls = FakeControls()
    private var now = 1_000_000L
    private val state = PlayerScreenState { now }
    private val finishes = mutableListOf<Boolean>()
    private var panel = IntSize.Zero
    private var shown by mutableStateOf(true)

    @Before
    fun show() {
        compose.setContent {
            if (shown) PlayerScreen(controls, onFinish = { finishes += it }, state = state)
        }
        compose.waitForIdle()
        panel = compose.onNodeWithTag(GESTURE_PANEL_TAG).fetchSemanticsNode().size
    }

    private fun idle(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    private fun center() = Offset(panel.width / 2f, panel.height / 2f)

    private fun tap(at: Offset = center()) {
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { click(at) }
        idle(TAP_CONFIRM_MILLIS)
    }

    // the looper must run while the finger rests, for GestureDetector's long-press message
    private fun longPress(at: Offset) {
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { down(at) }
        idle(TAP_CONFIRM_MILLIS)
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { up() }
        idle(TAP_CONFIRM_MILLIS)
    }

    private fun swipe(from: Offset, to: Offset, millis: Long = 100) {
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { swipe(from, to, millis) }
        idle(TAP_CONFIRM_MILLIS)
    }

    private fun swipeBy(dxDp: Float, dyDp: Float, millis: Long = 100, from: Offset = center()) =
        swipe(from, from + Offset(dxDp * PX_PER_DP, dyDp * PX_PER_DP), millis)

    @Test
    @Covers(141)
    fun gesturesStopFiftyDpAboveTheBottomForTheSeekBar() {
        val screen = onRoot().fetchSemanticsNode().size
        assertEquals(screen.height - 50 * PX_PER_DP, panel.height)
        controls.isPlaying = false
        onRoot().performTouchInput { click(Offset(screen.width / 2f, screen.height - 20f * PX_PER_DP)) }
        idle(TAP_CONFIRM_MILLIS)
        onRoot().performTouchInput {
            swipe(Offset(100f, screen.height - 10f * PX_PER_DP), Offset(700f, screen.height - 10f * PX_PER_DP), 100)
        }
        idle(TAP_CONFIRM_MILLIS)
        assertEquals(emptyList<String>(), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
        assertFalse(state.overlayShown)
    }

    @Test
    @Covers(148)
    fun tapInTheMiddleHalfWhilePlayingShowsThenHidesTheOverlay() {
        tap()
        assertTrue(state.overlayShown)
        now += 5_000
        tap()
        assertFalse(state.overlayShown)
        tap(Offset(panel.width / 8f, panel.height / 2f))
        tap(Offset(panel.width * 7 / 8f, panel.height / 2f))
        assertFalse(state.overlayShown)
        assertEquals(emptyList<String>(), controls.calls)
    }

    @Test
    @Covers(149)
    fun tapInTheMiddleHalfWhilePausedStopsAndClosesToTheList() {
        controls.isPlaying = false
        tap(Offset(panel.width / 8f, panel.height / 2f))
        assertEquals(emptyList<Boolean>(), finishes)
        tap()
        assertEquals(listOf("stop"), controls.calls)
        assertEquals(listOf(false), finishes)
    }

    @Test
    fun aTapStillWaitingToBeConfirmedWhenTheScreenGoesDoesNothing() {
        controls.isPlaying = false
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { click(center()) }
        assertEquals(emptyList<Boolean>(), finishes)
        shown = false
        compose.waitForIdle()
        idle(TAP_CONFIRM_MILLIS)
        assertEquals(emptyList<String>(), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(150)
    fun doubleTapInTheMiddleHalfPausesOrResumes() {
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { doubleClick(center()) }
        idle(TAP_CONFIRM_MILLIS)
        assertEquals(listOf("pauseOrResume"), controls.calls)
        assertFalse("a double tap is no single tap", state.overlayShown)
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { doubleClick(Offset(panel.width / 8f, panel.height / 2f)) }
        idle(TAP_CONFIRM_MILLIS)
        assertEquals(listOf("pauseOrResume"), controls.calls)
    }

    @Test
    @Covers(151)
    fun longPressInTheMiddleHalfStopsAndClosesToTheList() {
        longPress(Offset(panel.width / 8f, panel.height / 2f))
        assertEquals(emptyList<Boolean>(), finishes)
        longPress(center())
        assertEquals(listOf("stop"), controls.calls)
        assertEquals(listOf(false), finishes)
    }

    @Test
    @Covers(155)
    fun horizontalSwipeJumpsByItsDistanceInPx() {
        swipeBy(150f, 0f)
        swipeBy(-100f, 10f, from = Offset(panel.width / 8f, panel.height / 4f))
        assertEquals(listOf("jump 300 right", "jump -200 left"), controls.calls)
    }

    @Test
    @Covers(156)
    fun diagonalSwipeUpPlaysThePreviousFileAndMarksFinishedWhenDriftingLeft() {
        swipeBy(70f, -100f)
        swipeBy(-70f, -100f)
        swipeBy(60f, -100f)
        assertEquals(
            listOf("playPrevious markFinished=false", "playPrevious markFinished=true", "stop"),
            controls.calls,
        )
        assertEquals("64 dp or less sideways is a plain swipe up, which exits", listOf(true), finishes)
    }

    @Test
    @Covers(157)
    fun diagonalSwipeDownPlaysTheNextFileAndMarksFinishedWhenDriftingLeft() {
        swipeBy(70f, 100f, from = Offset(panel.width / 2f, panel.height / 4f))
        swipeBy(-70f, 100f, from = Offset(panel.width / 2f, panel.height / 4f))
        assertEquals(listOf("playNext markFinished=false", "playNext markFinished=true"), controls.calls)
    }

    @Test
    @Covers(161)
    fun swipeDownStopsAndExitsM4() {
        swipeBy(0f, 100f, from = Offset(panel.width / 2f, panel.height / 4f))
        assertEquals(listOf("stop"), controls.calls)
        assertEquals(listOf(true), finishes)
    }

    @Test
    fun swipeUpStopsAndExitsM4UntilPhase4() {
        swipeBy(0f, -100f, from = Offset(panel.width / 2f, panel.height * 3 / 4f))
        assertEquals(listOf("stop"), controls.calls)
        assertEquals(listOf(true), finishes)
    }

    @Test
    @Covers(163)
    fun swipeNeedsMoreThan48DpAndMoreThan1000PxPerSecond() {
        swipeBy(40f, 0f, millis = 50)
        assertEquals("80 px is under 48 dp", emptyList<String>(), controls.calls)
        swipeBy(150f, 0f, millis = 600)
        assertEquals("300 px in 600 ms is under 1000 px/s", emptyList<String>(), controls.calls)
        swipeBy(60f, 0f, millis = 50)
        assertEquals(listOf("jump 120 right"), controls.calls)
    }

    @Test
    @Covers(164)
    fun swipesDoNothingWhileTheDurationIsUnknown() {
        controls.savedDuration = 0
        swipeBy(150f, 0f)
        swipeBy(70f, 100f, from = Offset(panel.width / 2f, panel.height / 4f))
        swipeBy(0f, 100f, from = Offset(panel.width / 2f, panel.height / 4f))
        assertEquals(emptyList<String>(), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(166)
    fun everySwipeShowsTheOverlay() {
        controls.savedDuration = 0
        swipeBy(150f, 0f)
        assertTrue("a swipe that did nothing still shows it", state.overlayShown)
        tap()
        assertFalse(state.overlayShown)
        controls.savedDuration = 600_000L
        swipeBy(150f, 0f)
        assertTrue("a jump shows it", state.overlayShown)
        now += 31_000
        assertFalse("the overlay's 30 s ran out", state.overlayShown)
        swipeBy(40f, 0f, millis = 50)
        assertTrue("a fling too short to jump still shows it", state.overlayShown)
    }

    private fun onRoot() = compose.onNode(isRoot())

    private companion object {
        const val PX_PER_DP = 2
        const val TAP_CONFIRM_MILLIS = 1_000L
    }
}
