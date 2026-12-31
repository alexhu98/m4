package com.prettygoodcomputing.m4.player

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper.run
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderUrls
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.AudioDeviceInfoBuilder

/**
 * The engine's Audio Effects on Robolectric: Media3's fake renderers and a fake clock drive the player, the fade's steps
 * and the effect's timers, and a fake effect stands in for DynamicsProcessing, so its channel count can change. The
 * 16 min clip has no sound track, so the audio output made and the sound starting are sent to the player's analytics as
 * its audio sink would.
 * Every volume the player takes is recorded with the fake clock's time.
 */
@RunWith(RobolectricTestRunner::class)
class AudioEffectsEngineTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = shadowOf(context.getSystemService(AudioManager::class.java))
    private val stores = SharedPreferencesStores(context)
    private val files = FileItemStore(stores, { 1_000L })
    private val settings = FolderSettings(stores)
    private val clock = FakeClock(10_000L, true)
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val renderers = RenderersFactory { handler, video, audio, _, _ ->
        val clockHandler = clock.createHandler(handler.looper, null)
        arrayOf(FakeVideoRenderer(clockHandler, video), FakeAudioRenderer(clockHandler, audio))
    }

    // TimeProfile.mediaVolume
    private var mediaVolume = 1f

    // the output's channel count the fake effect reports
    private var outputChannels = 2
    private var channelReadFails = false
    private var attachFails = 0
    private val effects = mutableListOf<FakeDynamics>()
    private val volumes = mutableListOf<Pair<Long, Float>>()

    // the effect's plans and the player's volumes in the order they came
    private val events = mutableListOf<String>()

    // voice mode as each effect was made and released
    private val voiceAtRebuild = mutableListOf<Boolean>()
    private val voice = VoiceProcessor(log)
    private val soundStarts = mutableListOf<Long>()
    private lateinit var engine: PlayerEngine
    private val player get() = engine.player

    private inner class FakeDynamics(val audioSessionId: Int) : AudioEffects.Dynamics {
        val createdAt = clock.elapsedRealtime()
        val plans = mutableListOf<Pair<Long, AudioEffectSettings.Plan>>()
        var released = false

        override val channelCount: Int
            get() = if (channelReadFails) throw IllegalStateException("AudioEffect: set/get parameter error") else outputChannels

        override fun apply(plan: AudioEffectSettings.Plan) {
            plans += clock.elapsedRealtime() to plan
            events += "effect ${if (plan.enabled) "on" else "off"}"
        }

        override fun release() {
            released = true
            voiceAtRebuild += voice.on
        }

        val enabledAt: Long? get() = plans.firstOrNull { it.second.enabled }?.first

        val lastPlan: AudioEffectSettings.Plan? get() = plans.lastOrNull()?.second
    }

    private fun newEngine(supported: Boolean = true) {
        engine = PlayerEngine(
            context,
            files,
            settings,
            resolve = { it },
            log = log,
            endCloser = PlaylistEndCloser(FakeTimers()) {},
            timers = ClockTimers(clock, Looper.getMainLooper()),
            elapsedRealtime = clock::elapsedRealtime,
            voice = voice,
            builder = ExoPlayer.Builder(context, renderers).setClock(clock),
            mediaVolume = { mediaVolume },
            effectsSupported = supported,
            newDynamics = {
                voiceAtRebuild += voice.on
                if (attachFails > 0) {
                    attachFails--
                    throw RuntimeException("AudioEffect: attach failed")
                }
                FakeDynamics(it).also { effect -> effects += effect }
            },
        )
        player.addListener(object : Player.Listener {
            override fun onVolumeChanged(volume: Float) {
                volumes += clock.elapsedRealtime() to volume
                events += "volume $volume"
            }
        })
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
                soundStarts += clock.elapsedRealtime()
            }
        })
    }

    @After
    fun releaseEngine() {
        if (::engine.isInitialized) engine.release()
    }

    private fun long(name: String): String {
        val file = File(folder.root, name)
        javaClass.getResourceAsStream("/clips/long-16min.mp4")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file).toString()
    }

    // a file link's folder is the link itself (FolderUrls.parseSelectedFolder), so each clip has its own mode
    private fun setMode(url: String, mode: EffectsMode) = settings.setAudioEffectsMode(FolderUrls.parseSelectedFolder(url), mode)

    private fun runMainLooperUntil(condition: () -> Boolean) = RobolectricUtil.runMainLooperUntil { condition() }

    private fun runFor(millis: Long) {
        val end = clock.elapsedRealtime() + millis
        runMainLooperUntil { clock.elapsedRealtime() >= end }
    }

    // the audio sink's first advancing position after a resume or a move to another file; the analytics may hand it on
    // later on the clock, so it returns when the listeners had it
    private fun soundStarts(): Long {
        val count = soundStarts.size
        player.analyticsCollector.onAudioPositionAdvancing(clock.currentTimeMillis())
        runMainLooperUntil { soundStarts.size > count }
        return soundStarts.last()
    }

    // the audio sink's output for a file's sound, made before the sound starts
    private fun outputMade(channelConfig: Int, encoding: Int = C.ENCODING_PCM_16BIT) {
        player.analyticsCollector.onAudioTrackInitialized(AudioSink.AudioTrackConfig(encoding, 48_000, channelConfig, false, false, 96_000))
    }

    private fun assertCompresses(ratio: Float, postGainDb: Float, plan: AudioEffectSettings.Plan?) {
        assertEquals("ratio", ratio, plan!!.compressor.ratio)
        assertEquals("gain", postGainDb, plan.postGainDb)
        assertTrue("on", plan.enabled)
    }

    private fun playing(vararg urls: String, channelConfig: Int? = null): String {
        engine.open(urls[0], urls.toList())
        run(player).untilState(Player.STATE_READY)
        channelConfig?.let { outputMade(it) }
        soundStarts()
        return urls[0]
    }

    private fun volumesAfter(time: Long) = volumes.filter { it.first > time }.map { it.first - time to it.second }

    // the fade's steps every 20 ms from the sound's start, (t / 200 ms)², and none after full
    private fun assertFadesInFrom(start: Long, to: Float) {
        runMainLooperUntil { volumes.last().second == to && clock.elapsedRealtime() >= start + 200L }
        runFor(100L)
        val expected = (1..10).map { step -> step * 20L to to * (step / 10f) * (step / 10f) }
        val actual = volumesAfter(start)
        assertEquals("steps' times", expected.map { it.first }, actual.map { it.first })
        expected.zip(actual).forEach { (want, got) -> assertEquals("volume at ${want.first} ms", want.second, got.second, 0.0001f) }
    }

    @Test
    @Covers(232)
    fun theVolumeFadesInOver200msFromWhenTheSoundStarts() {
        newEngine()
        val a = long("a.mp4")
        engine.open(a, listOf(a))
        assertEquals("silent from the resume", 0f, player.volume)
        run(player).untilState(Player.STATE_READY)
        runFor(500L)
        assertEquals("silent until the sound starts", 0f, player.volume)
        soundStarts()
        assertFadesInFrom(soundStarts.last(), 1f)

        engine.pause()
        engine.resume()
        assertEquals("a resume fades in again", 0f, player.volume)
        runFor(500L)
        assertEquals("silent until the sound starts", 0f, player.volume)
        assertFadesInFrom(soundStarts(), 1f)
    }

    @Test
    @Covers(232)
    fun movingToAnotherFileWhilePlayingFadesIn() {
        newEngine()
        playing(long("a.mp4"), long("b.mp4"))
        runMainLooperUntil { player.volume == 1f }
        engine.playNext()
        assertEquals("a move to another file fades in", 0f, player.volume)
        runFor(300L)
        assertFadesInFrom(soundStarts(), 1f)
    }

    @Test
    @Covers(233)
    fun quietModePlaysAtTheQuietVolumeAndOtherwiseAtFull() {
        newEngine()
        mediaVolume = 0.05f
        val a = playing(long("a.mp4"))
        assertFadesInFrom(soundStarts.last(), 0.05f)

        mediaVolume = 1f
        engine.pause()
        engine.resume()
        soundStarts()
        runMainLooperUntil { player.volume == 1f }

        mediaVolume = 0.05f
        audio.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals("the focus coming back sets the volume again (P4-D17)", 0.05f, player.volume)
        assertEquals(a, engine.url)
    }

    @Test
    @Covers(233)
    fun theScreenTakingThePlaylistBackSetsTheMediaVolumeAgain() {
        newEngine()
        playing(long("a.mp4"))
        runMainLooperUntil { player.volume == 1f }
        engine.push()
        assertEquals(1f, player.volume)

        mediaVolume = 0.05f
        engine.takeBack()
        assertEquals(0.05f, player.volume)
    }

    @Test
    fun anEffectWhoseChannelsCantBeReadIsLetGoAndTheFilePlaysWithout() {
        newEngine()
        mediaVolume = 0.05f
        channelReadFails = true
        val a = long("a.mp4")
        setMode(a, EffectsMode.NORMALIZE)
        playing(a)
        assertTrue("released", effects.single().released)
        assertFadesInFrom(soundStarts.last(), 0.05f)
    }

    @Test
    @Covers(234)
    fun theFoldersModeIsPlayedAndAChangeAppliesAtOnce() {
        newEngine()
        val a = long("a.mp4")
        val b = long("b.mp4")
        setMode(a, EffectsMode.NORMALIZE)
        playing(a, b)
        val effect = effects.single()
        runMainLooperUntil { player.volume == 1f && effect.lastPlan?.postGainDb == AudioEffectSettings.NORMALIZE_POST_GAIN_DB }
        assertTrue("Normalize's +31 dB at full volume", effect.lastPlan!!.enabled)

        setMode(a, EffectsMode.LOUD)
        runMainLooperUntil { effect.lastPlan?.postGainDb == AudioEffectSettings.LOUD_POST_GAIN_DB }
        assertTrue(effect.lastPlan!!.enabled)

        setMode(a, EffectsMode.OFF)
        runMainLooperUntil { effect.lastPlan?.enabled == false }
        assertEquals(1f, player.volume)

        setMode(a, EffectsMode.LOUD)
        runMainLooperUntil { effect.lastPlan?.enabled == true }
        engine.playNext()
        soundStarts()
        runMainLooperUntil { engine.url == b && effect.lastPlan?.enabled == false && player.volume == 1f }
        assertEquals("the next file's folder is Off", 1, effects.size)
    }

    @Test
    fun withTheEffectOnTheQuietVolumeIsHeldSilentUntilTheEffectHasBeenOn100ms() {
        newEngine()
        mediaVolume = 0.05f
        val a = long("a.mp4")
        setMode(a, EffectsMode.NORMALIZE)
        playing(a)
        val effect = effects.single()
        runMainLooperUntil { player.volume == 1f }
        val enabledAt = checkNotNull(effect.enabledAt)
        val firstSound = volumes.first { it.second > 0f }.first
        assertEquals("silent until the effect settled", enabledAt + AudioEffects.EFFECT_SETTLE_DELAY, firstSound)
        assertEquals("the player at full, the quiet volume off the effect's gain", 1f, player.volume)
        runFor(300L)
        assertEquals(
            AudioEffectSettings.NORMALIZE_POST_GAIN_DB + AudioEffectSettings.toDb(0.05f),
            effect.lastPlan!!.postGainDb,
            0.001f,
        )
    }

    @Test
    fun aChangedChannelCountAfterAnOutputComesRebuildsTheEffect() {
        newEngine()
        val a = long("a.mp4")
        setMode(a, EffectsMode.LOUD)
        playing(a)
        val first = effects.single()
        runMainLooperUntil { first.lastPlan?.enabled == true }

        val headphones = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_WIRED_HEADPHONES).build()
        audio.addOutputDevice(headphones, true)
        runFor(1_000L)
        assertEquals("the same channels keep the effect", 1, effects.size)

        outputChannels = 6
        val unplugged = clock.elapsedRealtime()
        audio.removeOutputDevice(headphones, true)
        runMainLooperUntil { effects.size == 2 }
        assertTrue(first.released)
        val rebuiltAfter = effects[1].createdAt - unplugged
        assertTrue(
            "checked 500 ms after the change, rebuilt 100 ms later, not ${rebuiltAfter} ms",
            rebuiltAfter >= AudioEffects.ROUTE_SETTLE_DELAY + AudioEffects.EFFECT_SETTLE_DELAY &&
                rebuiltAfter < 2 * AudioEffects.ROUTE_SETTLE_DELAY + AudioEffects.EFFECT_SETTLE_DELAY,
        )
        runMainLooperUntil { effects[1].lastPlan?.enabled == true }
    }

    @Test
    @Covers(238)
    fun aRebuildAfterTheChannelsChangeHoldsTheQuietVolumeSilentUntilTheNewEffectSettled() {
        newEngine()
        mediaVolume = 0.05f
        val a = long("a.mp4")
        setMode(a, EffectsMode.LOUD)
        playing(a)
        val first = effects.single()
        runMainLooperUntil { player.volume == 1f }

        val headphones = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_WIRED_HEADPHONES).build()
        audio.addOutputDevice(headphones, true)
        runFor(1_000L)
        outputChannels = 6
        val unplugged = clock.elapsedRealtime()
        audio.removeOutputDevice(headphones, true)
        runMainLooperUntil { effects.size == 2 }
        val rebuilt = effects[1]
        runMainLooperUntil { rebuilt.enabledAt != null && player.volume == 1f }
        assertTrue(first.released)
        val enabledAt = checkNotNull(rebuilt.enabledAt)
        val afterUnplug = volumes.filter { it.first > unplugged }
        val firstSound = afterUnplug.first { it.second > 0f }.first
        assertTrue("silent from the channel check", afterUnplug.first().second == 0f)
        assertTrue(
            "no sound through the old effect; silent until the new one settled at ${enabledAt - unplugged} + 100 ms, not ${firstSound - unplugged} ms",
            firstSound >= enabledAt + AudioEffects.EFFECT_SETTLE_DELAY &&
                firstSound <= enabledAt + AudioEffects.EFFECT_SETTLE_DELAY + AudioEffectSettings.FADE_IN_STEP_MS,
        )
    }

    @Test
    @Covers(237)
    fun anAttachThatWorksAfterOneThatFailedHoldsTheQuietVolumeUntilTheEffectSettled() {
        newEngine()
        mediaVolume = 0.05f
        attachFails = 1
        val a = long("a.mp4")
        setMode(a, EffectsMode.NORMALIZE)
        playing(a)
        assertTrue("the first attach failed", effects.isEmpty())
        runMainLooperUntil { player.volume == 0.05f }

        engine.pause()
        val beforeResume = volumes.size
        engine.resume()
        val resumed = clock.elapsedRealtime()
        soundStarts()
        runMainLooperUntil { effects.size == 1 && player.volume == 1f }
        val enabledAt = checkNotNull(effects.single().enabledAt)
        val firstSound = volumes.drop(beforeResume).first { it.second > 0f }.first
        assertTrue(
            "silent until the effect settled at ${enabledAt - resumed} + 100 ms, not ${firstSound - resumed} ms",
            firstSound >= enabledAt + AudioEffects.EFFECT_SETTLE_DELAY &&
                firstSound <= enabledAt + AudioEffects.EFFECT_SETTLE_DELAY + AudioEffectSettings.FADE_IN_STEP_MS,
        )
    }

    @Test
    @Covers(233, 234)
    fun turningTheEffectOffWithTheQuietVolumeHoldsSilentForOneSettleBeforeTheEffectGoes() {
        newEngine()
        mediaVolume = 0.05f
        val a = long("a.mp4")
        setMode(a, EffectsMode.LOUD)
        playing(a)
        val effect = effects.single()
        runMainLooperUntil { player.volume == 1f }
        runFor(300L)

        events.clear()
        val offAskedAt = clock.elapsedRealtime()
        setMode(a, EffectsMode.OFF)
        runMainLooperUntil { player.volume == 0f }
        val silencedAt = volumes.last { it.second == 0f }.first
        assertTrue("the effect still on while the player is silenced", effect.lastPlan!!.enabled)
        runMainLooperUntil { player.volume == 0.05f }
        val offAt = effect.plans.last { !it.second.enabled }.first
        assertTrue(
            "the effect off one settle after the silence, not ${offAt - offAskedAt} ms after the mode change and " +
                "${offAt - silencedAt} ms after the volume's listener",
            offAt >= offAskedAt + AudioEffects.EFFECT_SETTLE_DELAY &&
                offAt <= silencedAt + AudioEffects.EFFECT_SETTLE_DELAY + AudioEffectSettings.FADE_IN_STEP_MS,
        )
        assertEquals("silenced, the effect off, then the quiet volume", listOf("volume 0.0", "effect off", "volume 0.05"), events)

        setMode(a, EffectsMode.LOUD)
        runMainLooperUntil { player.volume == 1f }
        mediaVolume = 1f
        engine.pause()
        engine.resume()
        soundStarts()
        runMainLooperUntil { player.volume == 1f && effect.lastPlan?.postGainDb == AudioEffectSettings.LOUD_POST_GAIN_DB }
        events.clear()
        setMode(a, EffectsMode.OFF)
        runMainLooperUntil { effect.lastPlan?.enabled == false }
        assertEquals("at full volume the effect goes at once, unheld", listOf("effect off"), events)
    }

    @Test
    fun beforeAndroid9ItPlaysWithoutTheEffect() {
        newEngine(supported = false)
        mediaVolume = 0.05f
        val a = long("a.mp4")
        setMode(a, EffectsMode.LOUD)
        playing(a)
        assertFadesInFrom(soundStarts.last(), 0.05f)
        assertTrue("no effect", effects.isEmpty())
    }

    @Test
    @Covers(417)
    fun voiceModeIsOnForNormalizeAndLoudFromBeforeTheFirstSound() {
        for (mode in EffectsMode.entries) {
            newEngine()
            val a = long("a.mp4")
            setMode(a, mode)
            engine.open(a, listOf(a))
            assertEquals("$mode, before the sound starts", mode != EffectsMode.OFF, voice.on)
            run(player).untilState(Player.STATE_READY)
            soundStarts()
            assertEquals("$mode, once it plays", mode != EffectsMode.OFF, voice.on)
            engine.release()
        }
    }

    @Test
    @Covers(417)
    fun voiceModeFollowsTheFoldersModeWhilePlayingAndTheNextFiles() {
        newEngine()
        val a = long("a.mp4")
        val b = long("b.mp4")
        playing(a, b)
        assertFalse(voice.on)
        setMode(a, EffectsMode.LOUD)
        runMainLooperUntil { voice.on }
        setMode(a, EffectsMode.OFF)
        runMainLooperUntil { !voice.on }
        setMode(a, EffectsMode.NORMALIZE)
        runMainLooperUntil { voice.on }

        engine.playNext()
        assertEquals(b, engine.url)
        assertFalse("the next file's folder is Off", voice.on)
        engine.playPrevious()
        assertEquals(a, engine.url)
        assertTrue("back in the Normalize folder", voice.on)
    }

    @Test
    @Covers(417)
    fun voiceModeStaysOffWithoutTheEffect() {
        newEngine(supported = false)
        val a = long("a.mp4")
        setMode(a, EffectsMode.LOUD)
        playing(a)
        assertFalse("before Android 9", voice.on)
        engine.release()

        attachFails = 1
        newEngine()
        engine.open(a, listOf(a))
        assertTrue("wanted until the effect fails", voice.on)
        run(player).untilState(Player.STATE_READY)
        soundStarts()
        assertTrue(effects.isEmpty())
        assertFalse("the effect couldn't attach", voice.on)
    }

    @Test
    @Covers(417)
    fun voiceModeStaysOnWhileAChannelChangeRebuildsTheEffect() {
        newEngine()
        val a = long("a.mp4")
        setMode(a, EffectsMode.LOUD)
        playing(a)
        outputChannels = 6
        val headphones = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_WIRED_HEADPHONES).build()
        audio.addOutputDevice(headphones, true)
        runMainLooperUntil { effects.size == 2 }
        assertEquals("made, released, made again", listOf(true, true, true), voiceAtRebuild)
        assertTrue(voice.on)
    }

    @Test
    @Covers(417)
    fun a51FileCompressesGentlyFromItsFirstPlanInBothModes() {
        newEngine()
        val a = long("a.mp4")
        setMode(a, EffectsMode.NORMALIZE)
        playing(a, channelConfig = AudioFormat.CHANNEL_OUT_5POINT1)
        val effect = effects.single()
        runMainLooperUntil { player.volume == 1f && effect.lastPlan?.postGainDb == 26.7f }
        assertCompresses(3f, 26.7f, effect.lastPlan)

        setMode(a, EffectsMode.LOUD)
        runMainLooperUntil { effect.lastPlan?.postGainDb == 43.7f }
        assertEquals("never the other sounds' compressor", setOf(3f), effect.plans.map { it.second.compressor.ratio }.toSet())

        setMode(a, EffectsMode.OFF)
        runMainLooperUntil { effect.lastPlan?.enabled == false }
        assertEquals(AudioEffectSettings.plan(EffectsMode.OFF, 1f, true), effect.lastPlan)
    }

    @Test
    @Covers(417)
    fun movesBetweenA51AndAStereoFileChangeTheCompressorWhileSilentAndKeepTheEffectOn() {
        newEngine()
        val a = long("a.mp4")
        val b = long("b.mp4")
        setMode(a, EffectsMode.LOUD)
        setMode(b, EffectsMode.LOUD)
        playing(a, b, channelConfig = AudioFormat.CHANNEL_OUT_5POINT1)
        val effect = effects.single()
        runMainLooperUntil { effect.lastPlan?.postGainDb == 43.7f }
        runFor(300L)

        fun move(to: () -> Unit, channelConfig: Int, ratio: Float, postGainDb: Float) {
            effect.plans.clear()
            to()
            outputMade(channelConfig)
            soundStarts()
            runMainLooperUntil { effect.lastPlan?.postGainDb == postGainDb }
            runFor(300L)
            assertCompresses(ratio, postGainDb, effect.lastPlan)
            assertTrue("the effect stays on", effect.plans.all { it.second.enabled })
            val audible = effect.plans.filter { it.second.postGainDb > 0f }
            assertEquals("the file's own compressor once it sounds", setOf(ratio), audible.map { it.second.compressor.ratio }.toSet())
        }
        move(engine::playNext, AudioFormat.CHANNEL_OUT_STEREO, 5.5f, 48f)
        move(engine::playPrevious, AudioFormat.CHANNEL_OUT_5POINT1, 3f, 43.7f)
        assertEquals(1, effects.size)
        assertFalse(effect.released)
    }

    @Test
    @Covers(417)
    fun anOutputChangeWhilePlayingChangesOnlyTheCompressorAndItsGain() {
        newEngine()
        mediaVolume = 0.05f
        val a = long("a.mp4")
        setMode(a, EffectsMode.NORMALIZE)
        playing(a, channelConfig = AudioFormat.CHANNEL_OUT_STEREO)
        val effect = effects.single()
        val quietDb = AudioEffectSettings.toDb(0.05f)
        runMainLooperUntil { player.volume == 1f && effect.lastPlan?.postGainDb == 31f + quietDb }
        runFor(300L)

        for ((channelConfig, ratio, gainDb) in listOf(
            Triple(AudioFormat.CHANNEL_OUT_5POINT1, 3f, 26.7f),
            Triple(AudioFormat.CHANNEL_OUT_STEREO, 5.5f, 31f),
        )) {
            events.clear()
            outputMade(channelConfig)
            runMainLooperUntil { effect.lastPlan?.compressor?.ratio == ratio }
            runFor(300L)
            assertCompresses(ratio, gainDb + quietDb, effect.lastPlan)
            assertEquals("one plan and no silence", listOf("effect on"), events)
        }
        assertEquals(1, effects.size)
    }

    @Test
    @Covers(417)
    fun theNext51FileOnTheSameOutputAndARebuiltEffectKeepTheGentleCompressor() {
        newEngine()
        val a = long("a.mp4")
        val b = long("b.mp4")
        setMode(a, EffectsMode.NORMALIZE)
        setMode(b, EffectsMode.LOUD)
        playing(a, b, channelConfig = AudioFormat.CHANNEL_OUT_5POINT1)
        engine.playNext()
        soundStarts()
        runMainLooperUntil { effects.single().lastPlan?.postGainDb == 43.7f }

        outputChannels = 6
        val headphones = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_WIRED_HEADPHONES).build()
        audio.addOutputDevice(headphones, true)
        runMainLooperUntil { effects.size == 2 && effects[1].lastPlan != null }
        assertCompresses(3f, 43.7f, effects[1].lastPlan)
    }

    @Test
    @Covers(417)
    fun onlySixChannelsOfPcmCompressGently() {
        newEngine()
        val a = long("a.mp4")
        setMode(a, EffectsMode.LOUD)
        playing(a, channelConfig = AudioFormat.CHANNEL_OUT_5POINT1)
        val effect = effects.single()
        val others = listOf(
            AudioFormat.CHANNEL_OUT_MONO to C.ENCODING_PCM_16BIT,
            AudioFormat.CHANNEL_OUT_STEREO to C.ENCODING_PCM_16BIT,
            AudioFormat.CHANNEL_OUT_7POINT1_SURROUND to C.ENCODING_PCM_16BIT,
            AudioFormat.CHANNEL_OUT_5POINT1 to C.ENCODING_AC3,
        )
        for ((channelConfig, encoding) in others) {
            outputMade(AudioFormat.CHANNEL_OUT_5POINT1)
            runMainLooperUntil { effect.lastPlan?.postGainDb == 43.7f }
            outputMade(channelConfig, encoding)
            runMainLooperUntil { effect.lastPlan?.postGainDb == 48f }
            assertCompresses(5.5f, 48f, effect.lastPlan)
        }
    }

    @Test
    fun aNewAudioSessionAttachesAgainAndReleaseLetsTheEffectGo() {
        newEngine()
        val a = long("a.mp4")
        setMode(a, EffectsMode.NORMALIZE)
        playing(a)
        val first = effects.single()
        player.audioSessionId = first.audioSessionId + 1
        runMainLooperUntil { first.released }
        soundStarts()
        assertEquals(first.audioSessionId + 1, effects.last().audioSessionId)

        engine.release()
        assertTrue(effects.last().released)
        val applied = effects.last().plans.size
        setMode(a, EffectsMode.LOUD)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("no change after the release", applied, effects.last().plans.size)
    }
}
