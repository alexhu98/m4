package com.prettygoodcomputing.m4.player

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.testing.Covers
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Audio Effects on a phone's own audio path, for the phase end: run with `-e realPhone true` on Android 9 or later.
 * The hold plays a minute of silence at the quiet volume in Normalize and checks the player stays silent until the
 * effect has been on for 100 ms. The output change asks for wired headphones (or a Bluetooth headset) to be plugged in
 * or connected while it waits, then checks the effect's channel count was read again 500 ms after the change, and that
 * the effect was rebuilt 100 ms later with the new count only if the count changed; a phone whose output stays stereo
 * rebuilds nothing, which passes.
 */
@RunWith(AndroidJUnit4::class)
class RealPhoneAudioEffectsTest {
    private val device = DeviceSupport()
    private lateinit var url: String
    private var effects: EffectsPlayer? = null

    @Before
    fun setUp() {
        assumeTrue("a real-phone test, run with -e realPhone true", InstrumentationRegistry.getArguments().getString("realPhone") == "true")
        assumeTrue("Audio Effects need Android 9", AudioEffects.isSupported())
        device.grantPermissions()
        url = device.clip("silence-1min.mp4", "effects.mp4")
    }

    @After
    fun tearDown() {
        try {
            effects?.release(url)
        } finally {
            device.stopServiceAndDeleteClips()
        }
    }

    @Test
    @Covers(237)
    fun theQuietVolumeIsHeldSilentUntilTheEffectHasBeenOn100ms() {
        val effects = EffectsPlayer(device, mediaVolume = QUIET_VOLUME).also { effects = it }
        effects.play(url, EffectsMode.NORMALIZE)
        device.waitFor("the effect on and settled", effects::state) { effects.player.volume == 1f }
        val effect = effects.effects.last()
        val enabledAt = checkNotNull(effect.enabledAt) { "the effect never switched on" }
        val firstSound = effects.volumes.first { it.second > 0f }.first
        assertTrue(
            "sound at $firstSound, the effect on at $enabledAt; volumes ${effects.volumes}",
            firstSound >= enabledAt + AudioEffects.EFFECT_SETTLE_DELAY - TIMER_SLACK_MS,
        )
    }

    @Test
    @Covers(238)
    fun anOutputChangeChecksTheChannelsAndRebuildsTheEffectOnlyIfTheyChanged() {
        val effects = EffectsPlayer(device, mediaVolume = 1f).also { effects = it }
        effects.play(url, EffectsMode.NORMALIZE)
        device.waitFor("the effect on", effects::state) { effects.effects.lastOrNull()?.lastPlan?.enabled == true }
        val first = effects.effects.last()
        val attachedChannels = first.channelReads.first().second

        val changes = CopyOnWriteArrayList<Long>()
        val audioManager = device.context.getSystemService(AudioManager::class.java)
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                changes += SystemClock.elapsedRealtime()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                changes += SystemClock.elapsedRealtime()
            }
        }
        audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        try {
            SystemClock.sleep(REGISTER_SETTLE_MS)
            val asked = SystemClock.elapsedRealtime()
            Log.i(TAG, "plug in wired headphones or connect a Bluetooth headset now")
            val end = asked + PHONE_WAIT_MS
            while (changes.none { it > asked }) {
                if (SystemClock.elapsedRealtime() > end) {
                    throw AssertionError("no output change in ${PHONE_WAIT_MS / 1000} s: plug in wired headphones or connect a headset")
                }
                SystemClock.sleep(100)
            }
            SystemClock.sleep(CHECK_WAIT_MS)
            val changed = changes.last { it > asked }
            val check = first.channelReads.firstOrNull { it.first >= changed + AudioEffects.ROUTE_SETTLE_DELAY - TIMER_SLACK_MS }
                ?: throw AssertionError("no channel check after the change at $changed: ${first.channelReads}")
            assertTrue("checked at ${check.first}, the change at $changed", check.first - changed < AudioEffects.ROUTE_SETTLE_DELAY + LATE_MS)
            val rebuilt = effects.effects.drop(1)
            if (check.second == attachedChannels) {
                assertTrue("the same $attachedChannels channels keep the effect: ${rebuilt.size} rebuilt", rebuilt.isEmpty())
            } else {
                val second = rebuilt.firstOrNull() ?: throw AssertionError("$attachedChannels -> ${check.second} channels rebuilt nothing")
                assertTrue("rebuilt at ${second.createdAt}, checked at ${check.first}", second.createdAt >= check.first + AudioEffects.EFFECT_SETTLE_DELAY)
                assertEquals("the rebuilt effect's channels", check.second, second.channelReads.first().second)
            }
        } finally {
            audioManager.unregisterAudioDeviceCallback(callback)
        }
    }

    private companion object {
        const val TAG = "RealPhoneAudioEffects"
        const val QUIET_VOLUME = 0.05f
        const val REGISTER_SETTLE_MS = 1_000L
        const val PHONE_WAIT_MS = 60_000L
        const val CHECK_WAIT_MS = 2_000L
        const val LATE_MS = 400L

        // a timer starts a moment before the time the test reads: the settle's before the plan is sent, the channel
        // check's before this test's own device callback
        const val TIMER_SLACK_MS = 5L
    }
}
