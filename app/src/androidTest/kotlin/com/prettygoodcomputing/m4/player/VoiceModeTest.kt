package com.prettygoodcomputing.m4.player

import android.util.Log
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.store.FolderUrls
import com.prettygoodcomputing.m4.testing.Covers
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Voice mode through the device's own AAC decoder and Media3's own audio sink: a 5.1 clip with its centre loudest, the
 * samples kept before and after the voice processor from the first one on. A decoder that hands over fewer than 6
 * channels must leave the processor out; the channel count is logged.
 */
@RunWith(AndroidJUnit4::class)
class VoiceModeTest {
    private val device = DeviceSupport()
    private lateinit var url: String
    private var release: () -> Unit = {}

    private class Samples : TeeAudioProcessor.AudioBufferSink {
        private val samples = ShortArray(SAMPLES)
        private var kept = 0

        @Volatile
        var channels = 0
            private set

        @Synchronized
        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: @C.PcmEncoding Int) {
            channels = channelCount
            kept = 0
        }

        @Synchronized
        override fun handleBuffer(buffer: ByteBuffer) {
            while (kept < SAMPLES && buffer.hasRemaining()) samples[kept++] = buffer.short
        }

        @Synchronized
        fun first(): ShortArray = samples.copyOf(kept)
    }

    private val log = M4Application.log
    private val voice = VoiceProcessor(log)
    private val before = Samples()
    private val after = Samples()

    @Before
    fun setUp() {
        device.grantPermissions()
        url = device.clip("voice-5.1-20s.mp4", "voice.mp4")
    }

    @After
    fun tearDown() {
        try {
            release()
        } finally {
            device.stopServiceAndDeleteClips()
        }
    }

    private fun play(mode: EffectsMode) {
        val renderers = ScanSwitchRenderersFactory(device.context, TeeAudioProcessor(before), voice, TeeAudioProcessor(after))
        val effects = EffectsPlayer(device, mediaVolume = 1f, voice, ExoPlayer.Builder(device.context, renderers))
        release = { effects.release(url) }
        effects.play(url, mode)
        Log.i(TAG, "the decoder's channels: ${before.channels}")
    }

    @Test
    @Covers(417)
    fun normalizePlaysTheCentreInFullAndTheOtherFiveAt15PercentFromTheStart() {
        play(EffectsMode.NORMALIZE)
        assertEquals("voice mode from Android 9", AudioEffects.isSupported(), voice.on)
        val input = before.first()
        val output = after.first()
        assertEquals("samples kept", SAMPLES, output.size)
        assertEquals("in the chain for 6 channels only", before.channels == 6, voice.isActive)
        if (before.channels != 6 || !AudioEffects.isSupported()) {
            assertArrayEquals(input, output)
            return
        }
        val levels = (0 until 6).map { channel -> input.filterIndexed { i, _ -> i % 6 == channel }.sumOf { it.toLong() * it } }
        assertEquals("the centre is the loudest: $levels", 2, levels.indexOf(levels.max()))
        assertTrue("every channel sounds: $levels", levels.all { it > 0 })
        val expected = ShortArray(SAMPLES) { if (it % 6 == 2) input[it] else Math.round(input[it] * 0.15f).toShort() }
        assertArrayEquals(expected, output)
    }

    @Test
    @Covers(417)
    fun withAudioEffectsOffEverySampleIsUnchanged() {
        play(EffectsMode.OFF)
        assertFalse("voice mode off", voice.on)
        assertEquals("in the chain for 6 channels only", before.channels == 6, voice.isActive)
        val output = after.first()
        assertEquals("samples kept", SAMPLES, output.size)
        assertArrayEquals(before.first(), output)
    }

    @Test
    @Covers(417)
    fun theEnginesOwnPlayerRunsTheSoundThroughItsVoiceProcessor() {
        val logged = CopyOnWriteArrayList<String>()
        val log = M4Log({ _, tag, message, _ -> logged += "$tag $message" }, true, ErrorReporter { _, _ -> }, { 0L })
        val voice = VoiceProcessor(log)
        val folder = FolderUrls.parseSelectedFolder(url)
        val engine = device.onMain {
            PlayerEngine(
                device.context,
                M4Application.fileItems,
                M4Application.folderSettings,
                resolve = { it },
                log = log,
                endCloser = PlaylistEndCloser(ClockTimers()) {},
                voice = voice,
            )
        }
        release = {
            device.onMain { engine.release() }
            M4Application.folderSettings.setAudioEffectsMode(folder, EffectsMode.OFF)
        }
        M4Application.folderSettings.setAudioEffectsMode(folder, EffectsMode.LOUD)
        device.onMain { engine.open(url, listOf(url)) }
        device.waitFor("playing") { engine.player.isPlaying && engine.player.currentPosition > 0 }
        val formats = logged.filter { it.startsWith("VoiceProcessor onConfigure()") }
        assertTrue("the decoder's format logged: $formats", formats.isNotEmpty())
        assertEquals("$formats", formats.last().contains("channels = 6"), voice.isActive)
        assertEquals("voice mode from Android 9", AudioEffects.isSupported(), voice.on)
    }

    private companion object {
        const val TAG = "VoiceModeTest"

        // under a second of either 6 or 2 channels at 48 kHz
        const val SAMPLES = 48_000
    }
}
