package com.prettygoodcomputing.m4.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings
import java.nio.ByteBuffer

/**
 * Voice mode for 5.1 sound (row 417): while [on], the centre channel plays in full and the other five at 5%, 6 channels
 * in and out. A switch while playing fades over 100 ms, and a file, a seek or a speed change starts in the balance [on]
 * asks for at its first buffer. Off, the samples pass through unchanged; any other format never enters it. [on] is set
 * on the player's looper, the rest runs on the playback thread.
 */
@OptIn(UnstableApi::class)
class VoiceProcessor(private val log: M4Log) : BaseAudioProcessor() {
    @Volatile
    var on = false

    private var fadeFrames = 1
    private var fadedFrames = 0
    private var newStream = true

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        log.v(
            TAG,
            "onConfigure() sampleRate = ${inputAudioFormat.sampleRate}, channels = ${inputAudioFormat.channelCount}, " +
                "encoding = ${inputAudioFormat.encoding}",
        )
        val is51 = inputAudioFormat.channelCount == CHANNELS && inputAudioFormat.encoding == C.ENCODING_PCM_16BIT
        return if (is51) inputAudioFormat else AudioFormat.NOT_SET
    }

    override fun onFlush(streamMetadata: StreamMetadata) {
        fadeFrames = (inputAudioFormat.sampleRate / AudioEffectSettings.VOICE_FADES_PER_SECOND).coerceAtLeast(1)
        newStream = true
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val target = if (on) fadeFrames else 0
        if (newStream) {
            newStream = false
            fadedFrames = target
        }
        val output = replaceOutputBuffer(inputBuffer.remaining())
        if (fadedFrames == 0 && target == 0) {
            output.put(inputBuffer)
        } else {
            while (inputBuffer.hasRemaining()) {
                fadedFrames += target.compareTo(fadedFrames)
                val gain = AudioEffectSettings.voiceOthersGain(fadedFrames, fadeFrames)
                for (channel in 0 until CHANNELS) {
                    val sample = inputBuffer.short
                    output.putShort(if (channel == CENTRE) sample else Math.round(sample * gain).toShort())
                }
            }
        }
        output.flip()
    }

    companion object {
        private const val TAG = "VoiceProcessor"
        const val CHANNELS = 6
        private const val CENTRE = 2
    }
}
