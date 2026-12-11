package com.prettygoodcomputing.m4.player

import android.app.ActivityManager
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.SystemClock
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The player screen in MainActivity on a device: full screen in landscape with the screen kept on while it shows, and
 * how it closes. Leaving it (Home, or Back, which also removes its task) or the notification's Stop closes M4, Home
 * with the list put back; the playlist's end closes it to the list. The clip is a minute of silence with no video
 * track, as in PlaybackServiceTest.
 */
@RunWith(AndroidJUnit4::class)
class PlayerLifecycleTest {
    private val device = DeviceSupport()

    @Before
    fun prepareDevice() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
    }

    @After
    fun stopServiceAndDeleteClips() = device.stopServiceAndDeleteClips()

    private fun play(record: (String) -> FileItem = ::FileItem, test: (MainActivity) -> Unit) {
        val long = device.clip("silence-1min.mp4", "long.mp4", record)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(long, listOf(long)) }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }
            test(activity)
        }
    }

    private fun screenKeptOn(activity: MainActivity): Boolean =
        activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0

    private fun closedM4(activity: MainActivity): Boolean = activity.isFinishing || activity.isDestroyed

    @Test
    @Covers(135, 219)
    fun thePlayerShowsFullScreenInLandscapeWithTheScreenKeptOn() = play { activity ->
        device.waitFor("sensor landscape") { activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
        device.waitFor("the screen kept on") { screenKeptOn(activity) }
        device.waitFor("the system bars to hide") {
            !device.statusBarShown(activity) && !device.navigationBarShown(activity)
        }

        device.onMain { activity.playback.pauseOrResume() }
        device.waitFor("paused") { activity.playback.controller?.playWhenReady == false }
        SystemClock.sleep(1_500)
        assertTrue("kept on for 15 min after a pause", device.onMain { screenKeptOn(activity) })
        assertTrue("the rotation didn't recreate the screen", device.onMain { activity.playerShown && !closedM4(activity) })
    }

    @Test
    @Covers(219)
    fun aTurnedVideoLocksOneLandscapeSide() = play({ FileItem(it, rotated = true) }) { activity ->
        device.waitFor("landscape") { activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
    }

    @Test
    @Covers(137, 303)
    fun leavingThePlayerStopsPlaybackAndClosesM4() = play { activity ->
        UiDevice.getInstance(device.instrumentation).pressHome()
        device.waitFor("M4 to close") { closedM4(activity) }
        assertFalse("the list is back", device.onMain { activity.playerShown })
        device.waitFor("the service to shut") { !device.serviceRunning() }
    }

    // K4's Back finishes the activity and its onStop runs exitApp, which removes the task, so no card stays in Recents
    @Test
    @Covers(36)
    fun backInThePlayerStopsPlaybackAndClosesM4WithItsTask() = play { activity ->
        val task = activity.taskId
        device.waitFor("the player's window to take the keys") { activity.hasWindowFocus() }
        UiDevice.getInstance(device.instrumentation).pressBack()
        device.waitFor("M4 to close") { closedM4(activity) }
        device.waitFor("the service to shut") { !device.serviceRunning() }
        device.waitFor("the task to leave Recents") { appTaskIds(activity).none { it == task } }
    }

    @Suppress("DEPRECATION")
    private fun appTaskIds(activity: MainActivity): List<Int> =
        activity.getSystemService(ActivityManager::class.java).appTasks.mapNotNull {
            runCatching { it.taskInfo }.getOrNull()?.let { info -> if (Build.VERSION.SDK_INT >= 29) info.taskId else info.persistentId }
        }

    // the session's extras reach the screen through PlaybackConnection: a speed step shows in the time panel
    @Test
    fun aSpeedStepShowsInTheTimePanel() = play { activity ->
        device.onMain { activity.playback.stepSpeed() }
        val ui = UiDevice.getInstance(device.instrumentation)
        assertTrue("the time panel shows 3x", ui.wait(Until.hasObject(By.textStartsWith("3x ")), 10_000L))
        assertEquals(3f, device.onMain { activity.playback.seekRepeat.speed })
    }

    @Test
    fun theNotificationsStopClosesM4() = play { activity ->
        device.waitFor("the notification") { device.playingNotification() != null }
        device.onMain { device.playingNotification()!!.deleteIntent }.send()
        device.waitFor("M4 to close") { closedM4(activity) }
        device.waitFor("the service to shut") { !device.serviceRunning() }
    }

    @Test
    fun theEndOfThePlaylistClosesThePlayerToTheList() = play { activity ->
        device.onMain { activity.playback.seekTo(58_000L) }
        device.waitFor("the player to close") { !activity.playerShown }
        device.waitFor("the idle notification") { device.idleNotification() != null && device.playingNotification() == null }
        assertFalse("M4 stays open", device.onMain { closedM4(activity) })
        device.waitFor("the screen allowed to time out") { !screenKeptOn(activity) }
        SystemClock.sleep(1_500)
        assertFalse("the status bar stays hidden", device.onMain { device.statusBarShown(activity) })
        assertFalse("the navigation bar stays hidden", device.onMain { device.navigationBarShown(activity) })
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, device.onMain { activity.requestedOrientation })
    }

    // a play from the list in the turn the player closed to it, before the stopped session lets M4's controller go,
    // opens a new playlist instead of landing on the stopping session, whose disconnect then closed M4
    @Test
    fun playingRightAfterClosingToTheListOpensANewPlaylist() = play { activity ->
        val stopped = device.onMain { activity.playback.controller }
        val clip = device.onMain { activity.playback.url }
        device.onMain {
            activity.playback.stop()
            activity.closePlayer(exitApp = false)
            activity.play(clip, listOf(clip))
        }
        device.waitFor("playing again", { "${activity.playback.controller?.playerError}" }) {
            activity.playback.controller.let { it != null && it !== stopped && it.isPlaying }
        }
        assertTrue("the player shows", device.onMain { activity.playerShown })
        assertFalse("M4 stays open", device.onMain { closedM4(activity) })
    }
}
