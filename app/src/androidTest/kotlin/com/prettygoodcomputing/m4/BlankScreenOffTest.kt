package com.prettygoodcomputing.m4

import android.media.AudioManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.UiDevice
import com.prettygoodcomputing.m4.player.DeviceSupport
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The blank screen on a device: the screen put to sleep while it shows closes M4, as K4's screen-off receiver. The
 * blank screen mutes the music stream, so its volume is put back, and the screen is woken and unlocked afterwards.
 */
@RunWith(AndroidJUnit4::class)
class BlankScreenOffTest {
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

    @Test
    @Covers(296)
    fun theScreenTurningOffWhileTheBlankScreenShowsClosesM4() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.showBlankScreen() }
            device.waitFor("the blank screen") { activity.blankScreen.isShown }

            ui.sleep()
            device.waitFor("M4 to close", { "finishing ${activity.isFinishing}, screen on ${ui.isScreenOn}" }) {
                activity.isFinishing || activity.isDestroyed
            }
        }
    }
}
