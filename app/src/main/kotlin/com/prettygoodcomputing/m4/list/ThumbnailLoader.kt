package com.prettygoodcomputing.m4.list

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.media.FaceDetector
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.util.LruCache
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.MediaFiles
import com.prettygoodcomputing.m4.core.library.ThumbnailRules
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** Makes a file's thumbnail, `width` pixels wide, from the frame at `timeMs`; null when it can't. */
fun interface ThumbnailSource {
    fun create(url: String, timeMs: Long, rotated: Boolean, width: Int): Bitmap?
}

/**
 * K4's ThumbnailLoader. A row asks with [request] on the main thread and cancels when it no longer shows that file,
 * as K4's recycled view changed its tag; each frame is made once, on one thread for local files and another for
 * streaming ones, kept in a cache of 1/16 of the heap, and a failure is tried again only for a streaming file,
 * after 60 s.
 */
class ThumbnailLoader(
    private val source: ThumbnailSource,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val localDispatcher: CoroutineDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher(),
    // streaming thumbnails are slow and can time out, keep them from holding up local ones
    private val streamingDispatcher: CoroutineDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher(),
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    cacheBytes: Int = (Runtime.getRuntime().maxMemory() / 16).toInt(),
) {
    /** One row's wait for a frame; [cancel] it when the row stops showing the file. */
    class Request internal constructor(internal val key: String, internal val onLoaded: (Bitmap) -> Unit) {
        internal var wanted = true
            private set

        fun cancel() {
            wanted = false
        }
    }

    private val cache = object : LruCache<String, Bitmap>(cacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    // main thread only: the rows waiting for each frame being made, every one still wanted gets it
    private val pending = mutableMapOf<String, MutableList<Request>>()
    // key -> elapsed time when it can be retried, local failures are never retried
    private val failed = mutableMapOf<String, Long>()

    /**
     * K4's bind for a row that shows a thumbnail: a cached frame goes to [onLoaded] at once and gives null, as does
     * a file whose duration isn't read yet or that failed too recently; otherwise [onLoaded] gets the frame later,
     * unless the returned request is cancelled first.
     */
    fun request(item: FileItem, width: Int, onLoaded: (Bitmap) -> Unit): Request? {
        if (!ThumbnailRules.canLoad(item)) {
            return null
        }
        val key = ThumbnailRules.cacheKey(item)
        val bitmap = cache.get(key)
        if (bitmap != null) {
            onLoaded(bitmap)
            return null
        }
        if (now() < (failed[key] ?: 0L)) {
            return null
        }
        val request = Request(key, onLoaded)
        val waiting = pending[key]
        if (waiting != null) {
            waiting.removeAll { !it.wanted }
            waiting += request
            return request
        }
        pending[key] = mutableListOf(request)

        val url = ThumbnailRules.sourceUrl(item)
        val timeMs = ThumbnailRules.thumbnailTimeMs(item.position, item.duration, item.finished)
        val streaming = MediaFiles.isStreamingLink(url)
        CoroutineScope(if (streaming) streamingDispatcher else localDispatcher).launch {
            val wanted = withContext(mainDispatcher) {
                val wanted = pending[key]?.any { it.wanted } == true
                if (!wanted) {
                    pending.remove(key)
                }
                wanted
            }
            if (!wanted) {
                return@launch
            }
            val thumbnail = source.create(url, timeMs, item.rotated, width)
            withContext(mainDispatcher) {
                val waiting = pending.remove(key).orEmpty()
                when (thumbnail) {
                    null -> failed[key] = ThumbnailRules.retryAt(streaming, now())
                    else -> {
                        cache.put(key, thumbnail)
                        waiting.filter { it.wanted }.forEach { it.onLoaded(thumbnail) }
                    }
                }
            }
        }
        return request
    }
}

/** K4's createThumbnail: the decoded frame, or the retriever's, cropped 4:3 (zoomed on the largest face) and scaled. */
class FrameThumbnails(
    context: Context,
    private val log: M4Log,
    private val resolve: (String) -> String,
    private val decode: (String, Long, Int) -> Bitmap? = VideoFrameDecoder(context, log)::decodeFrame,
    private val retrieve: (String, Long) -> Bitmap? = context.applicationContext.let { appContext ->
        { url: String, timeMs: Long -> retrieveFrame(appContext, log, url, timeMs) }
    },
    private val findFace: (Bitmap) -> Face? = { detectFace(log, it) },
) : ThumbnailSource {

    // midpoint between the eyes
    class Face(val x: Float, val y: Float, val eyesDistance: Float)

    override fun create(url: String, timeMs: Long, rotated: Boolean, width: Int): Bitmap? {
        log.v(TAG, "createThumbnail() timeMs = $timeMs, rotated = $rotated")
        try {
            val sourceUrl = resolve(url)
            val frame = decode(sourceUrl, timeMs, ThumbnailRules.FRAME_SIZE) ?: retrieve(sourceUrl, timeMs)
            if (frame == null) {
                log.v(TAG, "createThumbnail() failed")
                return null
            }
            val portrait = rotated || frame.height > frame.width
            val cropRect = when (portrait) {
                true -> ThumbnailRules.portraitCropRect(frame.width, frame.height, ThumbnailRules.ASPECT_RATIO)
                false -> ThumbnailRules.landscapeCropRect(frame.width, frame.height, ThumbnailRules.ASPECT_RATIO)
            }
            val face = if (portrait) null else findFace(frame)
            val (left, top, cropWidth, cropHeight) = when (face) {
                null -> cropRect
                else -> ThumbnailRules.faceCropRect(frame.width, cropRect, face.x, face.y, face.eyesDistance)
            }
            val scale = width.toFloat() / cropWidth
            val matrix = Matrix()
            matrix.postScale(scale, scale)
            val thumbnail = Bitmap.createBitmap(frame, left, top, cropWidth, cropHeight, matrix, true)
            if (thumbnail != frame) {
                frame.recycle()
            }
            log.v(TAG, "createThumbnail() ${thumbnail.width}x${thumbnail.height}")
            return thumbnail
        } catch (ex: Exception) {
            log.logException(TAG, ex)
        } catch (ex: OutOfMemoryError) {
            log.logException(TAG, ex)
        }
        return null
    }

    private companion object {
        const val TAG = "ThumbnailLoader"

        // the largest face, or null when there is none
        fun detectFace(log: M4Log, frame: Bitmap): Face? {
            try {
                // the detector needs RGB_565 and an even width
                val evenWidth = frame.width and 1.inv()
                if (evenWidth == 0) {
                    return null
                }
                val source = if (evenWidth == frame.width) frame else Bitmap.createBitmap(frame, 0, 0, evenWidth, frame.height)
                val bitmap = source.copy(Bitmap.Config.RGB_565, false)
                if (source != frame) {
                    source.recycle()
                }
                val faces = arrayOfNulls<FaceDetector.Face>(ThumbnailRules.MAX_FACES)
                val count = FaceDetector(bitmap.width, bitmap.height, ThumbnailRules.MAX_FACES).findFaces(bitmap, faces)
                bitmap.recycle()
                val face = faces.take(count).filterNotNull()
                    .filter { it.confidence() >= FaceDetector.Face.CONFIDENCE_THRESHOLD }
                    .maxByOrNull { it.eyesDistance() } ?: return null
                val midPoint = PointF()
                face.getMidPoint(midPoint)
                log.v(TAG, "findFace() x = ${midPoint.x}, y = ${midPoint.y}, eyesDistance = ${face.eyesDistance()}, faces = $count")
                return Face(midPoint.x, midPoint.y, face.eyesDistance())
            } catch (ex: Exception) {
                log.logException(TAG, ex)
            }
            return null
        }

        // fallback when the frame can't be decoded directly
        fun retrieveFrame(context: Context, log: M4Log, url: String, timeMs: Long): Bitmap? {
            val retriever = MediaMetadataRetriever()
            try {
                when (MediaFiles.isStreamingLink(url)) {
                    true -> retriever.setDataSource(url, mapOf())
                    false -> retriever.setDataSource(context, Uri.parse(url))
                }
                return retriever.getScaledFrameAtTime(
                    timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, ThumbnailRules.FRAME_SIZE, ThumbnailRules.FRAME_SIZE,
                )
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
