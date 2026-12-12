package com.prettygoodcomputing.m4.player

import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.SystemClock
import androidx.core.os.bundleOf
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.MainActivity
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A car's or Bluetooth device's buttons on a device, sent as Android sends them, through a platform controller on M4's
 * session (the media notification's token), which M4 counts as outside, with repeat and shuffle as MediaControllerCompat
 * sends them: with a playlist pushed to the background, Next
 * seeks forward, Previous and rewind seek back, and fast forward, repeat and shuffle play the next file; with M4's
 * player open, repeat toggles the screen's brightness (only from 08:00 to 21:59, the hour set by the test) and shuffle
 * plays the next file. "Modify system settings" is granted through app ops; the brightness, its mode and the access are
 * put back after. The clips are a minute of silence.
 */
@RunWith(AndroidJUnit4::class)
class CarButtonsTest {
    private val device = DeviceSupport()
    private val context = device.context
    private val packageName = context.packageName
    private var brightness = ""
    private var mode = ""
    private var access = ""

    @Before
    fun prepareDevice() {
        device.grantPermissions()
        device.markFullScreenHintSeen()
        brightness = device.shell("settings get system screen_brightness").trim()
        mode = device.shell("settings get system screen_brightness_mode").trim()
        access = writeSettingsAccess()
    }

    // a pushed file must not play on into the next case
    @After
    fun putBack() {
        try {
            device.stopServiceAndDeleteClips()
            device.waitFor("the service to stop") { !device.serviceRunning() && device.mediaNotifications().isEmpty() }
        } finally {
            if (access.isNotEmpty()) device.shell("appops set $packageName WRITE_SETTINGS $access")
            if (brightness.toIntOrNull() != null) device.shell("settings put system screen_brightness $brightness")
            if (mode.toIntOrNull() != null) device.shell("settings put system screen_brightness_mode $mode")
        }
    }

    private fun writeSettingsAccess(): String {
        val found = device.shell("appops get $packageName WRITE_SETTINGS").lines()
            .firstOrNull { it.trim().startsWith("WRITE_SETTINGS:") }
            ?.substringAfter(":")?.substringBefore(";")?.trim()
        return found.takeIf { it in APP_OP_MODES } ?: "default"
    }

    // MediaControllerCompat's setRepeatMode and setShuffleMode, as a car or a Bluetooth device's controller sends them
    private fun setRepeatMode(controller: MediaController, mode: Int) = controller.transportControls.sendCustomAction(
        "android.support.v4.media.session.action.SET_REPEAT_MODE",
        bundleOf("android.support.v4.media.session.action.ARGUMENT_REPEAT_MODE" to mode),
    )

    private fun setShuffleMode(controller: MediaController, mode: Int) = controller.transportControls.sendCustomAction(
        "android.support.v4.media.session.action.SET_SHUFFLE_MODE",
        bundleOf("android.support.v4.media.session.action.ARGUMENT_SHUFFLE_MODE" to mode),
    )

    private fun readBrightness(): Int? = device.shell("settings get system screen_brightness").trim().toIntOrNull()

    private fun outside(): MediaController = device.onMain { MediaController(context, device.platformToken()!!) }

    private fun title(controller: MediaController): String? =
        controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)

    // the session's position, carried on from its last update at its speed
    private fun position(controller: MediaController): Long {
        val state = controller.playbackState ?: return -1L
        if (state.state != PlaybackState.STATE_PLAYING) return state.position
        return state.position + ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
    }

    private fun waitForTitle(controller: MediaController, title: String) =
        device.waitFor("$title to play", { "on ${title(controller)}, ${controller.playbackState}" }) {
            title(controller) == title && controller.playbackState?.state == PlaybackState.STATE_PLAYING
        }

    private fun seeks(controller: MediaController, press: () -> Unit, forward: Boolean) {
        val readAt = SystemClock.elapsedRealtime()
        val from = device.onMain { position(controller) }
        device.onMain(press)
        when (forward) {
            true -> {
                device.waitFor("a seek forward", { "at ${position(controller)} from $from" }) {
                    position(controller) >= from + SEEK_FORWARD_AT_LEAST
                }
                assertTrue("a seek, not playback", SystemClock.elapsedRealtime() - readAt < SEEK_FORWARD_AT_LEAST / 2)
            }
            false -> device.waitFor("a seek back", { "at ${position(controller)} from $from" }) {
                position(controller) <= from - SEEK_BACK_AT_LEAST
            }
        }
    }

    // played from M4's list and pushed, so M4 closes
    private fun pushed(url: String, files: List<String>) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.play(url, files) }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }
            device.waitFor("the media notification") { device.platformToken() != null }
            device.onMain { activity.pushToBackground() }
            device.waitFor("M4 to close") { activity.isDestroyed }
        }
        assertTrue("pushed", device.onMain { PlaybackService.running?.isPushed == true })
    }

    @Test
    @Covers(250, 254, 255)
    fun inTheBackgroundNextAndPreviousSeekAndFastForwardRepeatAndShufflePlayTheNextFile() {
        val files = listOf("a", "b", "c", "d").map { device.clip("silence-1min.mp4", "$it.mp4") }
        pushed(files[0], files)
        val car = outside()
        waitForTitle(car, "a")

        seeks(car, { car.transportControls.skipToNext() }, forward = true)
        seeks(car, { car.transportControls.skipToNext() }, forward = true)
        seeks(car, { car.transportControls.skipToPrevious() }, forward = false)
        seeks(car, { car.transportControls.rewind() }, forward = false)
        assertEquals("seeks stay on the file", "a", device.onMain { title(car) })

        device.onMain { car.transportControls.fastForward() }
        waitForTitle(car, "b")
        device.onMain { setRepeatMode(car, REPEAT_MODE_ONE) }
        waitForTitle(car, "c")
        device.onMain { setShuffleMode(car, SHUFFLE_MODE_ALL) }
        waitForTitle(car, "d")
        assertTrue("still pushed", device.onMain { PlaybackService.running?.isPushed == true })
    }

    @Test
    @Covers(254, 255, 257)
    fun withThePlayerOpenRepeatTogglesTheBrightnessAndShufflePlaysTheNextFile() {
        device.shell("settings put system screen_brightness_mode 0")
        device.shell("appops set $packageName WRITE_SETTINGS allow")
        device.shell("settings put system screen_brightness 102")
        device.waitFor("brightness 102", { "brightness ${readBrightness()}" }) { readBrightness() == 102 }
        val first = device.clip("silence-1min.mp4", "first.mp4")
        val second = device.clip("silence-1min.mp4", "second.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            device.onMain { activity.brightness.hourOfDay = { 12 } }
            device.onMain { activity.play(first, listOf(first, second)) }
            device.waitFor("playing", { "${activity.playback.controller?.playerError}" }) {
                activity.playback.controller?.isPlaying == true
            }
            device.waitFor("the media notification") { device.platformToken() != null }
            val car = outside()
            waitForTitle(car, "first")

            device.onMain { setRepeatMode(car, REPEAT_MODE_ALL) }
            device.waitFor("one step dimmer", { "brightness ${readBrightness()}" }) { readBrightness() == 26 }
            device.onMain { setRepeatMode(car, REPEAT_MODE_ONE) }
            device.waitFor("the dimmest step", { "brightness ${readBrightness()}" }) { readBrightness() == 13 }
            device.onMain { setRepeatMode(car, REPEAT_MODE_NONE) }
            device.waitFor("from below 26 to 255", { "brightness ${readBrightness()}" }) { readBrightness() == 255 }
            assertEquals("repeat played no other file", first, device.onMain { activity.playback.url })

            device.onMain { setShuffleMode(car, SHUFFLE_MODE_ALL) }
            device.waitFor("the next file", { activity.playback.url }) { activity.playback.url == second }
            assertTrue("the player still shows", device.onMain { activity.playerShown && !activity.isFinishing })
            assertEquals(255, readBrightness())
        }
    }

    private companion object {
        const val SEEK_FORWARD_AT_LEAST = 8_000L
        const val SEEK_BACK_AT_LEAST = 5_000L
        // PlaybackStateCompat's
        const val REPEAT_MODE_NONE = 0
        const val REPEAT_MODE_ONE = 1
        const val REPEAT_MODE_ALL = 2
        const val SHUFFLE_MODE_ALL = 1
        val APP_OP_MODES = setOf("allow", "ignore", "deny", "default", "foreground")
    }
}
