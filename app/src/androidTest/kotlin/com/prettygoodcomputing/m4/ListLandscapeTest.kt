package com.prettygoodcomputing.m4

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.player.DeviceSupport
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The list on a device held upright, as the emulator starts: it turns to landscape, on either side as the sensor says
 * (K4's sensorLandscape), and isn't recreated by the turn; it shows no status bar, as K4's windowFullscreen theme.
 */
@RunWith(AndroidJUnit4::class)
class ListLandscapeTest {
    private val device = DeviceSupport()

    @Before
    fun grantPermissions() = device.grantPermissions()

    @After
    fun stopService() = device.stopServiceAndDeleteClips()

    @Suppress("DEPRECATION")
    private fun rotation(activity: MainActivity): Int = activity.windowManager.defaultDisplay.rotation

    private fun displayRotation(): Int =
        device.context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation

    @Test
    @Covers(301)
    fun theListIsLockedToLandscapeEitherSide() {
        device.waitFor("the device upright before the launch", { "rotation ${displayRotation()}" }) {
            displayRotation() in setOf(Surface.ROTATION_0, Surface.ROTATION_180)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.waitFor("sensor landscape asked for", { "${activity.requestedOrientation}" }) {
                activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            device.waitFor("the list in landscape", { "rotation ${rotation(activity)}" }) {
                activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                    rotation(activity) in setOf(Surface.ROTATION_90, Surface.ROTATION_270)
            }
            device.waitFor("no status bar") { !device.statusBarShown(activity) }
            var same = false
            scenario.onActivity { same = it === activity }
            assertFalse("the turn didn't recreate the screen", !same || device.onMain { activity.isFinishing })
        }
    }
}
