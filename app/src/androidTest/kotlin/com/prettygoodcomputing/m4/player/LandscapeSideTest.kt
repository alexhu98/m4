package com.prettygoodcomputing.m4.player

import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.player.LandscapeSideListener
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The landscape side the player picks itself when lying back, where Android stops turning the screen: a side the
 * device is held at for 500 ms is asked for and shown, not for a turned video, and the next file locks sensor
 * landscape again. On an emulator the angles are fed to MainActivity with its orientation listener off, as the
 * emulator's sensor reads it upright. The real-phone case, run with `-e realPhone true`, reads the phone's own sensor:
 * once the player plays, lie back, hold the phone above the face and turn it over to the side Android doesn't show,
 * within 60 s.
 */
@RunWith(AndroidJUnit4::class)
class LandscapeSideTest {
    private val device = DeviceSupport()

    @Before
    fun prepareDevice() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
    }

    @After
    fun stopServiceAndDeleteClips() = device.stopServiceAndDeleteClips()

    private fun play(clips: List<String>, sensor: Boolean = false, test: (MainActivity) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            if (!sensor) device.onMain { activity.orientationListener.disable() }
            device.waitFor("the list in landscape") { displayRotation() in LANDSCAPE_ROTATIONS }
            device.onMain { activity.play(clips.first(), clips) }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }
            test(activity)
        }
    }

    private fun displayRotation(): Int =
        device.context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation

    // the angle the device is held at for the side Android doesn't show now
    private fun otherSideDegrees(): Int = if (displayRotation() == Surface.ROTATION_90) 90 else 270

    private fun sideFor(degrees: Int): Pair<Int, Int> = when (degrees) {
        90 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE to Surface.ROTATION_270
        else -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to Surface.ROTATION_90
    }

    private fun holdAt(activity: MainActivity, degrees: Int) = device.onMain { activity.onOrientation(degrees) }

    @Test
    @Covers(220)
    fun aSideHeldFor500MsIsAskedForAndShown() {
        val clips = listOf(device.clip("silence-1min.mp4", "side.mp4"), device.clip("silence-1min.mp4", "next.mp4"))
        play(clips) { activity ->
            device.waitFor("sensor landscape") { activity.requestedOrientation == SENSOR_LANDSCAPE }
            val degrees = otherSideDegrees()
            val (orientation, rotation) = sideFor(degrees)
            val start = SystemClock.elapsedRealtime()
            holdAt(activity, degrees)
            SystemClock.sleep(LandscapeSideListener.LANDSCAPE_SIDE_DELAY / 2)
            holdAt(activity, degrees + 5)
            val early = device.onMain { activity.requestedOrientation }
            if (SystemClock.elapsedRealtime() - start < LandscapeSideListener.LANDSCAPE_SIDE_DELAY) {
                assertEquals("not before 500 ms", SENSOR_LANDSCAPE, early)
            }
            device.waitFor("the side asked for", { "${activity.requestedOrientation}" }) { activity.requestedOrientation == orientation }
            device.waitFor("the side shown", { "rotation ${displayRotation()}" }) { displayRotation() == rotation }

            device.onMain { activity.playback.playNext(markFinished = false) }
            device.waitFor("sensor landscape again for the next file", { "${activity.requestedOrientation}" }) {
                activity.requestedOrientation == SENSOR_LANDSCAPE
            }
        }
    }

    @Test
    @Covers(220)
    fun aTurnedVideoKeepsItsSide() {
        val turned = device.clip("silence-1min.mp4", "turned.mp4") { FileItem(it, rotated = true) }
        play(listOf(turned)) { activity ->
            device.waitFor("one side") { activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            device.waitFor("the side shown", { "rotation ${displayRotation()}" }) { displayRotation() == Surface.ROTATION_90 }
            holdAt(activity, otherSideDegrees())
            SystemClock.sleep(LandscapeSideListener.LANDSCAPE_SIDE_DELAY * 3)
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, device.onMain { activity.requestedOrientation })
        }
    }

    @Test
    @Covers(220)
    fun onAPhoneLyingBackThePlayerTakesTheSideItIsHeldAt() {
        assumeTrue("a real-phone test, run with -e realPhone true", InstrumentationRegistry.getArguments().getString("realPhone") == "true")
        val clip = device.clip("silence-1min.mp4", "side.mp4")
        play(listOf(clip), sensor = true) { activity ->
            device.waitFor("sensor landscape") { activity.requestedOrientation == SENSOR_LANDSCAPE }
            val end = SystemClock.elapsedRealtime() + PHONE_WAIT_MS
            while (device.onMain { activity.requestedOrientation == SENSOR_LANDSCAPE }) {
                if (SystemClock.elapsedRealtime() > end) throw AssertionError("no side picked in ${PHONE_WAIT_MS / 1000} s")
                SystemClock.sleep(100)
            }
            val asked = device.onMain { activity.requestedOrientation }
            val rotation = if (asked == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) Surface.ROTATION_90 else Surface.ROTATION_270
            device.waitFor("the side shown", { "rotation ${displayRotation()}" }) { displayRotation() == rotation }
        }
    }

    private companion object {
        const val SENSOR_LANDSCAPE = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val LANDSCAPE_ROTATIONS = setOf(Surface.ROTATION_90, Surface.ROTATION_270)
        const val PHONE_WAIT_MS = 60_000L
    }
}
