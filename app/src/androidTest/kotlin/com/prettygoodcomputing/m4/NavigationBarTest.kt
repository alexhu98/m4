package com.prettygoodcomputing.m4

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.view.ViewGroup
import androidx.core.view.children
import androidx.core.view.insets.ProtectionLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.folders.FoldersActivity
import com.prettygoodcomputing.m4.player.DeviceSupport
import com.prettygoodcomputing.m4.settings.SettingsActivity
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The navigation bar under each screen: black up to Android 14, as K4's theme's navigationBarColor; from Android 15,
 * where the app can't colour it, no protection drawn over the screen's edges.
 */
@RunWith(AndroidJUnit4::class)
@Covers(29)
class NavigationBarTest {
    private val device = DeviceSupport()

    @Before
    fun grantPermissions() = device.grantPermissions()

    @After
    fun stopService() = device.stopServiceAndDeleteClips()

    @Test
    fun theListsNavigationBarIsBlack() = blackNavigationBar(MainActivity::class.java)

    @Test
    fun theFoldersScreensNavigationBarIsBlack() = blackNavigationBar(FoldersActivity::class.java)

    @Test
    fun theSettingsScreensNavigationBarIsBlack() = blackNavigationBar(SettingsActivity::class.java)

    private fun <A : Activity> blackNavigationBar(screen: Class<A>) {
        ActivityScenario.launch(screen).use { scenario ->
            lateinit var activity: A
            scenario.onActivity { activity = it }
            val window = activity.window
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                @Suppress("DEPRECATION")
                val color = device.onMain { window.navigationBarColor }
                assertEquals("navigation bar colour %08x".format(color), Color.BLACK, color)
            } else {
                val protected = device.onMain { (window.decorView as ViewGroup).children.any { it is ProtectionLayout } }
                assertFalse("a protection over the screen's edges", protected)
            }
        }
    }
}
