package com.prettygoodcomputing.m4.list

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.MediaFiles
import com.prettygoodcomputing.m4.core.library.ThumbnailRules
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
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
    // a stuck retriever keeps its thread, so the next file of its kind, local or streaming, gets another, up to
    // MAX_RETRIEVALS of each kind; past that a file waits for a free one within its 5 s and never reaches the media
    // server if none frees
    private val localExecutor: ThreadPoolExecutor = retrievalPool(),
    private val streamingExecutor: ThreadPoolExecutor = retrievalPool(),
    private val await: (Future<Bitmap?>, Long) -> Bitmap? = { future, timeoutMs -> future.get(timeoutMs, TimeUnit.MILLISECONDS) },
) {
    private val retrieving: MutableSet<String> = ConcurrentHashMap.newKeySet()

    // returns the sync frame closest to timeMs, upright and scaled to fit within size x size, or null when there is
    // none; throws TimeoutException when the retriever gives none within 5 s or is still on the file from an earlier
    // time-out
    fun decodeFrame(url: String, timeMs: Long, size: Int): Bitmap? {
        log.v(TAG, "decodeFrame() timeMs = $timeMs")
        if (url in retrieving) {
            log.v(TAG, "decodeFrame() still retrieving")
            throw TimeoutException()
        }
        val executor = if (MediaFiles.isStreamingLink(url)) streamingExecutor else localExecutor
        val future = executor.submit<Bitmap?> {
            retrieving += url
            try {
                retrieve(url, timeMs, size)
            } finally {
                retrieving -= url
            }
        }
        try {
            val bitmap = await(future, ThumbnailRules.DECODE_TIMEOUT)
            when (bitmap) {
                null -> log.v(TAG, "decodeFrame() no frame")
                else -> log.v(TAG, "decodeFrame() ${bitmap.width}x${bitmap.height}")
            }
            return bitmap
        } catch (ex: TimeoutException) {
            log.v(TAG, "decodeFrame() timed out")
            giveUp(executor, future)
            throw ex
        } catch (ex: ExecutionException) {
            log.logException(TAG, ex.cause ?: ex)
        } catch (ex: InterruptedException) {
            giveUp(executor, future)
            Thread.currentThread().interrupt()
        }
        return null
    }

    private fun giveUp(executor: ThreadPoolExecutor, future: Future<Bitmap?>) {
        future.cancel(false)
        executor.purge()
    }

    private companion object {
        const val TAG = "VideoFrameDecoder"
        const val MAX_RETRIEVALS = 2
        const val IDLE_SECONDS = 60L

        fun retrievalPool() = ThreadPoolExecutor(
            MAX_RETRIEVALS, MAX_RETRIEVALS, IDLE_SECONDS, TimeUnit.SECONDS, LinkedBlockingQueue<Runnable>(),
        ) { runnable ->
            Thread(runnable, TAG).apply { isDaemon = true }
        }.apply { allowCoreThreadTimeOut(true) }

        // K4's retrieveFrame; the retriever is released on the thread that used it, also after a time-out
        fun retrieveFrame(context: Context, log: M4Log, url: String, timeMs: Long, size: Int): Bitmap? {
            val retriever = MediaMetadataRetriever()
            try {
                when (MediaFiles.isStreamingLink(url)) {
                    true -> retriever.setDataSource(url, mapOf())
                    false -> retriever.setDataSource(context, Uri.parse(url))
                }
                val timeUs = timeMs * 1000
                val option = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    retriever.getScaledFrameAtTime(timeUs, option, size, size, fullColor())
                } else {
                    retriever.getScaledFrameAtTime(timeUs, option, size, size)
                }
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

        @RequiresApi(Build.VERSION_CODES.R)
        fun fullColor() = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
    }
}
