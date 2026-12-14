package com.prettygoodcomputing.m4.player

import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Audio Effects on a device's own audio: a minute of silence plays in Normalize. From Android 9 the device's
 * DynamicsProcessing attaches to the player's audio session and is switched on with the player at full volume; the
 * emulators attach it with `-noaudio` too (measured 2026-12-14 on API 36: 2 channels). Before Android 9 no effect is
 * tried and the file plays at the media volume.
 */
@RunWith(AndroidJUnit4::class)
class AudioEffectsTest {
    private val device = DeviceSupport()
    private lateinit var url: String
    private lateinit var effects: EffectsPlayer

    @Before
    fun setUp() {
        device.grantPermissions()
        url = device.clip("silence-1min.mp4", "effects.mp4")
        effects = EffectsPlayer(device, mediaVolume = 1f)
    }

    @After
    fun tearDown() {
        try {
            effects.release(url)
        } finally {
            device.stopServiceAndDeleteClips()
        }
    }

    @Test
    @Covers(239)
    fun androidNineAndLaterPlayThroughTheEffectAndOlderPhonesPlayWithout() {
        effects.play(url, EffectsMode.NORMALIZE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            device.waitFor("the effect on, the player at full volume", effects::state) {
                effects.effects.lastOrNull()?.lastPlan?.enabled == true && effects.player.volume == 1f
            }
            val effect = effects.effects.last()
            assertTrue("the effect's channels ${effect.channelReads}", effect.channelReads.first().second > 0)
            device.waitFor("Normalize's +31 dB once the fade is done", effects::state) {
                effect.lastPlan?.postGainDb == AudioEffectSettings.NORMALIZE_POST_GAIN_DB
            }
        } else {
            device.waitFor("faded in to the media volume", effects::state) { effects.player.volume == 1f }
            SystemClock.sleep(SETTLE_MS)
            assertEquals("no effect tried", 0, effects.attachTries)
            assertEquals(1f, device.onMain { effects.player.volume })
            assertTrue(device.onMain { effects.player.isPlaying })
        }
    }

    private companion object {
        const val SETTLE_MS = 500L
    }
}
