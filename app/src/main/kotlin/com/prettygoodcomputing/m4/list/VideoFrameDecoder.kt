package com.prettygoodcomputing.m4.list

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.MediaFiles
import com.prettygoodcomputing.m4.core.library.ThumbnailRules
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * A file's frame from MediaMetadataRetriever, which decodes in the media server rather than in M4's process, so a
 * codec that stalls there can't take M4's playback with it (P5-D01). K4 decoded with its own software decoder first,
 * since Samsung's retriever gives a video whose keyframes carry different SPS/PPS than the file header (an intro
 * joined to the main video) its first frame instead; M4 accepts that difference.
 */
class VideoFrameDecoder(
    context: Context,
    private val log: M4Log,
    private val retrieve: (String, Long, Int) -> Bitmap? = context.applicationContext.let { appContext ->
        { url: String, timeMs: Long, size: Int -> retrieveFrame(appContext, log, url, timeMs, size) }
    },
    // a stuck retriever keeps its thread, so the next file gets a new one
    private val executor: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, TAG).apply { isDaemon = true }
    },
    private val await: (Future<Bitmap?>, Long) -> Bitmap? = { future, timeoutMs -> future.get(timeoutMs, TimeUnit.MILLISECONDS) },
) {
    // returns the sync frame closest to timeMs, upright and scaled to fit within size x size, or null after 5 s
    fun decodeFrame(url: String, timeMs: Long, size: Int): Bitmap? {
        log.v(TAG, "decodeFrame() timeMs = $timeMs")
        val future = executor.submit<Bitmap?> { retrieve(url, timeMs, size) }
        try {
            val bitmap = await(future, ThumbnailRules.DECODE_TIMEOUT)
            when (bitmap) {
                null -> log.v(TAG, "decodeFrame() no frame")
                else -> log.v(TAG, "decodeFrame() ${bitmap.width}x${bitmap.height}")
            }
            return bitmap
        } catch (ex: TimeoutException) {
            log.v(TAG, "decodeFrame() timed out")
            future.cancel(false)
        } catch (ex: ExecutionException) {
            log.logException(TAG, ex.cause ?: ex)
        } catch (ex: InterruptedException) {
            future.cancel(false)
            Thread.currentThread().interrupt()
        }
        return null
    }

    private companion object {
        const val TAG = "VideoFrameDecoder"

        // K4's retrieveFrame; the retriever is released on the thread that used it, also after a time-out
        fun retrieveFrame(context: Context, log: M4Log, url: String, timeMs: Long, size: Int): Bitmap? {
            val retriever = MediaMetadataRetriever()
            try {
                when (MediaFiles.isStreamingLink(url)) {
                    true -> retriever.setDataSource(url, mapOf())
                    false -> retriever.setDataSource(context, Uri.parse(url))
                }
                return retriever.getScaledFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size, size)
            } catch (ex: Exception) {
                log.logException(TAG, ex)
            } finally {
                try {
                    retriever.release()
                } catch (ex: Exception) {
                    log.logException(TAG, ex)
                }
            }
            return null
        }
    }
}
