package com.prettygoodcomputing.m4.player

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.os.Handler
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.Timers
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.core.store.FolderUrls

/**
 * K4's AudioEffects on Media3: the playing file's folder mode (Off, Normalize or Loud, re-read on every file change
 * and every write of the folder options, row 234) as DynamicsProcessing on the player's audio session, Android 9 and
 * later only (row 239), with the media volume, quiet or faded, off the effect's gain (row 236) and otherwise the
 * player's volume (row 233). A fade-in armed by a resume or a move to another file while playing starts when the
 * sound starts and rises over 200 ms (row 232). While the effect is wanted but not on for 100 ms, a volume under full
 * is held at silence (row 237), and when the effect turns off under full volume, the player is held silent for 100 ms
 * before it does; 500 ms after an output comes or goes, the effect's channel count is checked, and a change rebuilds
 * it, held silent until the new one settles (row 238). While the effect is wanted, on yet or not, 5.1 sound plays in
 * voice mode, unless it couldn't attach, and through a gentler compressor than any other sound (row 417): the audio
 * output made for the file tells whether its sound is 5.1. Timers run on the player's clock; call it on the player's
 * looper.
 */
@OptIn(UnstableApi::class)
class AudioEffects(
    context: Context,
    private val player: ExoPlayer,
    private val voice: VoiceProcessor,
    private val settings: FolderSettings,
    private val log: M4Log,
    private val timers: Timers,
    private val elapsedRealtime: () -> Long,
    private val supported: Boolean = isSupported(),
    private val newDynamics: (audioSessionId: Int) -> Dynamics = ::platformDynamics,
) {
    /** The DynamicsProcessing K4 drives: its constructor throws a RuntimeException when it can't attach. */
    interface Dynamics {
        val channelCount: Int

        fun apply(plan: AudioEffectSettings.Plan)

        fun release()
    }

    private var dynamics: Dynamics? = null
    private var channelCount = 0
    private var appliedPlan: AudioEffectSettings.Plan? = null
    private var settled = false
    private var settle: Cancelable? = null
    private var attachFailed = false
    private var effectOffHold: Cancelable? = null
    private var effectOffHeld = false
    private var mediaVolume = 1f
    private var folder: String? = null
    private var effectsMode = EffectsMode.OFF
    private var is51 = false
    private var fadeGain = 1f
    private var fadeArmed = false
    private var fadeStartTime = 0L
    private var holding = false
    private var released = false
    private var checkChannels: Cancelable? = null
    private var reattach: Cancelable? = null
    private var fadeStep: Cancelable? = null
    private val handler = Handler(player.applicationLooper)
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val playerListener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            log.v(TAG, "onAudioSessionIdChanged() audioSessionId = $audioSessionId")
            cancelReattach()
            releaseDynamics()
            attachFailed = false
            apply()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            readFolderEffectsMode()
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK && player.playWhenReady) {
                fadeIn()
            } else {
                apply()
            }
        }
    }
    private val analyticsListener = object : AnalyticsListener {
        override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
            val is51 = audioTrackConfig.encoding == C.ENCODING_PCM_16BIT &&
                Integer.bitCount(audioTrackConfig.channelConfig) == VoiceProcessor.CHANNELS
            if (is51 != this@AudioEffects.is51) {
                this@AudioEffects.is51 = is51
                apply()
            }
        }

        override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
            ensureAttached()
            if (fadeArmed) {
                startFade()
            }
        }
    }
    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = scheduleChannelCheck()

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = scheduleChannelCheck()
    }
    private val folderOptionsChanged: () -> Unit = {
        handler.post {
            if (!released) {
                readFolderEffectsMode()
                apply()
            }
        }
    }

    init {
        player.addListener(playerListener)
        player.addAnalyticsListener(analyticsListener)
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, handler)
        settings.addOptionsListener(folderOptionsChanged)
        readFolderEffectsMode()
        if (player.isPlaying) {
            ensureAttached()
        } else {
            apply()
        }
    }

    fun setVolume(mediaVolume: Float) {
        this.mediaVolume = mediaVolume
        apply()
    }

    fun fadeIn() {
        fadeStep?.cancel()
        fadeArmed = true
        fadeGain = 0f
        apply()
    }

    fun release() {
        log.v(TAG, "release()")
        released = true
        fadeStep?.cancel()
        player.removeListener(playerListener)
        player.removeAnalyticsListener(analyticsListener)
        audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        checkChannels?.cancel()
        cancelReattach()
        cancelSettle()
        settings.removeOptionsListener(folderOptionsChanged)
        releaseDynamics()
    }

    private fun startFade() {
        fadeArmed = false
        fadeStartTime = elapsedRealtime()
        stepFade()
    }

    private fun stepFade() {
        if (holding) {
            fadeStartTime = elapsedRealtime()
        }
        fadeGain = AudioEffectSettings.fadeInGain(elapsedRealtime() - fadeStartTime)
        apply()
        if (fadeGain < 1f) {
            fadeStep = timers.post(AudioEffectSettings.FADE_IN_STEP_MS) { stepFade() }
        }
    }

    private fun readFolderEffectsMode() {
        val url = player.currentMediaItem?.mediaId
        folder = if (url.isNullOrEmpty()) null else FolderUrls.parseSelectedFolder(url)
        effectsMode = folder?.let { settings.options(it).effectsMode } ?: EffectsMode.OFF
    }

    private fun scheduleChannelCheck() {
        if (dynamics != null) {
            checkChannels?.cancel()
            checkChannels = timers.post(ROUTE_SETTLE_DELAY) { ensureAttached() }
        }
    }

    private fun ensureAttached() {
        val audioSessionId = player.audioSessionId
        if (!supported || audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) {
            return
        }
        dynamics?.let {
            val channelCount = try {
                it.channelCount
            } catch (e: RuntimeException) {
                -1
            }
            if (channelCount == this.channelCount) {
                return
            }
            log.v(TAG, "ensureAttached() channels ${this.channelCount} -> $channelCount")
            reattach?.cancel()
            reattach = timers.post(EFFECT_SETTLE_DELAY) {
                reattach = null
                attach(player.audioSessionId)
            }
            cancelSettle()
            apply()
            return
        }
        attach(audioSessionId)
    }

    private fun attach(audioSessionId: Int) {
        releaseDynamics()
        try {
            val dynamics = newDynamics(audioSessionId)
            this.dynamics = dynamics
            channelCount = dynamics.channelCount
            attachFailed = false
            log.v(TAG, "attach() audioSessionId = $audioSessionId, channels = $channelCount")
        } catch (e: RuntimeException) {
            log.w(TAG, "attach() DynamicsProcessing failed", e)
            releaseDynamics()
            attachFailed = true
        }
        apply()
    }

    private fun releaseDynamics() {
        dynamics?.let {
            try {
                it.release()
            } catch (e: RuntimeException) {
                log.w(TAG, "releaseDynamics() failed", e)
            }
        }
        dynamics = null
        appliedPlan = null
        cancelSettle()
        cancelEffectOffHold()
    }

    private fun cancelReattach() {
        reattach?.cancel()
        reattach = null
    }

    private fun cancelEffectOffHold() {
        effectOffHold?.cancel()
        effectOffHold = null
        effectOffHeld = false
    }

    private fun cancelSettle() {
        settled = false
        settle?.cancel()
        settle = null
    }

    private fun apply() {
        val dynamics = dynamics
        val effectsMode = effectsMode
        val volume = mediaVolume * fadeGain
        val plan = AudioEffectSettings.plan(effectsMode, volume, dynamics != null, is51)
        val wanted = supported && !attachFailed && effectsMode != EffectsMode.OFF
        voice.on = wanted
        val turningOff = dynamics != null && appliedPlan?.enabled == true && !plan.enabled
        if (!turningOff) {
            cancelEffectOffHold()
        } else if (volume < 1f && !effectOffHeld && effectOffHold == null) {
            effectOffHold = timers.post(EFFECT_SETTLE_DELAY) {
                effectOffHold = null
                effectOffHeld = true
                apply()
            }
        }
        val holdingOff = effectOffHold != null
        if (!plan.enabled) {
            cancelSettle()
        } else if (!settled && settle == null && reattach == null) {
            settle = timers.post(EFFECT_SETTLE_DELAY) {
                settle = null
                settled = true
                apply()
            }
        }
        holding = holdingOff || AudioEffectSettings.holdsSilence(volume, wanted, plan.enabled && settled)
        val playerVolume = if (holding) 0f else plan.playerVolume
        val raising = playerVolume > player.volume
        if (!raising) {
            player.volume = playerVolume
        }
        if (dynamics != null && plan != appliedPlan && !holdingOff) {
            appliedPlan = plan
            try {
                dynamics.apply(plan)
            } catch (e: RuntimeException) {
                appliedPlan = null
                log.w(TAG, "apply() DynamicsProcessing failed", e)
            }
        }
        if (raising) {
            player.volume = playerVolume
        }
        if (log.verbose) {
            log.v(TAG, "apply() pushed = ${appliedPlan === plan}, holding = $holding, fadeGain = $fadeGain, settled = $settled, mediaVolume = $mediaVolume, folder = $folder, effectsMode = $effectsMode, is51 = $is51, $plan")
        }
    }

    companion object {
        private const val TAG = "AudioEffects"
        const val ROUTE_SETTLE_DELAY = 500L
        const val EFFECT_SETTLE_DELAY = 100L

        fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

        fun platformDynamics(audioSessionId: Int): Dynamics = when {
            isSupported() -> PlatformDynamics(audioSessionId)
            else -> throw UnsupportedOperationException("DynamicsProcessing needs Android 9")
        }
    }
}

// K4's DynamicsProcessing set-up: one compressor band over the whole range with the expander, and the limiter
@RequiresApi(Build.VERSION_CODES.P)
private class PlatformDynamics(audioSessionId: Int) : AudioEffects.Dynamics {
    private val dynamics = DynamicsProcessing(0, audioSessionId, buildConfig())

    override val channelCount: Int get() = dynamics.channelCount

    override fun apply(plan: AudioEffectSettings.Plan) {
        dynamics.setMbcBandAllChannelsTo(0, buildMbcBand(plan.compressor, plan.postGainDb, plan.expander))
        dynamics.setLimiterAllChannelsTo(buildLimiter(plan.limiterThresholdDb))
        dynamics.enabled = plan.enabled
    }

    override fun release() {
        dynamics.enabled = false
        dynamics.release()
    }

    private fun buildConfig(): DynamicsProcessing.Config {
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            1,
            false, 0,
            true, 1,
            false, 0,
            true,
        ).setPreferredFrameDuration(AudioEffectSettings.FRAME_DURATION_MS).build()
        config.setMbcBandAllChannelsTo(0, buildMbcBand(AudioEffectSettings.NEUTRAL_COMPRESSOR, 0f, AudioEffectSettings.EXPANDER_OFF))
        config.setLimiterAllChannelsTo(buildLimiter(AudioEffectSettings.LIMITER_THRESHOLD_DB))
        return config
    }

    private fun buildLimiter(thresholdDb: Float) = DynamicsProcessing.Limiter(
        true, true,
        AudioEffectSettings.LIMITER_LINK_GROUP,
        AudioEffectSettings.LIMITER_ATTACK_MS,
        AudioEffectSettings.LIMITER_RELEASE_MS,
        AudioEffectSettings.LIMITER_RATIO,
        thresholdDb,
        0f,
    )

    private fun buildMbcBand(compressor: AudioEffectSettings.Compressor, postGainDb: Float, expander: AudioEffectSettings.Expander) =
        DynamicsProcessing.MbcBand(
            true,
            AudioEffectSettings.COMPRESSOR_BAND_CUTOFF_HZ,
            compressor.attackMs,
            compressor.releaseMs,
            compressor.ratio,
            compressor.thresholdDb,
            compressor.kneeWidthDb,
            expander.thresholdDb,
            expander.ratio,
            0f,
            postGainDb,
        )
}
