package com.prettygoodcomputing.m4.player

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong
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

    private val controls = FakePlayerControls()
    private val volume = FakePlayerVolume(controls.calls)
    private val brightness = ScreenBrightness { controls.calls += if (it) "brighter" else "dimmer" }
    private var now = 1_000_000L
    private val state = PlayerScreenState { now }
    private val finishes = mutableListOf<Boolean>()
    private var pushes = 0
    private var quietMode = false
    private var panel = IntSize.Zero
    private var shown by mutableStateOf(true)
    private val settings = FolderSettings(SharedPreferencesStores(ApplicationProvider.getApplicationContext<Context>()))
    private var effectsSupported by mutableStateOf(true)

    @Before
    fun show() {
        compose.setContent {
            if (shown) {
                PlayerScreen(
                    controls,
                    onFinish = { finishes += it },
                    onExitOrBlankScreen = { controls.calls += "exit or blank screen" },
                    onPushToBackground = { pushes++ },
                    state = state,
                    volume = volume,
                    brightness = brightness,
                    quietMode = { quietMode },
                    effects = remember(effectsSupported) { PlayerEffects(settings, effectsSupported) },
                )
            }
        }
        compose.waitForIdle()
        panel = compose.onNodeWithTag(GESTURE_PANEL_TAG).fetchSemanticsNode().size
    }

    private fun idle(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    private fun center() = Offset(panel.width / 2f, panel.height / 2f)

    // outside the middle half and the columns: 175 dp from the left, 625 dp from the right
    private fun leftOfCentre(y: Float = panel.height / 2f) = Offset(175f * PX_PER_DP, y)
    private fun rightOfCentre(y: Float = panel.height / 2f) = Offset(625f * PX_PER_DP, y)

    // the 120 dp columns beside the 30 dp strips, split at half the screen's 400 dp
    private val topLeftColumn = Offset(100f * PX_PER_DP, 100f * PX_PER_DP)
    private val bottomLeftColumn = Offset(100f * PX_PER_DP, 300f * PX_PER_DP)
    private val topRightColumn = Offset(700f * PX_PER_DP, 100f * PX_PER_DP)
    private val bottomRightColumn = Offset(700f * PX_PER_DP, 300f * PX_PER_DP)

    // a turned video's big button: the 80 dp left of the right column
    private val bigButton = Offset(610f * PX_PER_DP, 200f * PX_PER_DP)

    // only a test's first touch may be split from its lift: idle() moves the looper's clock ahead of the touches',
    // so a later finger down's long press is already due when it lands
    private fun down(at: Offset) = compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { down(at) }

    private fun up() {
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { up() }
        idle(TAP_CONFIRM_MILLIS)
    }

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

    // Robolectric's VelocityTracker keeps an earlier test's later touches, which skew a swipe's speed, so a test that
    // reads the speed moves its touches after every earlier test's
    private fun touchAfterEarlierTests() = compose.mainClock.advanceTimeBy(laterTouches.addAndGet(LATER_TOUCHES_STEP))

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
        tap(leftOfCentre())
        tap(rightOfCentre())
        assertFalse(state.overlayShown)
        assertEquals(emptyList<String>(), controls.calls)
    }

    @Test
    @Covers(149)
    fun tapInTheMiddleHalfWhilePausedStopsAndClosesToTheList() {
        controls.isPlaying = false
        tap(leftOfCentre())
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
        assertTrue("pausing or resuming shows the overlay", state.overlayShown)
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { doubleClick(center()) }
        idle(TAP_CONFIRM_MILLIS)
        assertEquals(listOf("pauseOrResume", "pauseOrResume"), controls.calls)
        assertTrue("a double tap is no single tap, which would hide it", state.overlayShown)
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { doubleClick(leftOfCentre()) }
        idle(TAP_CONFIRM_MILLIS)
        assertEquals(listOf("pauseOrResume", "pauseOrResume"), controls.calls)
    }

    @Test
    @Covers(151)
    fun longPressInTheMiddleHalfStopsAndClosesToTheList() {
        longPress(leftOfCentre())
        assertEquals(emptyList<Boolean>(), finishes)
        longPress(center())
        assertEquals(listOf("stop"), controls.calls)
        assertEquals(listOf(false), finishes)
    }

    @Test
    @Covers(155)
    fun horizontalSwipeJumpsByItsDistanceInPx() {
        swipeBy(150f, 0f)
        swipeBy(-100f, 10f, from = leftOfCentre(panel.height / 4f))
        assertEquals(listOf("jump 300 right", "jump -200 left"), controls.calls)
    }

    @Test
    @Covers(156)
    fun diagonalSwipeUpPlaysThePreviousFileAndMarksFinishedWhenDriftingLeft() {
        swipeBy(70f, -100f)
        swipeBy(-70f, -100f)
        swipeBy(60f, -100f)
        assertEquals(listOf("playPrevious markFinished=false", "playPrevious markFinished=true"), controls.calls)
        assertEquals("64 dp or less sideways is a plain swipe up, which pushes", 1, pushes)
    }

    @Test
    @Covers(157)
    fun diagonalSwipeDownPlaysTheNextFileAndMarksFinishedWhenDriftingLeft() {
        swipeBy(70f, 100f, from = Offset(panel.width / 2f, panel.height / 4f))
        swipeBy(-70f, 100f, from = Offset(panel.width / 2f, panel.height / 4f))
        assertEquals(listOf("playNext markFinished=false", "playNext markFinished=true"), controls.calls)
    }

    // MainActivity turns the exit into the blank screen in quiet mode (PlayerBlankTest)
    @Test
    @Covers(161)
    fun swipeDownStopsAndExitsM4OrBlanksTheScreenOnlyOnce() {
        touchAfterEarlierTests()
        swipeBy(0f, 100f, from = Offset(panel.width / 2f, panel.height / 4f))
        assertEquals(listOf("stop", "exit or blank screen"), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)

        quietMode = true
        swipeBy(0f, 100f, from = Offset(panel.width / 2f, panel.height / 4f))
        assertEquals("the player has gone", listOf("stop", "exit or blank screen"), controls.calls)
    }

    @Test
    @Covers(160)
    fun swipeUpPushesToTheBackgroundWithoutStoppingAndOnlyOnce() {
        touchAfterEarlierTests()
        swipeBy(0f, -100f, from = Offset(panel.width / 2f, panel.height * 3 / 4f))
        assertEquals(1, pushes)
        assertEquals("the service takes the playing file", emptyList<String>(), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)

        swipeBy(0f, -100f, from = Offset(panel.width / 2f, panel.height * 3 / 4f))
        swipeBy(0f, 100f, from = Offset(panel.width / 2f, panel.height / 4f))
        assertEquals("the player has gone", 1, pushes)
        assertEquals(emptyList<String>(), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(160)
    fun swipeUpAtVolume0StopsAndExitsM4() {
        touchAfterEarlierTests()
        volume.volume = 0
        swipeBy(0f, -100f, from = Offset(panel.width / 2f, panel.height * 3 / 4f))
        assertEquals(0, pushes)
        assertEquals(listOf("stop"), controls.calls)
        assertEquals(listOf(true), finishes)
    }

    @Test
    @Covers(160, 179)
    fun swipeUpInQuietModeStopsAndExitsM4() {
        touchAfterEarlierTests()
        quietMode = true
        swipeBy(0f, -100f, from = Offset(panel.width / 2f, panel.height * 3 / 4f))
        assertEquals(0, pushes)
        assertEquals(listOf("stop"), controls.calls)
        assertEquals(listOf(true), finishes)
    }

    // PlayerFragment.onFling's `interactive = true`, before what the swipe asks for (the engine's side: GestureCommandsTest)
    @Test
    @Covers(281)
    fun everySwipeCountsAsATouchBeforeWhatItAsksForAndATapDoesnt() {
        touchAfterEarlierTests()
        tap(leftOfCentre())
        assertEquals(emptyList<Int>(), controls.touches)

        swipeBy(150f, 0f)
        assertEquals(listOf("jump 300 right"), controls.calls)
        assertEquals("before the jump", listOf(0), controls.touches)

        swipeBy(0f, 100f, from = Offset(10f * PX_PER_DP, panel.height / 4f))
        assertEquals("the left strip's swipe does nothing else", listOf("jump 300 right"), controls.calls)
        assertEquals(listOf(0, 1), controls.touches)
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

    @Test
    @Covers(148)
    fun tapInTheMiddleHalfStopsARepeatFirst() {
        controls.seekRepeat = SeekRepeatState(repeat = true, forward = true)
        tap()
        assertEquals(listOf("cancelSeekRepeat"), controls.calls)
        assertFalse("not drawn while the repeat still runs", state.content(controls, "Paused").seekBarShown)
        controls.seekRepeat = SeekRepeatState()
        assertTrue("stopping a repeat shows the overlay with its seek bar", state.content(controls, "Paused").seekBarShown)
        controls.seekRepeat = SeekRepeatState(repeat = true, forward = true)
        controls.isPlaying = false
        tap()
        assertEquals("a paused player's repeat is stopped before it closes", listOf("cancelSeekRepeat", "cancelSeekRepeat"), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(142)
    fun aFingerDownOnATopColumnSeeksForwardAtOnce() {
        down(topLeftColumn)
        assertEquals("before the finger lifts", listOf("seekForward"), controls.calls)
        assertTrue(state.overlayShown)
        assertFalse("a seek shows the overlay without its seek bar", state.content(controls, "Paused").seekBarShown)
        up()
        tap(topRightColumn)
        assertEquals(listOf("seekForward", "seekForward"), controls.calls)
        controls.isPlaying = false
        tap(topLeftColumn)
        assertEquals("a paused player seeks too, and stays open", listOf("seekForward", "seekForward", "seekForward"), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(143)
    fun aFingerDownOnABottomColumnSeeksBackwardAtOnce() {
        down(bottomLeftColumn)
        assertEquals(listOf("seekBackward"), controls.calls)
        assertFalse(state.content(controls, "Paused").seekBarShown)
        up()
        tap(bottomRightColumn)
        assertEquals(listOf("seekBackward", "seekBackward"), controls.calls)
    }

    @Test
    fun aColumnDoesntSeekWhileForwardSeeksAreCounted() {
        controls.seekRepeat = SeekRepeatState(forward = true)
        tap(topLeftColumn)
        tap(bottomRightColumn)
        tap(bigButton.also { controls.isRotated = true })
        assertEquals(emptyList<String>(), controls.calls)
        controls.seekRepeat = SeekRepeatState(repeat = true, forward = false)
        tap(bottomLeftColumn)
        assertEquals("a backward repeat counts no forward seeks", listOf("seekBackward", "cancelSeekRepeat"), controls.calls)
    }

    @Test
    @Covers(145)
    fun longPressOnATopColumnStartsAForwardRepeatOrTogglesFast() {
        longPress(topLeftColumn)
        assertEquals("the finger down seeks first, as in K4", listOf("seekForward", "seekForwardRepeat"), controls.calls)
        assertFalse("a repeat shows the overlay without its seek bar", state.content(controls, "Paused").seekBarShown)
        controls.calls.clear()
        controls.seekRepeat = SeekRepeatState(repeat = true, forward = true)
        longPress(topRightColumn)
        assertEquals("the engine toggles fast while forward seeks are counted", listOf("seekForwardRepeat"), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(146)
    fun longPressOnABottomColumnStartsABackwardRepeat() {
        longPress(bottomLeftColumn)
        longPress(bottomRightColumn)
        assertEquals(listOf("seekBackward", "seekBackwardRepeat", "seekBackward", "seekBackwardRepeat"), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(147)
    fun aTapOnAnyColumnStopsARepeat() {
        tap(topLeftColumn)
        assertEquals("with no repeat a tap only seeks", listOf("seekForward"), controls.calls)
        controls.calls.clear()
        controls.seekRepeat = SeekRepeatState(repeat = true, forward = true)
        tap(topLeftColumn)
        tap(bottomRightColumn)
        assertEquals(listOf("cancelSeekRepeat", "cancelSeekRepeat"), controls.calls)
        controls.seekRepeat = SeekRepeatState()
        assertTrue("stopping a repeat shows the overlay with its seek bar", state.content(controls, "Paused").seekBarShown)
        controls.seekRepeat = SeekRepeatState(repeat = true, forward = true)
        controls.calls.clear()
        controls.isRotated = true
        tap(bigButton)
        assertEquals(listOf("cancelSeekRepeat"), controls.calls)
    }

    @Test
    @Covers(170)
    fun aTurnedVideosBigButtonSeeksForwardAndALongPressCloses() {
        tap(bigButton)
        longPress(bigButton)
        assertEquals("a video that isn't turned has no big button", emptyList<String>(), controls.calls)
        controls.isRotated = true
        tap(bigButton)
        assertEquals(listOf("seekForward"), controls.calls)
        longPress(bigButton)
        assertEquals(listOf("seekForward", "seekForward", "stop"), controls.calls)
        assertEquals(listOf(false), finishes)
    }

    // the 30 dp strips at the sides and, between the columns, at the top
    private val leftStrip = Offset(10f * PX_PER_DP, 200f * PX_PER_DP)
    private val rightStrip = Offset(790f * PX_PER_DP, 200f * PX_PER_DP)
    private val topStrip = Offset(400f * PX_PER_DP, 10f * PX_PER_DP)

    // the top strip's long press opens picture-in-picture (PictureInPictureScreenTest), and its double tap cycles the
    // Audio Effects
    @Test
    fun theStripsTakeNoTapNorTheSideOnesAPressAndTheLeftOneNoSwipe() {
        controls.isPlaying = false
        for (at in listOf(leftStrip, rightStrip, topStrip)) {
            tap(at)
            if (at != topStrip) {
                doubleTap(at)
                longPress(at)
            }
        }
        swipe(leftStrip, leftStrip + Offset(0f, 150f * PX_PER_DP))
        swipe(leftStrip, leftStrip + Offset(0f, -150f * PX_PER_DP))
        swipe(rightStrip, rightStrip + Offset(-100f * PX_PER_DP, 0f))
        swipe(topStrip, topStrip + Offset(0f, 150f * PX_PER_DP))
        assertEquals(emptyList<String>(), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
        assertTrue("a swipe still shows the overlay", state.overlayShown)
    }

    @Test
    fun aSwipeUpOrDownOnTheRightStripStepsTheBrightnessAndShowsTheOverlay() {
        touchAfterEarlierTests()
        swipe(rightStrip, rightStrip + Offset(0f, -150f * PX_PER_DP))
        controls.savedDuration = 0L
        swipe(rightStrip, rightStrip + Offset(0f, 150f * PX_PER_DP))
        assertEquals("the second with the duration still unknown", listOf("brighter", "dimmer"), controls.calls)
        assertTrue(state.overlayShown)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(154)
    fun aSwipeOnTheTopStripStepsTheVolumeOncePer1000PxPerSecondAndShowsTheVolumeBar() {
        touchAfterEarlierTests()
        swipe(topStrip, topStrip + Offset(150f * PX_PER_DP, 0f))
        assertEquals("300 px in 100 ms", listOf("raise", "raise", "raise"), controls.calls)
        assertEquals(10, volume.volume)
        assertTrue(state.volumeBarShown)
        assertTrue(state.overlayShown)
        compose.onNodeWithTag(VOLUME_BAR_TAG).assertExists()
        compose.onNodeWithTag(SEEK_BAR_TAG).assertExists()

        controls.calls.clear()
        swipe(topStrip, topStrip + Offset(-150f * PX_PER_DP, 0f))
        assertEquals(listOf("lower", "lower", "lower"), controls.calls)

        controls.calls.clear()
        volume.volume = 0
        swipe(topStrip, topStrip + Offset(150f * PX_PER_DP, 0f), millis = 50)
        assertEquals("one step from volume 0", listOf("raise"), controls.calls)

        controls.calls.clear()
        controls.savedDuration = 0L
        swipe(topStrip, topStrip + Offset(-150f * PX_PER_DP, 0f))
        assertEquals("with the duration still unknown", listOf("lower", "lower", "lower"), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    fun fromAColumnASwipeSeeksThenJumpsAndAPlainSwipeUpOrDownDoesNothingMore() {
        swipe(topLeftColumn, topLeftColumn + Offset(150f * PX_PER_DP, 0f))
        swipe(topRightColumn, topRightColumn + Offset(0f, 150f * PX_PER_DP))
        swipe(bottomLeftColumn, bottomLeftColumn + Offset(0f, -150f * PX_PER_DP))
        assertEquals(listOf("seekForward", "jump 300 right", "seekForward", "seekBackward"), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    // quiet mode's spots: the side strips' top corners, the top of the left column, and the top strip's back buttons,
    // the 120 dp beside each column
    private val topLeftCorner = Offset(10f * PX_PER_DP, 10f * PX_PER_DP)
    private val topRightCorner = Offset(790f * PX_PER_DP, 10f * PX_PER_DP)
    private val topOfLeftColumn = Offset(100f * PX_PER_DP, 10f * PX_PER_DP)
    private val leftBackButton = Offset(200f * PX_PER_DP, 10f * PX_PER_DP)
    private val rightBackButton = Offset(600f * PX_PER_DP, 10f * PX_PER_DP)

    private fun moveSlightly() = compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { moveBy(Offset(1f, 0f)) }

    @Test
    @Covers(173)
    fun inQuietModeAFingerDownOnASideStripsTopCornerStepsTheSpeedAndShowsTheOverlay() {
        quietMode = true
        down(topLeftCorner)
        assertEquals("before the finger lifts", listOf("stepSpeed"), controls.calls)
        assertTrue(state.overlayShown)
        assertTrue("with its seek bar", state.content(controls, "Paused").seekBarShown)
        up()
        tap(topRightCorner)
        assertEquals(listOf("stepSpeed", "stepSpeed"), controls.calls)
        tap(leftStrip)
        assertEquals("only the corner", listOf("stepSpeed", "stepSpeed"), controls.calls)
        quietMode = false
        tap(topLeftCorner)
        tap(topRightCorner)
        assertEquals("only in quiet mode", listOf("stepSpeed", "stepSpeed"), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(174)
    fun inQuietModeTheTopStripsBackButtonsCancelASpeedUpOrElseSeekBack() {
        quietMode = true
        controls.seekRepeat = SeekRepeatState(forward = true, speed = 3f)
        val overlayBefore = state.overlayShown
        tap(leftBackButton)
        assertEquals("while forward seeks are counted too", listOf("cancelSpeedOrSeekBackward"), controls.calls)
        assertEquals("the speed's cancel shows nothing", overlayBefore, state.overlayShown)
        controls.seekRepeat = SeekRepeatState()
        tap(rightBackButton)
        assertEquals(listOf("cancelSpeedOrSeekBackward", "cancelSpeedOrSeekBackward"), controls.calls)
        assertTrue(state.overlayShown)
        assertFalse("the seek shows the overlay without its seek bar", state.content(controls, "Paused").seekBarShown)
        quietMode = false
        tap(leftBackButton)
        tap(rightBackButton)
        assertEquals("outside quiet mode it is the top strip", listOf("cancelSpeedOrSeekBackward", "cancelSpeedOrSeekBackward"), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    // PlayerFragment.onTouch reads a hold on the first move 0.5 to 5 s after the finger down
    @Test
    @Covers(175)
    fun inQuietModeHoldingABackButtonHalfASecondPlaysTheNextFile() {
        quietMode = true
        down(leftBackButton)
        now += 499
        moveSlightly()
        assertEquals(listOf("cancelSpeedOrSeekBackward"), controls.calls)
        now += 1
        moveSlightly()
        assertEquals(listOf("cancelSpeedOrSeekBackward", "playNext markFinished=false"), controls.calls)
        now += 100
        moveSlightly()
        up()
        assertEquals("once per finger down", listOf("cancelSpeedOrSeekBackward", "playNext markFinished=false"), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    // the finger rests: GestureDetector's long press starts the repeat, and the first move in the hold's window asks again,
    // which the engine takes as fast; the hold's own repeat goes on after the lift
    @Test
    @Covers(176)
    fun inQuietModeHoldingTheTopOfAColumnStartsAForwardRepeatThatGoesOnAfterTheLift() {
        quietMode = true
        down(topOfLeftColumn)
        idle(TAP_CONFIRM_MILLIS)
        assertEquals("the finger down seeks, the long press starts the repeat", listOf("seekForward", "seekForwardRepeat"), controls.calls)
        controls.seekRepeat = SeekRepeatState(repeat = true, forward = true)
        now += 600
        moveSlightly()
        assertEquals(listOf("seekForward", "seekForwardRepeat", "seekForwardRepeat"), controls.calls)
        up()
        assertEquals("the lift stops nothing", listOf("seekForward", "seekForwardRepeat", "seekForwardRepeat"), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(176)
    fun inQuietModeALiftAtTheTopOfAColumnStopsTheLongPresssRepeat() {
        quietMode = true
        down(topOfLeftColumn)
        idle(TAP_CONFIRM_MILLIS)
        controls.seekRepeat = SeekRepeatState(repeat = true, forward = true)
        up()
        assertEquals(listOf("seekForward", "seekForwardRepeat", "cancelSeekRepeat"), controls.calls)
        assertTrue("stopping a repeat shows the overlay", state.overlayShown)
    }

    @Test
    @Covers(178)
    fun inQuietModeAPlainSwipeUpOrDownFromAColumnPlaysThePreviousOrNextFile() {
        touchAfterEarlierTests()
        quietMode = true
        swipe(topRightColumn, topRightColumn + Offset(0f, 150f * PX_PER_DP))
        swipe(bottomLeftColumn, bottomLeftColumn + Offset(0f, -150f * PX_PER_DP))
        assertEquals(
            "each after its column's seek",
            listOf("seekForward", "playNext markFinished=false", "seekBackward", "playPrevious markFinished=false"),
            controls.calls,
        )
        assertEquals(emptyList<Boolean>(), finishes)
    }

    private fun doubleTap(at: Offset) {
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { doubleClick(at) }
        idle(TAP_CONFIRM_MILLIS)
    }

    private fun savedEffectsMode() = settings.options(PLAYING_FOLDER).effectsMode

    private fun assertInfoBar(text: String) = compose.onNodeWithTag(INFO_BAR_TAG).assertTextEquals(text)

    private fun assertTimePanel(text: String) = compose.onNodeWithTag(TIME_PANEL_TAG).assertTextEquals(text)

    @Test
    @Covers(152)
    fun aDoubleTapOnTheTopStripCyclesTheFoldersAudioEffectsAndTheTimePanelShowsThem() {
        controls.savedFileSize = 984L * 1024 * 1024
        doubleTap(topStrip)
        assertEquals(EffectsMode.NORMALIZE, savedEffectsMode())
        assertTrue(state.overlayShown)
        assertTrue("with its seek bar", state.content(controls, "Paused").seekBarShown)
        assertTimePanel("5:00\n10:00\nNormalize")
        doubleTap(topStrip)
        assertEquals(EffectsMode.LOUD, savedEffectsMode())
        assertTimePanel("5:00\n10:00\nLoud")
        doubleTap(topStrip)
        assertEquals("and back to off", EffectsMode.OFF, savedEffectsMode())
        assertTimePanel("5:00\n10:00")
        assertInfoBar("1920  x 1080\n984M")
        assertEquals(emptyList<String>(), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(152)
    fun inQuietModeTheTopStripBetweenTheBackButtonsCyclesTheAudioEffectsAndTheBackButtonsDont() {
        quietMode = true
        doubleTap(leftBackButton)
        doubleTap(rightBackButton)
        assertEquals(EffectsMode.OFF, savedEffectsMode())
        assertEquals("each finger down seeks back", List(4) { "cancelSpeedOrSeekBackward" }, controls.calls)
        doubleTap(topStrip)
        assertEquals(EffectsMode.NORMALIZE, savedEffectsMode())
    }

    @Test
    @Covers(152)
    fun withNoFileOrBeforeAndroid9TheTopStripsDoubleTapDoesNothing() {
        controls.savedFileSize = 984L * 1024 * 1024
        settings.setAudioEffectsMode(PLAYING_FOLDER, EffectsMode.LOUD)
        val url = controls.url
        controls.url = ""
        doubleTap(topStrip)
        assertEquals(EffectsMode.LOUD, savedEffectsMode())
        assertFalse("nor shows the overlay", state.overlayShown)
        controls.url = url
        effectsSupported = false
        compose.waitForIdle()
        doubleTap(topStrip)
        assertEquals(EffectsMode.LOUD, savedEffectsMode())
        assertFalse(state.overlayShown)
        tap()
        assertTimePanel("5:00\n10:00")
    }

    private fun onRoot() = compose.onNode(isRoot())

    private companion object {
        val laterTouches = AtomicLong()
        const val LATER_TOUCHES_STEP = 60_000L
        const val PX_PER_DP = 2
        const val TAP_CONFIRM_MILLIS = 1_000L

        // FakePlayerControls' file's folder
        const val PLAYING_FOLDER = "content://test/tree/primary%3AVideos"
    }
}
