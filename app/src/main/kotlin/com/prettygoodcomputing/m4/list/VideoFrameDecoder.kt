package com.prettygoodcomputing.m4.list

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.MediaFiles
import com.prettygoodcomputing.m4.core.library.ThumbnailRules
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * K4's VideoFrameDecoder: decodes a single frame with MediaExtractor + MediaCodec, the same way playback does.
 * MediaMetadataRetriever on Samsung rejects videos whose keyframes carry different SPS/PPS than the file header
 * (e.g. an intro joined to the main video) and silently returns the first frame instead, while the regular
 * decoders handle the change.
 */
class VideoFrameDecoder(
    context: Context,
    private val log: M4Log,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private val context = context.applicationContext

    // returns the sync frame closest to timeMs, upright and scaled to fit within size x size
    fun decodeFrame(url: String, timeMs: Long, size: Int): Bitmap? {
        log.v(TAG, "decodeFrame() timeMs = $timeMs")
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            when (MediaFiles.isStreamingLink(url)) {
                true -> extractor.setDataSource(url, mapOf())
                false -> extractor.setDataSource(context, Uri.parse(url), null)
            }
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            if (track == null) {
                log.v(TAG, "decodeFrame() no video track")
                return null
            }
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
            extractor.seekTo(timeMs * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val syncTimeUs = extractor.sampleTime

            codec = createDecoder(mime)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            codec.configure(format, null, null, 0)
            codec.start()

            val bitmap = decodeUntilFrame(MediaCodecFrames(codec, extractor, rotation, size), syncTimeUs, now)
            when (bitmap) {
                null -> log.v(TAG, "decodeFrame() no frame")
                else -> log.v(TAG, "decodeFrame() ${bitmap.width}x${bitmap.height}, ${codec.name}")
            }
            return bitmap
        } catch (ex: Exception) {
            log.logException(TAG, ex)
        } finally {
            try {
                codec?.stop()
            } catch (ex: Exception) {
                log.logException(TAG, ex)
            }
            codec?.release()
            extractor.release()
        }
        log.v(TAG, "decodeFrame() failed")
        return null
    }

    // prefer the software decoder so the hardware one stays free for playback
    private fun createDecoder(mime: String): MediaCodec {
        val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
            !info.isEncoder &&
                (info.name.startsWith("c2.android.") || info.name.startsWith("OMX.google.")) &&
                info.supportedTypes.any { it.equals(mime, true) }
        }?.name
        return when (name) {
            null -> MediaCodec.createDecoderByType(mime)
            else -> MediaCodec.createByCodecName(name)
        }
    }

    private class MediaCodecFrames(
        private val codec: MediaCodec,
        private val extractor: MediaExtractor,
        private val rotation: Int,
        private val size: Int,
    ) : FrameCodec<Bitmap> {
        private val info = MediaCodec.BufferInfo()

        override fun feed(): Boolean {
            val inputIndex = codec.dequeueInputBuffer(DEQUEUE_TIMEOUT_US)
            if (inputIndex < 0) {
                return false
            }
            val size = extractor.readSampleData(codec.getInputBuffer(inputIndex)!!, 0)
            if (size < 0) {
                codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                return true
            }
            codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
            extractor.advance()
            return false
        }

        override fun nextOutput(): FrameCodec.Output? {
            val outputIndex = codec.dequeueOutputBuffer(info, DEQUEUE_TIMEOUT_US)
            if (outputIndex < 0) {
                return null
            }
            return FrameCodec.Output(
                outputIndex,
                info.presentationTimeUs,
                info.size,
                info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0,
            )
        }

        override fun frame(output: FrameCodec.Output): Bitmap? =
            codec.getOutputImage(output.index)?.use { toBitmap(it, rotation, size) }

        override fun release(output: FrameCodec.Output) = codec.releaseOutputBuffer(output.index, false)
    }

    companion object {
        private const val TAG = "VideoFrameDecoder"
        private const val DEQUEUE_TIMEOUT_US = 10_000L

        // K4's decode loop: feeds samples and takes the first picture at or after the sync frame, for at most 5 s
        internal fun <T : Any> decodeUntilFrame(codec: FrameCodec<T>, syncTimeUs: Long, now: () -> Long): T? {
            var inputDone = false
            val deadline = now() + ThumbnailRules.DECODE_TIMEOUT
            while (now() < deadline) {
                if (!inputDone) {
                    inputDone = codec.feed()
                }
                val output = codec.nextOutput() ?: continue
                // skip leading pictures of an open GOP, they come before the sync frame
                val frame = when (output.size > 0 && output.timeUs >= syncTimeUs) {
                    true -> codec.frame(output)
                    false -> null
                }
                codec.release(output)
                if (frame != null) {
                    return frame
                }
                if (output.endOfStream) {
                    break
                }
            }
            return null
        }

        // nearest neighbour YUV -> RGB (BT.601), good enough for a thumbnail
        private fun toBitmap(image: Image, rotation: Int, size: Int): Bitmap? {
            if (image.format != ImageFormat.YUV_420_888) {
                return null
            }
            val crop = image.cropRect
            val scale = min(1.0f, size.toFloat() / max(crop.width(), crop.height()))
            val width = max(1, (crop.width() * scale).roundToInt())
            val height = max(1, (crop.height() * scale).roundToInt())
            val (yPlane, uPlane, vPlane) = image.planes
            val yBuffer = yPlane.buffer
            val uBuffer = uPlane.buffer
            val vBuffer = vPlane.buffer
            val pixels = IntArray(width * height)
            for (j in 0 until height) {
                val sy = crop.top + min(crop.height() - 1, (j / scale).toInt())
                for (i in 0 until width) {
                    val sx = crop.left + min(crop.width() - 1, (i / scale).toInt())
                    val y = (yBuffer.get(sy * yPlane.rowStride + sx * yPlane.pixelStride).toInt() and 0xff) - 16
                    val u = (uBuffer.get((sy / 2) * uPlane.rowStride + (sx / 2) * uPlane.pixelStride).toInt() and 0xff) - 128
                    val v = (vBuffer.get((sy / 2) * vPlane.rowStride + (sx / 2) * vPlane.pixelStride).toInt() and 0xff) - 128
                    val c = 1.164f * y
                    val r = (c + 1.596f * v).roundToInt().coerceIn(0, 255)
                    val g = (c - 0.392f * u - 0.813f * v).roundToInt().coerceIn(0, 255)
                    val b = (c + 2.017f * u).roundToInt().coerceIn(0, 255)
                    pixels[j * width + i] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
            if (rotation == 0) {
                return bitmap
            }
            val matrix = Matrix()
            matrix.postRotate(rotation.toFloat())
            return Bitmap.createBitmap(bitmap, 0, 0, width, height, matrix, true)
        }
    }
}

/** The steps of K4's decode loop on one codec, so the loop's 5 s limit can run on a fake. */
internal interface FrameCodec<T : Any> {
    class Output(val index: Int, val timeUs: Long, val size: Int, val endOfStream: Boolean)

    // queues the next sample, or the end of the stream, when an input buffer is free; true once the end is queued
    fun feed(): Boolean

    fun nextOutput(): Output?

    fun frame(output: Output): T?

    fun release(output: Output)
}
