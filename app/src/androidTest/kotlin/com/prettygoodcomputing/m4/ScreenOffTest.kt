package com.prettygoodcomputing.m4

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.UiDevice
import com.prettygoodcomputing.m4.folders.FoldersActivity
import com.prettygoodcomputing.m4.player.DeviceSupport
import com.prettygoodcomputing.m4.settings.SettingsActivity
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The screen put to sleep on a device closes M4 with its task: from the list, the blank screen (as K4's screen-off
 * receiver), Settings and Folders. A file pushed to the background plays on. The blank screen mutes the music stream, so
 * its volume is put back, and the screen is woken and unlocked afterwards. The clip is a minute of silence.
 */
@RunWith(AndroidJUnit4::class)
class ScreenOffTest {
    private val device = DeviceSupport()
    private val ui = UiDevice.getInstance(device.instrumentation)
    private val audio = device.context.getSystemService(AudioManager::class.java)
    private val volumeBefore = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    @Before
    fun prepareDevice() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
        wakeAndUnlock()
    }

    @After
    fun putBack() {
        try {
            wakeAndUnlock()
            device.stopServiceAndDeleteClips()
        } finally {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, volumeBefore, 0)
        }
    }

    private fun wakeAndUnlock() {
        ui.wakeUp()
        device.shell("wm dismiss-keyguard")
    }

    private fun sleepAndWaitForM4ToClose(activity: MainActivity) {
        ui.sleep()
        device.waitFor("M4 to close", { "finishing ${activity.isFinishing}, screen on ${ui.isScreenOn}" }) {
            activity.isFinishing || activity.isDestroyed
        }
        device.waitFor("M4's task to go", { "${m4Tasks()} left" }) { m4Tasks() == 0 }
    }

    private fun m4Tasks(): Int = device.context.getSystemService(ActivityManager::class.java).appTasks
        .count { task -> runCatching { task.taskInfo?.baseActivity?.className }.getOrNull() == MainActivity::class.java.name }

    private fun assertClosesFromBehind(screen: Class<out Activity>) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.startActivity(Intent(activity, screen)) }
            device.waitFor("the list to stop behind ${screen.simpleName}") {
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            }
            sleepAndWaitForM4ToClose(activity)
        }
    }

    @Test
    @Covers(296)
    fun theScreenTurningOffInTheListClosesM4() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            sleepAndWaitForM4ToClose(activity)
        }
    }

    @Test
    @Covers(296)
    fun theScreenTurningOffWhileTheBlankScreenShowsClosesM4() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.showBlankScreen() }
            device.waitFor("the blank screen") { activity.blankScreen.isShown }

            sleepAndWaitForM4ToClose(activity)
        }
    }

    @Test
    @Covers(296)
    fun theScreenTurningOffInSettingsClosesM4() = assertClosesFromBehind(SettingsActivity::class.java)

    @Test
    @Covers(296)
    fun theScreenTurningOffInFoldersClosesM4() = assertClosesFromBehind(FoldersActivity::class.java)

    @Test
    @Covers(296)
    fun aFilePushedToTheBackgroundPlaysOnWithTheScreenOff() {
        val long = device.clip("silence-1min.mp4", "long.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(long, listOf(long)) }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }
            device.waitFor("the media notification") { device.platformToken() != null }
            device.onMain { activity.pushToBackground() }
            ui.sleep()
            device.waitFor("M4 to close") { activity.isDestroyed }

            val before = position(long)
            SystemClock.sleep(PAST_THE_SERVICE_STOP_MS)
            assertTrue("the service still runs", device.serviceRunning())
            device.waitFor("the file to play on", { "from $before, at ${position(long)}" }) { position(long) > before + 2_000 }
        }
    }

    private fun position(url: String): Long = M4Application.fileItems[url].position

    private companion object {
        const val PAST_THE_SERVICE_STOP_MS = 4_000L
    }
}
