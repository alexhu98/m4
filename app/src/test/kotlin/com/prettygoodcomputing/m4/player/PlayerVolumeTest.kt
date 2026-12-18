package com.prettygoodcomputing.m4.player

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Looper
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.player.VolumeKey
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
import org.robolectric.annotation.GraphicsMode

/**
 * The volume keys on the player screen and K4's volume bar, on Robolectric at xhdpi (2 px per dp) on a 1600 x 800 px
 * screen. The keys go through the activity's window, as a phone's keys do.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class PlayerVolumeTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val controls = FakePlayerControls()
    private val volume = FakePlayerVolume(controls.calls)
    private var now = 1_000_000L
    private val state = PlayerScreenState { now }
    private val finishes = mutableListOf<Boolean>()
    private var screen = IntSize.Zero

    @Before
    fun show() {
        compose.setContent { PlayerScreen(controls, onFinish = { finishes += it }, state = state, volume = volume) }
        compose.waitForIdle()
        screen = compose.onNode(isRoot()).fetchSemanticsNode().size
    }

    private fun idle(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    private fun dispatch(event: KeyEvent): Boolean {
        var handled = false
        compose.runOnUiThread { handled = compose.activity.dispatchKeyEvent(event) }
        compose.waitForIdle()
        return handled
    }

    // a press and its release, each taken by the screen
    private fun press(keyCode: Int) {
        assertTrue("down", dispatch(KeyEvent(KeyEvent.ACTION_DOWN, keyCode)))
        assertTrue("up", dispatch(KeyEvent(KeyEvent.ACTION_UP, keyCode)))
    }

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    @Test
    @Covers(138)
    fun volumeUpResumesWhilePausedAndRaisesTheVolumeWhilePlaying() {
        controls.isPlaying = false
        volume.volume = 5
        press(KeyEvent.KEYCODE_VOLUME_UP)
        assertEquals(listOf("pauseOrResume"), controls.calls)
        assertEquals("resuming leaves the volume", 5, volume.volume)
        assertTrue(state.volumeBarShown)
        assertTrue(state.overlayShown)
        node(TIME_PANEL_TAG).assertExists()
        node(SEEK_BAR_TAG).assertDoesNotExist()
        controls.isPlaying = true
        controls.calls.clear()
        press(KeyEvent.KEYCODE_VOLUME_UP)
        assertEquals(listOf("raise"), controls.calls)
        assertEquals(6, volume.volume)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    @Covers(139)
    fun volumeDownLowersTheVolumeAndAtZeroPausesThenClosesToTheList() {
        volume.volume = 1
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertEquals(listOf("lower"), controls.calls)
        assertEquals(0, volume.volume)
        assertTrue(state.volumeBarShown)
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertEquals(listOf("lower", "pauseOrResume"), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
        controls.isPlaying = false
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertEquals(listOf("lower", "pauseOrResume", "stop"), controls.calls)
        assertEquals(listOf(false), finishes)
        controls.calls.clear()
        volume.volume = 3
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertEquals("while paused above 0 it only lowers", listOf("lower"), controls.calls)
    }

    // the remote's volume keys, which MainActivity's remote commands pass to the screen's state
    private fun remoteKey(key: VolumeKey) {
        compose.runOnIdle { state.pressVolumeKey(key) }
        compose.waitForIdle()
    }

    @Test
    @Covers(336, 337)
    fun theRemotesVolumeKeysActAsThePhonesResumingPausingAndClosingOnce() {
        controls.isPlaying = false
        volume.volume = 1
        remoteKey(VolumeKey.UP)
        assertEquals(listOf("pauseOrResume"), controls.calls)
        assertTrue(state.volumeBarShown)
        assertTrue(state.overlayShown)
        controls.isPlaying = true
        remoteKey(VolumeKey.UP)
        remoteKey(VolumeKey.DOWN)
        remoteKey(VolumeKey.DOWN)
        remoteKey(VolumeKey.DOWN)
        assertEquals(listOf("pauseOrResume", "raise", "lower", "lower", "pauseOrResume"), controls.calls)
        assertEquals(0, volume.volume)
        controls.isPlaying = false
        controls.calls.clear()
        remoteKey(VolumeKey.DOWN)
        assertEquals(listOf("stop"), controls.calls)
        assertEquals(listOf(false), finishes)
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertEquals("the phone's key after the remote's closes nothing more", listOf(false), finishes)
    }

    @Test
    fun aHeldVolumeDownAtZeroClosesToTheListOnce() {
        controls.isPlaying = false
        volume.volume = 0
        assertTrue(dispatch(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, 0)))
        assertTrue(dispatch(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, 1)))
        assertTrue(dispatch(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, 2)))
        assertTrue(dispatch(KeyEvent(0, 0, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_DOWN, 0)))
        assertEquals(listOf("stop"), controls.calls)
        assertEquals(listOf(false), finishes)
    }

    @Test
    fun aHeldKeyActsOnEveryRepeatAndOtherKeysPassThrough() {
        volume.volume = 5
        assertTrue(dispatch(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 0)))
        assertTrue(dispatch(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 1)))
        assertTrue(dispatch(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 2)))
        assertTrue(dispatch(KeyEvent(0, 0, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_UP, 0)))
        assertEquals(8, volume.volume)
        controls.calls.clear()
        assertFalse(dispatch(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A)))
        assertEquals(emptyList<String>(), controls.calls)
    }

    @Test
    fun keysStillReachTheScreenAfterATouch() {
        val center = Offset(screen.width / 2f, screen.height / 2f)
        node(GESTURE_PANEL_TAG).performTouchInput { click(center) }
        idle(TAP_CONFIRM_MILLIS)
        compose.onNode(isRoot()).performTouchInput { click(Offset(800f, screen.height - 35f * PX_PER_DP)) }
        compose.waitForIdle()
        controls.calls.clear()
        press(KeyEvent.KEYCODE_VOLUME_UP)
        assertEquals(listOf("raise"), controls.calls)
    }

    @Test
    fun aVolumeKeyDuringASeekBarDragEndsItsSeeks() {
        node(GESTURE_PANEL_TAG).performTouchInput { click(Offset(screen.width / 2f, screen.height / 2f)) }
        idle(TAP_CONFIRM_MILLIS)
        val y = screen.height - 35f * PX_PER_DP
        compose.onNode(isRoot()).performTouchInput { down(Offset(800f, y)) }
        compose.waitForIdle()
        press(KeyEvent.KEYCODE_VOLUME_UP)
        node(SEEK_BAR_TAG).assertDoesNotExist()
        compose.onNode(isRoot()).performTouchInput {
            moveTo(Offset(1000f, y))
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("seekTo 300000", "raise"), controls.calls)
        node(SEEK_BAR_TAG).assertDoesNotExist()
    }

    @Test
    fun everyKeyStartsTheOneSecondTickOver() {
        idle(500)
        press(KeyEvent.KEYCODE_VOLUME_UP)
        now += 5_001
        idle(600)
        node(VOLUME_BAR_TAG).assertExists()
        idle(400)
        node(VOLUME_BAR_TAG).assertDoesNotExist()
    }

    @Test
    @Covers(188)
    fun volumeBarSits240DpWideAtTheTopCentreAndHidesFiveSecondsAfterTheLastKey() {
        volume.volume = 4
        volume.maxVolume = 10
        press(KeyEvent.KEYCODE_VOLUME_UP)
        val y = barCenterY()
        val left = screen.width / 2 - 120 * PX_PER_DP
        val right = screen.width / 2 + 120 * PX_PER_DP
        val fill = left + 240 * PX_PER_DP / 2
        val image = capture()
        assertWhite(image, left + 2, y)
        assertWhite(image, fill - 3, y)
        assertWhite(image, fill - 40, y - 4)
        assertWhite(image, fill + 20, y)
        assertWhite(image, right - 3, y)
        assertBlack(image, fill + 20, y - 4)
        assertBlack(image, left - 4, y)
        assertBlack(image, right + 4, y)
        assertBlack(image, fill - 40, y + 10)

        node(GESTURE_PANEL_TAG).performTouchInput { click(Offset(screen.width / 2f, screen.height / 2f)) }
        idle(TAP_CONFIRM_MILLIS)
        assertFalse("the tap hid the overlay", state.overlayShown)
        node(VOLUME_BAR_TAG).assertExists()
        now += 5_000
        idle(1_000)
        node(VOLUME_BAR_TAG).assertExists()
        now += 1
        idle(1_000)
        node(VOLUME_BAR_TAG).assertDoesNotExist()

        press(KeyEvent.KEYCODE_VOLUME_UP)
        now += 5_001
        idle(1_000)
        node(VOLUME_BAR_TAG).assertDoesNotExist()
        assertTrue("the overlay keeps its 30 s", state.overlayShown)
        node(TIME_PANEL_TAG).assertExists()
    }

    @Test
    fun volumeBarIsFullAtTheTopVolumeAndATrackAtZero() {
        volume.volume = 10
        volume.maxVolume = 10
        press(KeyEvent.KEYCODE_VOLUME_UP)
        val y = barCenterY()
        val left = screen.width / 2 - 120 * PX_PER_DP
        val right = screen.width / 2 + 120 * PX_PER_DP
        var image = capture()
        assertWhite(image, left + 20, y - 4)
        assertWhite(image, right - 20, y - 4)
        volume.volume = 1
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        image = capture()
        assertWhite(image, left + 20, y)
        assertBlack(image, left + 20, y - 4)
        assertWhite(image, right - 20, y)
        assertBlack(image, right - 20, y - 4)
    }

    @Test
    fun volumeBarShowsEvenWithNoPlayingFile() {
        controls.url = ""
        press(KeyEvent.KEYCODE_VOLUME_UP)
        node(VOLUME_BAR_TAG).assertExists()
        node(TIME_PANEL_TAG).assertDoesNotExist()
    }

    @Test
    fun streamVolumeChangesTheMusicStreamOneStepAtATime() {
        val audio = ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(AudioManager::class.java)
        val stream = StreamVolume(ApplicationProvider.getApplicationContext())
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 3, 0)
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), stream.maxVolume)
        stream.raise()
        assertEquals(4, stream.volume)
        stream.lower()
        stream.lower()
        assertEquals(2, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
    }

    // XorPlayerView.drawPanels: half the 14 dp info text's line height (descent minus ascent) below the top
    private fun barCenterY(): Int {
        val paint = Paint().apply {
            textSize = 14f * PX_PER_DP
            typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        }
        val lineStep = paint.fontMetrics.descent - paint.fontMetrics.ascent
        assertTrue("about 8 dp: $lineStep", lineStep / 2 in 7f * PX_PER_DP..10f * PX_PER_DP)
        return (lineStep / 2).toInt()
    }

    private fun capture(): Bitmap = compose.onNode(isRoot()).captureToImage().asAndroidBitmap()

    private fun assertWhite(image: Bitmap, x: Int, y: Int) =
        assertEquals("($x, $y)", 0xFFFFFFFF.toInt(), image.getPixel(x, y))

    private fun assertBlack(image: Bitmap, x: Int, y: Int) =
        assertEquals("($x, $y)", 0xFF000000.toInt(), image.getPixel(x, y))

    private companion object {
        const val PX_PER_DP = 2
        const val TAP_CONFIRM_MILLIS = 1_000L
    }
}

/** A volume that steps by one within 0 to its maximum; each change is recorded in calls. */
class FakePlayerVolume(private val calls: MutableList<String>) : PlayerVolume {
    override var volume = 7
    override var maxVolume = 15

    override fun raise() {
        calls += "raise"
        volume = (volume + 1).coerceAtMost(maxVolume)
    }

    override fun lower() {
        calls += "lower"
        volume = (volume - 1).coerceAtLeast(0)
    }
}
