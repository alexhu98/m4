package com.prettygoodcomputing.m4.player

import android.content.pm.ActivityInfo
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.prettygoodcomputing.m4.core.player.ScreenOnTimer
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
 * The activity's window while the player screen shows, on Robolectric: the system bars hidden, the screen kept on as
 * K4's 1 s tick says, and landscape; when the screen goes, the screen may time out and sensor landscape is back, while
 * the bars stay hidden as K4's App.exitImmersiveMode leaves them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp-land-xhdpi")
class PlayerWindowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val controls = FakePlayerControls()
    private var now = 1_000_000L
    private val state = PlayerScreenState { now }
    private var shown by mutableStateOf(true)

    @Before
    fun show() {
        compose.setContent { if (shown) PlayerScreen(controls, onFinish = {}, state = state) }
        compose.waitForIdle()
    }

    private fun tickAfter(millis: Long) {
        now += millis
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
        compose.waitForIdle()
    }

    private fun screenKeptOn(): Boolean =
        compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0

    private fun barVisible(type: Int): Boolean =
        ViewCompat.getRootWindowInsets(compose.activity.window.decorView)!!.isVisible(type)

    @Test
    @Covers(218)
    fun theSystemBarsHideWhileThePlayerShowsAndStayHiddenWhenItGoes() {
        assertFalse(barVisible(WindowInsetsCompat.Type.statusBars()))
        assertFalse(barVisible(WindowInsetsCompat.Type.navigationBars()))

        shown = false
        compose.waitForIdle()
        assertFalse("the status bar after", barVisible(WindowInsetsCompat.Type.statusBars()))
        assertFalse("the navigation bar after", barVisible(WindowInsetsCompat.Type.navigationBars()))
    }

    @Test
    fun theScreenStaysOnWhilePlayingAndFor15MinutesAfterAPause() {
        assertTrue("from the show", screenKeptOn())
        tickAfter(60 * 60 * 1000L)
        assertTrue("an hour of playing", screenKeptOn())

        controls.isPlaying = false
        tickAfter(0)
        tickAfter(ScreenOnTimer.PAUSED_KEEP_SCREEN_ON_TIME - 1_000)
        assertTrue("just under 15 min paused", screenKeptOn())
        tickAfter(1_000)
        assertFalse("15 min paused", screenKeptOn())

        controls.isPlaying = true
        tickAfter(1_000)
        assertTrue("playing again", screenKeptOn())

        shown = false
        compose.waitForIdle()
        assertFalse("the player went", screenKeptOn())
    }

    @Test
    fun thePlayerLocksLandscapeAndATurnedVideoOneSide() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, compose.activity.requestedOrientation)

        controls.isRotated = true
        tickAfter(1_000)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, compose.activity.requestedOrientation)

        shown = false
        compose.waitForIdle()
        assertEquals(
            "K4's finish leaves sensor landscape",
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            compose.activity.requestedOrientation,
        )
    }
}
