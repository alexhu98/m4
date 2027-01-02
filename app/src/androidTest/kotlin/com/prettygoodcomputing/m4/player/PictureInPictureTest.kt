package com.prettygoodcomputing.m4.player

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.player.PlayerInsets
import com.prettygoodcomputing.m4.core.player.ResizeMode
import com.prettygoodcomputing.m4.core.player.VideoZoom
import com.prettygoodcomputing.m4.testing.Covers
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Picture-in-picture on a device, opened by a long press on the player's top strip: the window's shape, quiet mode, a
 * turned video, the next file and leaving it. From Android 13 the text shader is set to one the GPU rejects, so the
 * overlay draws itself, as the nightly's API 36 emulator goes offline under the shader's effect (P3-D93).
 */
@RunWith(AndroidJUnit4::class)
class PictureInPictureTest {
    private val device = DeviceSupport()

    @Before
    fun prepareDevice() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) TextShader.playerSource = "not a shader"
    }

    @After
    fun putBack() {
        TextShader.playerSource = TextShader.SOURCE
        device.stopServiceAndDeleteClips()
    }

    private fun play(clips: List<String>, test: (MainActivity) -> Unit) {
        device.waitForRotationToSettle()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(clips.first(), clips) }
            device.waitFor("the video playing", { "${activity.playback.controller?.playerError}" }) {
                val controller = activity.playback.controller
                controller?.isPlaying == true && controller.videoSize.width > 0
            }
            device.waitFor("the open's zoom") { !activity.videoZoom.animating }
            device.waitFor("the system bars to hide") { !device.statusBarShown(activity) && !device.navigationBarShown(activity) }
            test(activity)
        }
    }

    // a finger held 1 s on the top strip, 10 dp below the window's top, halfway across
    private fun longPressTopStrip(activity: MainActivity) {
        val (x, y) = device.onMain {
            val decor = activity.window.decorView
            val location = IntArray(2).also(decor::getLocationOnScreen)
            (location[0] + decor.width / 2f) to (location[1] + 10 * activity.resources.displayMetrics.density)
        }
        // the status bar would take the top strip's press
        device.waitForTouchesToReach(activity.componentName.flattenToString(), x, y)
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int, at: Long) {
            val event = MotionEvent.obtain(down, at, action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            device.instrumentation.uiAutomation.injectInputEvent(event, true)
            event.recycle()
        }
        touch(MotionEvent.ACTION_DOWN, down)
        SystemClock.sleep(LONG_PRESS_MILLIS)
        touch(MotionEvent.ACTION_UP, SystemClock.uptimeMillis())
    }

    private fun windowShape(activity: MainActivity): Float = activity.window.decorView.let { it.width.toFloat() / it.height }

    private fun zoomShown(activity: MainActivity): String = activity.videoZoom.let {
        "${it.zoom}, shown at ${it.rotation.value} in ${it.shownResizeMode}, animating ${it.animating}, in ${activity.isInPictureInPictureMode}"
    }

    private fun waitForPictureInPicture(activity: MainActivity, width: Int, height: Int) {
        val shape = width.toFloat() / height
        device.waitFor("picture-in-picture at $width:$height", { "in ${activity.isInPictureInPictureMode}, ${windowShape(activity)}" }) {
            activity.isInPictureInPictureMode && abs(windowShape(activity) / shape - 1) < SHAPE_TOLERANCE
        }
    }

    // M4 brought to the front again, which takes it out of picture-in-picture to full screen
    private fun leavePictureInPicture(activity: MainActivity) {
        device.context.startActivity(Intent(device.context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        device.waitFor("full screen") { !activity.isInPictureInPictureMode && !activity.isInMultiWindowMode }
    }

    @Test
    @Covers(223)
    fun theWindowTakesTheVideosShapeWithin9To16And16To9() {
        play(listOf(device.clip("grey-4x3-90s.mp4", "square.mp4"))) { activity ->
            longPressTopStrip(activity)
            waitForPictureInPicture(activity, 4, 3)
            assertTrue("the player still plays", device.onMain { activity.playerShown && activity.playback.isPlaying })
        }
        play(listOf(device.clip("dark-light-90s.mp4", "wide.mp4"))) { activity ->
            longPressTopStrip(activity)
            waitForPictureInPicture(activity, 16, 9)
        }
    }

    @Test
    @Covers(224)
    fun quietModeTurnsPictureInPictureOff() = play(listOf(device.clip("grey-4x3-90s.mp4", "square.mp4"))) { activity ->
        device.onMain { activity.quietMode = { true } }
        longPressTopStrip(activity)
        SystemClock.sleep(SETTLE_MILLIS)
        assertFalse("not in quiet mode", device.onMain { activity.isInPictureInPictureMode })
        assertTrue("the player stays", device.onMain { activity.playerShown })

        device.onMain { activity.quietMode = { false } }
        longPressTopStrip(activity)
        waitForPictureInPicture(activity, 4, 3)
    }

    @Test
    @Covers(225)
    fun aTurnedVideoShowsUprightInPictureInPicture() {
        val turned = device.clip("grey-4x3-90s.mp4", "turned.mp4") { FileItem(it, rotated = true) }
        play(listOf(turned)) { activity ->
            val opened = device.onMain { activity.videoZoom.zoom }
            assertEquals(-90.0f, opened.rotation)
            longPressTopStrip(activity)
            waitForPictureInPicture(activity, 9, 16)
            device.waitFor("upright in Fill at 1.0", { zoomShown(activity) }) {
                activity.videoZoom.zoom == VideoZoom(ResizeMode.ZOOM, 1.0f, 0.0f, 0.0f)
            }
            device.waitFor("the rotation shown", { zoomShown(activity) }) {
                activity.videoZoom.rotation.value == 0.0f && !activity.videoZoom.animating
            }

            leavePictureInPicture(activity)
            device.waitFor("turned again as it opened", { zoomShown(activity) }) {
                activity.videoZoom.zoom == opened && activity.videoZoom.rotation.value == -90.0f && !activity.videoZoom.animating
            }
        }
    }

    // the video's size is reset as the next file opens, so the window turns 9:16 for a turned file and 16:9 for any
    // other, as in K4
    @Test
    @Covers(226)
    fun theWindowsShapeFollowsTheNextFile() {
        val first = device.clip("grey-4x3-90s.mp4", "a.mp4")
        val turned = device.clip("grey-4x3-90s.mp4", "b.mp4") { FileItem(it, rotated = true) }
        val plain = device.clip("grey-4x3-90s.mp4", "c.mp4")
        play(listOf(first, turned, plain)) { activity ->
            longPressTopStrip(activity)
            waitForPictureInPicture(activity, 4, 3)

            device.onMain { activity.playback.playNext(markFinished = false) }
            device.waitFor("the turned file") { activity.playback.url == turned }
            waitForPictureInPicture(activity, 9, 16)
            device.waitFor("upright", { zoomShown(activity) }) {
                activity.videoZoom.zoom.rotation == 0.0f && activity.videoZoom.rotation.value == 0.0f
            }

            device.onMain { activity.playback.playNext(markFinished = false) }
            device.waitFor("the next file") { activity.playback.url == plain }
            waitForPictureInPicture(activity, 16, 9)
        }
    }

    @Test
    @Covers(227)
    fun leavingPictureInPicturePadsAndFitsTheVideoAgain() {
        val fitted = device.clip("grey-4x3-90s.mp4", "fitted.mp4") { FileItem(it, resizeMode = ResizeMode.FIT, scaleFactor = 1.3f) }
        play(listOf(fitted)) { activity ->
            val fullScreen = device.onMain { activity.wideScreen.insets }
            assertEquals(VideoZoom(ResizeMode.FIT, 1.3f, 0.0f, 0.0f), device.onMain { activity.videoZoom.zoom })

            longPressTopStrip(activity)
            waitForPictureInPicture(activity, 4, 3)
            device.waitFor("Fill at 1.0", { zoomShown(activity) }) {
                activity.videoZoom.zoom == VideoZoom(ResizeMode.ZOOM, 1.0f, 0.0f, 0.0f)
            }
            device.waitFor("no padding", { "${activity.wideScreen.insets}" }) { activity.wideScreen.insets == PlayerInsets() }

            leavePictureInPicture(activity)
            device.waitFor("the record's zoom again", { zoomShown(activity) }) {
                activity.videoZoom.zoom == VideoZoom(ResizeMode.FIT, 1.3f, 0.0f, 0.0f)
            }
            device.waitFor("the full screen's padding again", { "${activity.wideScreen.insets}" }) {
                activity.wideScreen.insets == fullScreen
            }
            assertTrue("the player still plays", device.onMain { activity.playerShown && activity.playback.isPlaying })
        }
    }

    private companion object {
        const val LONG_PRESS_MILLIS = 1_000L
        const val SETTLE_MILLIS = 2_000L

        // the window's size is whole pixels, which the system rounds from the shape
        const val SHAPE_TOLERANCE = 0.03f
    }
}
