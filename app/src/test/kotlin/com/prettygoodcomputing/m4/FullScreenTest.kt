package com.prettygoodcomputing.m4

import android.app.Activity
import android.os.Looper
import android.view.WindowManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import com.prettygoodcomputing.m4.folders.FoldersActivity
import com.prettygoodcomputing.m4.settings.SettingsActivity
import java.time.Duration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The list, Folders and Settings screens on Robolectric show no status bar, as K4's windowFullscreen theme
 * (AppTheme and AppTheme.NoActionBar) hides it on every screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class FullScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun theListHidesTheStatusBar() = hidesTheStatusBar(MainActivity::class.java)

    @Test
    fun theFoldersScreenHidesTheStatusBar() = hidesTheStatusBar(FoldersActivity::class.java)

    @Test
    fun theSettingsScreenHidesTheStatusBar() = hidesTheStatusBar(SettingsActivity::class.java)

    private fun <A : Activity> hidesTheStatusBar(screen: Class<A>) {
        M4Application.folderSettings.setSelectedFolders(emptyList())
        ActivityScenario.launch(screen).use { scenario ->
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            compose.waitForIdle()
            scenario.onActivity { activity ->
                val window = activity.window
                val insets = ViewCompat.getRootWindowInsets(window.decorView)!!
                assertFalse("status bar", insets.isVisible(WindowInsetsCompat.Type.statusBars()))
                assertTrue("navigation bar", insets.isVisible(WindowInsetsCompat.Type.navigationBars()))
                assertTrue("full screen", window.attributes.flags and WindowManager.LayoutParams.FLAG_FULLSCREEN != 0)
            }
        }
    }
}
