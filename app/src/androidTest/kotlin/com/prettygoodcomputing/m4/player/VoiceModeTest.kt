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
 * samples kept before and after the voice processor from the first one on, and the plans the device's effect was sent
 * at moves to a mono clip and back. A decoder that hands over fewer than 6 channels must leave the processor out and the
 * effect as for any other sound; the channel count is logged.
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
    fun normalizePlaysTheCentreInFullAndTheOtherFiveAt5PercentFromTheStart() {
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
        val expected = ShortArray(SAMPLES) { if (it % 6 == 2) input[it] else Math.round(input[it] * 0.05f).toShort() }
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
    fun the51ClipCompressesGentlyAndTheMonoOneAsBeforeAtEveryMoveBetweenThem() {
        val mono = device.clip("silence-1min.mp4", "mono.mp4")
        val renderers = ScanSwitchRenderersFactory(device.context, TeeAudioProcessor(before), voice)
        val effects = EffectsPlayer(device, mediaVolume = 1f, voice, ExoPlayer.Builder(device.context, renderers))
        release = { effects.release(url, mono) }
        effects.play(url, EffectsMode.NORMALIZE, listOf(url, mono))
        if (!AudioEffects.isSupported()) {
            assertEquals("no effect tried", 0, effects.attachTries)
            return
        }
        val (ratio51, gain51) = if (before.channels == 6) 3f to 26.7f else 5.5f to 31f
        fun waitForPlan(what: String, file: String, ratio: Float, gainDb: Float) = device.waitFor(what, { "${effects.state()}, ${effects.effects.lastOrNull()?.lastPlan}" }) {
            val plan = effects.effects.lastOrNull()?.lastPlan
            effects.engine.url == file && effects.player.isPlaying && plan?.compressor?.ratio == ratio && plan.postGainDb == gainDb
        }
        waitForPlan("the 5.1 clip", url, ratio51, gain51)
        device.onMain { effects.engine.playNext() }
        waitForPlan("a move to the mono clip", mono, 5.5f, 31f)
        device.onMain { effects.engine.playPrevious() }
        waitForPlan("a move back to the 5.1 clip", url, ratio51, gain51)
        device.onMain { effects.player.seekTo(NEAR_END_MS) }
        waitForPlan("the 5.1 clip flowing into the mono one", mono, 5.5f, 31f)

        val plans = effects.effects.single().plans
        assertTrue("never off once on: $plans", plans.dropWhile { !it.enabled }.all { it.enabled })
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
        const val NEAR_END_MS = 18_000L
    }
}
