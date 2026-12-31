package com.prettygoodcomputing.m4.player

import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.prettygoodcomputing.m4.M4Application
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.store.FolderUrls
import java.util.concurrent.CopyOnWriteArrayList

/**
 * An engine of its own on the main looper, on the voice processor and player builder given, playing a clip, or a
 * playlist of clips, in the folder mode given, with the device's own DynamicsProcessing behind a wrapper that records,
 * on the phone's clock, when each effect was made, when it was first told to switch on and every channel count read
 * from it, and, in order, every plan it was sent; the player's volumes are recorded on the phone's clock too.
 */
class EffectsPlayer(
    private val device: DeviceSupport,
    mediaVolume: Float,
    voice: VoiceProcessor = VoiceProcessor(M4Application.log),
    builder: ExoPlayer.Builder = ExoPlayer.Builder(device.context, ScanSwitchRenderersFactory(device.context, voice)),
) {
    class RecordingDynamics(private val inner: AudioEffects.Dynamics) : AudioEffects.Dynamics {
        val createdAt = SystemClock.elapsedRealtime()
        val channelReads = CopyOnWriteArrayList<Pair<Long, Int>>()

        @Volatile
        var enabledAt: Long? = null

        val plans = CopyOnWriteArrayList<AudioEffectSettings.Plan>()

        val lastPlan: AudioEffectSettings.Plan? get() = plans.lastOrNull()

        override val channelCount: Int
            get() = inner.channelCount.also { channelReads += SystemClock.elapsedRealtime() to it }

        // the time the first plan switching it on was sent, as AudioEffects starts the settle's 100 ms just before
        override fun apply(plan: AudioEffectSettings.Plan) {
            if (plan.enabled && enabledAt == null) enabledAt = SystemClock.elapsedRealtime()
            inner.apply(plan)
            plans += plan
        }

        override fun release() = inner.release()
    }

    val effects = CopyOnWriteArrayList<RecordingDynamics>()
    val volumes = CopyOnWriteArrayList<Pair<Long, Float>>()

    @Volatile
    var attachTries = 0
        private set

    val engine: PlayerEngine = device.onMain {
        PlayerEngine(
            device.context,
            M4Application.fileItems,
            M4Application.folderSettings,
            resolve = { it },
            log = M4Application.log,
            endCloser = PlaylistEndCloser(ClockTimers()) {},
            voice = voice,
            builder = builder,
            mediaVolume = { mediaVolume },
            newDynamics = {
                attachTries++
                RecordingDynamics(AudioEffects.platformDynamics(it)).also { effect -> effects += effect }
            },
        ).also { engine ->
            engine.player.addListener(object : Player.Listener {
                override fun onVolumeChanged(volume: Float) {
                    volumes += SystemClock.elapsedRealtime() to volume
                }
            })
        }
    }

    val player get() = engine.player

    fun play(url: String, mode: EffectsMode, files: List<String> = listOf(url)) {
        files.forEach { M4Application.folderSettings.setAudioEffectsMode(FolderUrls.parseSelectedFolder(it), mode) }
        device.onMain { engine.open(url, files) }
        device.waitFor("playing", ::state) { player.isPlaying && player.currentPosition > PLAYED_MS }
    }

    fun state(): String =
        "state ${player.playbackState}, playWhenReady ${player.playWhenReady}, error ${player.playerError}, " +
            "position ${player.currentPosition}, volume ${player.volume}, effects ${effects.size}, tries $attachTries"

    fun release(vararg urls: String) {
        device.onMain { engine.release() }
        urls.forEach { M4Application.folderSettings.setAudioEffectsMode(FolderUrls.parseSelectedFolder(it), EffectsMode.OFF) }
    }

    private companion object {
        const val PLAYED_MS = 1_000L
    }
}
