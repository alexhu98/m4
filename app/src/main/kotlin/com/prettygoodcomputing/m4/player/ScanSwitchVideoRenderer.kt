package com.prettygoodcomputing.m4.player

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.NalUnitUtil
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * Opens a fresh video decoder when H.264 moves between progressive and interlaced pictures, where Media3 would
 * reconfigure the running one and some phone decoders then draw green and magenta blocks (P8-D27).
 */
@OptIn(UnstableApi::class)
class ScanSwitchVideoRenderer(builder: MediaCodecVideoRenderer.Builder) : MediaCodecVideoRenderer(builder) {
    override fun canReuseCodec(
        codecInfo: MediaCodecInfo,
        oldFormat: Format,
        newFormat: Format,
        isAdaptiveFormatChange: Boolean,
    ): DecoderReuseEvaluation = decide(super.canReuseCodec(codecInfo, oldFormat, newFormat, isAdaptiveFormatChange))

    companion object {
        fun decide(media3: DecoderReuseEvaluation): DecoderReuseEvaluation {
            if (media3.result == DecoderReuseEvaluation.REUSE_RESULT_NO) return media3
            val old = frameMbsOnly(media3.oldFormat) ?: return media3
            val new = frameMbsOnly(media3.newFormat) ?: return media3
            if (old == new) return media3
            return DecoderReuseEvaluation(
                media3.decoderName,
                media3.oldFormat,
                media3.newFormat,
                DecoderReuseEvaluation.REUSE_RESULT_NO,
                media3.discardReasons or DecoderReuseEvaluation.DISCARD_REASON_WORKAROUND,
            )
        }

        fun frameMbsOnly(format: Format): Boolean? {
            if (format.sampleMimeType != MimeTypes.VIDEO_H264) return null
            val sps = format.initializationData.firstOrNull() ?: return null
            val offset = when {
                sps.startsWith(NalUnitUtil.NAL_START_CODE) -> 4
                sps.startsWith(SHORT_START_CODE) -> 3
                else -> return null
            }
            if (sps.size <= offset || sps[offset].toInt() and 0x1F != NalUnitUtil.H264_NAL_UNIT_TYPE_SPS) return null
            return try {
                NalUnitUtil.parseSpsNalUnit(sps, offset, sps.size).frameMbsOnlyFlag
            } catch (_: RuntimeException) {
                null
            }
        }

        private val SHORT_START_CODE = byteArrayOf(0, 0, 1)

        private fun ByteArray.startsWith(prefix: ByteArray) =
            size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
    }
}

/**
 * Media3's default renderers with [ScanSwitchVideoRenderer] in place of its video renderer and [audioProcessors] in its
 * audio sink.
 */
@OptIn(UnstableApi::class)
class ScanSwitchRenderersFactory(
    context: Context,
    private vararg val audioProcessors: AudioProcessor,
) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParams: Boolean,
    ): AudioSink = DefaultAudioSink.Builder(context)
        .setEnableFloatOutput(enableFloatOutput)
        .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
        .setAudioProcessors(audioProcessors)
        .build()

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        out.add(
            ScanSwitchVideoRenderer(
                MediaCodecVideoRenderer.Builder(context)
                    .setCodecAdapterFactory(codecAdapterFactory)
                    .setMediaCodecSelector(mediaCodecSelector)
                    .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                    .setEnableDecoderFallback(enableDecoderFallback)
                    .setEventHandler(eventHandler)
                    .setEventListener(eventListener)
                    .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY),
            ),
        )
    }
}
