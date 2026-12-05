package com.prettygoodcomputing.m4

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.prettygoodcomputing.m4.core.player.PlayerInsets
import com.prettygoodcomputing.m4.player.DeviceSupport
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Split screen on a device: M4 can be resized, so it opens in split screen and plays there with the player's padding
 * set for the window, and from Android 9 leaving split screen sets it again for the full screen. M4 is started in split
 * screen from the shell, docked below Android 9 and in a multi-window mode from it, and put back to full screen and
 * closed with its task afterwards. Below Android 9, moving the docked task to full screen at times stops M4 on the way,
 * which closes it as K4's onStop does, so the case ends in split screen there. The clip is a minute of silence, as in
 * PlayerLifecycleTest.
 */
@RunWith(AndroidJUnit4::class)
class SplitScreenTest {
    private val device = DeviceSupport()
    private var activity: MainActivity? = null

    @Before
    fun prepareDevice() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
    }

    @After
    fun putBack() {
        (activity ?: device.onMain { shown() })?.let { activity ->
            if (device.onMain { !activity.isFinishing && activity.isInMultiWindowMode }) leaveSplitScreen(activity)
            device.onMain {
                if (!activity.isFinishing) {
                    activity.playback.stop()
                    activity.finishAndRemoveTask()
                }
            }
            device.waitFor("M4 to close") { activity.isDestroyed }
        }
        device.stopServiceAndDeleteClips()
    }

    private fun startInSplitScreen(): MainActivity {
        val mode = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) "--stack $DOCKED_STACK" else "--windowingMode $MULTI_WINDOW"
        device.shell("am start -W $mode -n ${device.context.packageName}/${MainActivity::class.java.name}")
        device.waitFor("M4 shown") { shown() != null }
        return device.onMain { shown()!! }.also { activity = it }
    }

    // below Android 10 only the focused window's activity is resumed, which may be the other half's
    private fun shown(): MainActivity? = listOf(Stage.RESUMED, Stage.PAUSED, Stage.STARTED).firstNotNullOfOrNull { stage ->
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage).filterIsInstance<MainActivity>().firstOrNull()
    }

    private fun leaveSplitScreen(activity: MainActivity) {
        when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.P -> device.shell("am stack move-task ${activity.taskId} $FULLSCREEN_STACK true")
            else -> device.shell("am start -W --windowingMode $FULLSCREEN -n ${device.context.packageName}/${MainActivity::class.java.name}")
        }
        device.waitFor("full screen") { activity.isFinishing || !activity.isInMultiWindowMode }
    }

    @Test
    @Covers(302)
    fun m4PlaysInSplitScreenAndPadsThePlayerForEachWindow() {
        val clip = device.clip("silence-1min.mp4", "split.mp4")
        val activity = startInSplitScreen()
        assertTrue("in split screen", device.onMain { activity.isInMultiWindowMode })

        device.onMain { activity.play(clip, listOf(clip)) }
        device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
            activity.playback.controller?.isPlaying == true
        }
        device.waitFor("the padding set for the split screen", { "${activity.wideScreen.display}" }) {
            activity.wideScreen.display?.inMultiWindowMode == true
        }
        val split = device.onMain { activity.wideScreen.insets }
        assertEquals("no padding in split screen", 0, split.paddingLeft + split.paddingRight)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return

        leaveSplitScreen(activity)
        device.waitFor("the padding set again for the full screen", { "${activity.wideScreen.display}" }) {
            activity.wideScreen.display?.inMultiWindowMode == false
        }
        val (full, insets) = device.onMain { activity.wideScreen.display!! to activity.wideScreen.insets }
        assertEquals(PlayerInsets.of(full.screen, false, full.rotation), insets)
        assertTrue("the player still plays", device.onMain { activity.playerShown && activity.playback.isPlaying })
        assertFalse("M4 stays open", device.onMain { activity.isFinishing })
    }

    private companion object {
        // ActivityManager's stack ids before Android 9 and WindowConfiguration's windowing modes from it
        const val FULLSCREEN_STACK = 1
        const val DOCKED_STACK = 3
        const val FULLSCREEN = 1
        const val MULTI_WINDOW = 6
    }
}
