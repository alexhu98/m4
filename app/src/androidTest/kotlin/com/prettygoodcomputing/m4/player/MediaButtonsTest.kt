package com.prettygoodcomputing.m4.player

import android.view.KeyEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.UiDevice
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Media keys pressed on a device while M4 is in front, as a wired headset or keyboard sends them: in the player they
 * reach the session, where Next seeks forward, Previous seeks back and fast forward plays the next file; in the list,
 * with no session running, the screen takes them, and Stop closes M4. The clips are a minute of silence.
 */
@RunWith(AndroidJUnit4::class)
class MediaButtonsTest {
    private val device = DeviceSupport()
    private val keys = UiDevice.getInstance(device.instrumentation)

    @Before
    fun prepareDevice() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
    }

    @After
    fun stopServiceAndDeleteClips() = device.stopServiceAndDeleteClips()

    // on the main thread
    private fun position(activity: MainActivity): Long = activity.playback.controller?.currentPosition ?: 0L

    @Test
    @Covers(251)
    fun inThePlayerNextSeeksForwardPreviousSeeksBackAndFastForwardPlaysTheNextFile() {
        val first = device.clip("silence-1min.mp4", "first.mp4")
        val second = device.clip("silence-1min.mp4", "second.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(first, listOf(first, second)) }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }

            val start = device.onMain { position(activity) }
            keys.pressKeyCode(KeyEvent.KEYCODE_MEDIA_NEXT)
            device.waitFor("a seek forward", { "at ${position(activity)} from $start" }) {
                position(activity) >= start + SEEK_FORWARD_AT_LEAST
            }
            assertEquals(first, device.onMain { activity.playback.url })

            val forward = device.onMain { position(activity) }
            keys.pressKeyCode(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            device.waitFor("a seek back", { "at ${position(activity)} from $forward" }) {
                position(activity) <= forward - SEEK_BACK_AT_LEAST
            }
            assertEquals(first, device.onMain { activity.playback.url })

            keys.pressKeyCode(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            device.waitFor("the next file", { activity.playback.url }) { activity.playback.url == second }
            assertFalse("the player still shows", device.onMain { !activity.playerShown || activity.isFinishing })
        }
    }

    @Test
    @Covers(251)
    fun inTheListNextDoesNothingAndStopClosesM4() {
        device.waitFor("an earlier test's service to shut") { !device.serviceRunning() }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.waitFor("the list to take the keys") { activity.hasWindowFocus() }
            keys.pressKeyCode(KeyEvent.KEYCODE_MEDIA_NEXT)
            keys.pressKeyCode(KeyEvent.KEYCODE_MEDIA_PAUSE)
            device.instrumentation.waitForIdleSync()
            assertFalse("M4 stays open", device.onMain { activity.isFinishing || activity.playerShown })
            assertFalse("no service started", device.serviceRunning())

            keys.pressKeyCode(KeyEvent.KEYCODE_MEDIA_STOP)
            device.waitFor("M4 to close") { activity.isFinishing || activity.isDestroyed }
        }
    }

    private companion object {
        // a minute-long file seeks 9 s forward and 8 s back (PlaybackRules); the clip plays on meanwhile
        const val SEEK_FORWARD_AT_LEAST = 8_000L
        const val SEEK_BACK_AT_LEAST = 5_000L
    }
}
