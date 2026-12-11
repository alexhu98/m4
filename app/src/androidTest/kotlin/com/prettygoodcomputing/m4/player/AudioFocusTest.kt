package com.prettygoodcomputing.m4.player

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The audio focus on a device: MainActivity's controller plays a minute of silence, and the test takes the focus with
 * its own request, as another app would: for good, for a call and for directions that would duck. Android hands the
 * loss to M4's own listener though both run in one process. A refused focus comes from the app op Android checks
 * before granting it, allowed again after the case, as an op left at its default refuses too. Unplugged headphones
 * can only be tried on a phone, as only the system can send that broadcast: run with `-e realPhone true`.
 */
@RunWith(AndroidJUnit4::class)
class AudioFocusTest {
    private val device = DeviceSupport()
    private val context = device.context
    private val audioManager = context.getSystemService(AudioManager::class.java)

    @Before
    fun setUp() {
        device.grantPermissions()
    }

    @After
    fun tearDown() {
        device.stopServiceAndDeleteClips()
    }

    private fun waitFor(what: String, state: () -> String = { "" }, condition: () -> Boolean) = device.waitFor(what, state, condition)

    private fun play(block: (MediaController) -> Unit) {
        val long = device.clip("silence-1min.mp4", "long.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.playback.open(long, listOf(long)) }
            waitFor("the controller to connect") { activity.playback.controller != null }
            val controller = device.onMain { activity.playback.controller!! }
            waitFor("playing", { state(controller) }) { controller.isPlaying }
            block(controller)
        }
    }

    private fun state(controller: MediaController) =
        "state ${controller.playbackState}, playWhenReady ${controller.playWhenReady}, error ${controller.playerError}"

    // another app's request, given back whatever happens
    private fun <T> holdingFocus(gain: Int, usage: Int, block: () -> T): T {
        val request = AudioFocusRequest.Builder(gain)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).build())
            .setOnAudioFocusChangeListener {}
            .build()
        try {
            assertEquals("the test's focus", AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audioManager.requestAudioFocus(request))
            return block()
        } finally {
            audioManager.abandonAudioFocusRequest(request)
        }
    }

    @Test
    @Covers(228)
    fun anotherAppTakingTheSoundForGoodStopsPlayback() {
        play { controller ->
            holdingFocus(AudioManager.AUDIOFOCUS_GAIN, AudioAttributes.USAGE_MEDIA) {
                waitFor("paused by the loss", { state(controller) }) { !controller.playWhenReady }
                waitFor("K4's stopped state: the idle notification in the foreground (P4-D48)") {
                    device.idleNotification() != null && device.playingNotification() == null && device.serviceInForeground()
                }
            }
            SystemClock.sleep(SETTLE_MS)
            assertFalse("the sound coming back resumes nothing", device.onMain { controller.playWhenReady })
            assertEquals(Player.STATE_READY, device.onMain { controller.playbackState })
        }
    }

    @Test
    @Covers(229)
    fun aCallOrDirectionsPauseAndPlaybackResumesWhenTheSoundComesBack() {
        play { controller ->
            holdingFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, AudioAttributes.USAGE_VOICE_COMMUNICATION) {
                waitFor("paused by the call", { state(controller) }) { !controller.playWhenReady }
            }
            waitFor("playing again after the call", { state(controller) }) { controller.isPlaying }

            holdingFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE) {
                waitFor("paused by the directions", { state(controller) }) { !controller.playWhenReady }
            }
            waitFor("playing again after the directions", { state(controller) }) { controller.isPlaying }
        }
    }

    @Test
    @Covers(230)
    fun aRefusedFocusLeavesNothingPlaying() {
        val long = device.clip("silence-1min.mp4", "long.mp4")
        val packageName = context.packageName
        device.shell("appops set $packageName TAKE_AUDIO_FOCUS ignore")
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var activity: MainActivity
                scenario.onActivity { activity = it }
                device.onMain { activity.playback.open(long, listOf(long)) }
                waitFor("the controller to connect") { activity.playback.controller != null }
                val controller = device.onMain { activity.playback.controller!! }
                waitFor("the file loaded", { state(controller) }) { controller.playbackState == Player.STATE_READY }
                SystemClock.sleep(SETTLE_MS)
                assertFalse(device.onMain { state(controller) }, device.onMain { controller.playWhenReady })
            }
        } finally {
            device.shell("appops set $packageName TAKE_AUDIO_FOCUS allow")
        }
    }

    @Test
    @Covers(231)
    fun onAPhoneUnpluggingTheHeadphonesPauses() {
        assumeTrue("a real-phone test, run with -e realPhone true", InstrumentationRegistry.getArguments().getString("realPhone") == "true")
        play { controller ->
            val end = SystemClock.elapsedRealtime() + PHONE_WAIT_MS
            while (device.onMain { controller.playWhenReady }) {
                if (SystemClock.elapsedRealtime() > end) {
                    throw AssertionError("still playing ${PHONE_WAIT_MS / 1000} s on: unplug the headphones or turn off the headset")
                }
                SystemClock.sleep(100)
            }
        }
    }

    private companion object {
        const val SETTLE_MS = 2_000L
        const val PHONE_WAIT_MS = 60_000L
    }
}
