package com.prettygoodcomputing.m4.player

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.VideoSize
import com.prettygoodcomputing.m4.core.player.PictureInPictureAspect
import com.prettygoodcomputing.m4.core.player.ResizeMode
import com.prettygoodcomputing.m4.core.player.ScreenSize
import com.prettygoodcomputing.m4.core.player.VideoZoom
import com.prettygoodcomputing.m4.core.player.ZoomRules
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
 * Picture-in-picture on the player screen, on Robolectric at xhdpi (2 px per dp) with a window that only records what
 * the screen asks of it: the top strip's long press, the overlay hidden in it, and the video's zoom going in and out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class PictureInPictureScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val controls = FakePlayerControls()
    private var now = 1_000_000L
    private val state = PlayerScreenState { now }
    private val zoom = VideoZoomState()
    private val window = FakePictureInPictureWindow()
    private var quietMode = false
    private var display by mutableStateOf<PlayerDisplay?>(null)
    private val finishes = mutableListOf<Boolean>()

    @Before
    fun show() {
        compose.setContent {
            PlayerScreen(
                controls,
                onFinish = { finishes += it },
                state = state,
                volume = FakePlayerVolume(controls.calls),
                brightness = ScreenBrightness { controls.calls += "brightness" },
                zoom = zoom,
                pictureInPicture = window,
                display = display ?: currentPlayerDisplay(),
                quietMode = { quietMode },
            )
        }
        idle(ANIMATION_END_MILLIS)
    }

    private fun idle(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    // the looper must run while the finger rests, for GestureDetector's long-press message
    private fun longPress(at: Offset) {
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { down(at) }
        idle(TAP_CONFIRM_MILLIS)
        compose.onNodeWithTag(GESTURE_PANEL_TAG).performTouchInput { up() }
        idle(TAP_CONFIRM_MILLIS)
    }

    private fun setPictureInPicture(on: Boolean) {
        window.isInPictureInPicture = on
        idle(ANIMATION_END_MILLIS)
    }

    private fun overlayShown() = compose.runOnIdle { state.content(controls, "").shown }

    @Test
    @Covers(153)
    fun aLongPressOnTheTopStripOpensPictureInPictureOutsideQuietMode() {
        controls.videoSize = VideoSize(1920, 1080)
        longPress(topStrip)
        assertEquals(listOf(PictureInPictureAspect(1920, 1080)), window.entered)

        quietMode = true
        longPress(topStrip)
        assertEquals("not in quiet mode", 1, window.entered.size)

        quietMode = false
        controls.videoSize = VideoSize(640, 288)
        longPress(topStrip)
        controls.videoSize = VideoSize.UNKNOWN
        longPress(topStrip)
        controls.isRotated = true
        controls.videoSize = VideoSize(1920, 1080)
        longPress(topStrip)
        assertEquals(
            listOf(PictureInPictureAspect(1920, 1080), PictureInPictureAspect(16, 9), PictureInPictureAspect(16, 9), PictureInPictureAspect(9, 16)),
            window.entered,
        )
        assertEquals(emptyList<String>(), controls.calls)
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    fun theOverlayHidesInPictureInPictureAndShowsAgainOnLeavingWithinItsTime() {
        compose.runOnIdle { state.showOverlay() }
        assertTrue(overlayShown())
        setPictureInPicture(true)
        assertFalse(overlayShown())
        compose.runOnIdle { state.tick(controls) }
        assertFalse("the tick keeps it hidden", overlayShown())
        setPictureInPicture(false)
        assertTrue("within its 30 s", overlayShown())

        setPictureInPicture(true)
        now += 30_001L
        setPictureInPicture(false)
        assertFalse("after its 30 s", overlayShown())
    }

    @Test
    fun aTurnedVideoShowsUprightInPictureInPictureAndTurnedAgainAfter() {
        controls.isRotated = true
        setPictureInPicture(true)
        assertEquals(VideoZoom(ResizeMode.ZOOM, 1.0f, 0.0f, 0.0f), zoom.zoom)
        assertEquals(0.0f, zoom.rotation.value)

        setPictureInPicture(false)
        assertEquals(-90.0f, zoom.zoom.rotation)
        assertEquals(ResizeMode.FIT, zoom.zoom.resizeMode)
        assertEquals(-90.0f, zoom.rotation.value)

        setPictureInPicture(true)
        assertEquals(0.0f, zoom.rotation.value)
        assertEquals(VideoZoom(ResizeMode.ZOOM, 1.0f, 0.0f, 0.0f), zoom.zoom)
    }

    @Test
    fun theRemotesTwistInPictureInPictureTurnsTheRecordButShowsTheVideoUpright() {
        setPictureInPicture(true)
        compose.runOnIdle { state.pinch(1.0f, 90f) }
        idle(ANIMATION_END_MILLIS)
        assertTrue(controls.isRotated)
        assertEquals(VideoZoom(ResizeMode.ZOOM, 1.0f, 0.0f, 0.0f), zoom.zoom)
        assertEquals(0.0f, zoom.rotation.value)

        setPictureInPicture(false)
        assertEquals(-90.0f, zoom.zoom.rotation)
        assertEquals(ResizeMode.FIT, zoom.zoom.resizeMode)
    }

    @Test
    fun leavingPictureInPictureFitsTheVideoAgain() {
        controls.saveZoom(ResizeMode.FIT, 1.3f)
        setPictureInPicture(true)
        assertEquals("the forced lock", VideoZoom(ResizeMode.ZOOM, 1.0f, 0.0f, 0.0f), zoom.zoom)
        setPictureInPicture(false)
        assertEquals("the record's zoom", ResizeMode.FIT, zoom.zoom.resizeMode)
        assertEquals(1.3f, zoom.zoom.scale)
    }

    @Test
    fun aPlaylistMoveInPictureInPictureInQuietModeSetsNoShapeAndNoLock() {
        controls.videoSize = VideoSize(1080, 1920)
        setPictureInPicture(true)
        assertEquals("the forced lock, a portrait video", VideoZoom(ResizeMode.FIT, 1.8f, 0.0f, 0.0f), zoom.zoom)

        quietMode = true
        controls.isRotated = true
        controls.url = NEXT_FILE
        compose.runOnIdle { state.showOverlay() }
        idle(ANIMATION_END_MILLIS)
        assertEquals("no shape", emptyList<PictureInPictureAspect>(), window.entered)
        assertEquals("no lock, and auto-fit skips a turned file", VideoZoom(ResizeMode.FIT, 1.8f, 0.0f, 0.0f), zoom.zoom)
    }

    @Test
    fun leavingPictureInPictureAsTheNextFileOpensKeepsTheOverlayHiddenWhileLeavingAnimates() {
        controls.saveZoom(ResizeMode.FIT, 1.3f)
        controls.url = NEXT_FILE
        compose.runOnIdle { state.showOverlay() }
        idle(ANIMATION_END_MILLIS)
        assertEquals(1.3f, zoom.scale.value)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            window.isInPictureInPicture = true
            Snapshot.sendApplyNotifications()
        }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        compose.mainClock.advanceTimeBy(100)
        assertTrue("entering animates", zoom.animating)

        compose.runOnUiThread {
            window.isInPictureInPicture = false
            controls.url = THIRD_FILE
            Snapshot.sendApplyNotifications()
        }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        assertTrue("leaving animates, the overlay hidden", zoom.animating)
        compose.mainClock.advanceTimeBy(250)
        assertFalse(zoom.animating)
    }

    // the display read in the frame the window comes back may still be part way to the full screen's
    @Test
    fun leavingPictureInPictureReadsTheScreenAsTheLongPressFoundIt() {
        display = PlayerDisplay(ScreenSize(2400, 1017))
        controls.isRotated = true
        controls.url = NEXT_FILE
        idle(ANIMATION_END_MILLIS)
        val turned = VideoZoom(ResizeMode.FIT, ZoomRules.PORTRAIT_VIDEO_MEDIUM_ZOOM, 0.0f, -90.0f)
        assertEquals(turned, zoom.zoom)

        longPress(topStrip)
        display = PlayerDisplay(ScreenSize(466, 350), inMultiWindowMode = true)
        setPictureInPicture(true)
        display = PlayerDisplay(ScreenSize(2400, 1080))
        setPictureInPicture(false)
        assertEquals("not the full wide screen's zoom", turned, zoom.zoom)
    }

    private class FakePictureInPictureWindow : PictureInPictureWindow {
        override var isInPictureInPicture by mutableStateOf(false)
        val entered = mutableListOf<PictureInPictureAspect>()

        override fun enter(aspect: PictureInPictureAspect) {
            entered += aspect
        }
    }

    private companion object {
        const val TAP_CONFIRM_MILLIS = 1_000L
        const val ANIMATION_END_MILLIS = 500L

        // between the columns, inside the 30 dp top strip
        val topStrip = Offset(400f * 2, 10f * 2)

        const val NEXT_FILE = "content://test/tree/primary%3AVideos/document/primary%3AVideos%2FSample%20Clip%2002.mp4"

        const val THIRD_FILE = "content://test/tree/primary%3AVideos/document/primary%3AVideos%2FSample%20Clip%2003.mp4"
    }
}
