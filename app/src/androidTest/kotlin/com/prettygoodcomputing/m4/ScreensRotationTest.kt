package com.prettygoodcomputing.m4

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.folders.FoldersActivity
import com.prettygoodcomputing.m4.player.DeviceSupport
import com.prettygoodcomputing.m4.settings.SettingsActivity
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Folders and Settings screens on a device held upright, as the emulator starts: unlike the list, each follows the
 * sensor (K4's "sensor"), so it shows upright, with no status bar as K4's windowFullscreen theme.
 */
@RunWith(AndroidJUnit4::class)
class ScreensRotationTest {
    private val device = DeviceSupport()

    @Before
    fun upright() {
        device.waitFor("the device upright", { "rotation ${displayRotation()}" }) {
            displayRotation() in setOf(Surface.ROTATION_0, Surface.ROTATION_180)
        }
    }

    private fun displayRotation(): Int =
        device.context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation

    @Test
    @Covers(49)
    fun theFoldersScreenFollowsThePhoneUpright() = followsThePhone(FoldersActivity::class.java)

    @Test
    @Covers(49)
    fun theSettingsScreenFollowsThePhoneUpright() = followsThePhone(SettingsActivity::class.java)

    private fun <A : Activity> followsThePhone(screen: Class<A>) {
        ActivityScenario.launch(screen).use { scenario ->
            lateinit var activity: A
            scenario.onActivity { activity = it }
            device.waitFor("the sensor's orientation asked for", { "${activity.requestedOrientation}" }) {
                activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR
            }
            device.waitFor("the screen upright", { "orientation ${activity.resources.configuration.orientation}" }) {
                activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            }
            device.waitFor("no status bar") { !device.statusBarShown(activity) }
        }
    }
}
