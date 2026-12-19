package com.prettygoodcomputing.m4.core.library

import kotlin.math.roundToInt

/** K4's ThumbnailLoader rules: which files get a frame, from where, the 4:3 crops and the face zoom (rows 14-16). */
object ThumbnailRules {
    const val ASPECT_RATIO = 4.0f / 3.0f
    const val FRAME_SIZE = 512
    const val STREAMING_RETRY_DELAY = 60_000L
    const val DECODE_TIMEOUT = 5_000L
    const val MAX_FACES = 4

    // Android 11's MediaMetadataRetriever.BitmapParams, so a frame is full colour (IDEAS.md item 1)
    const val MIN_SDK = 30
    private const val END_MARGIN = 2_000L
    private const val LANDSCAPE_REGION = 0.75f
    private const val PORTRAIT_RATIO = 9.0f / 16.0f
    private const val PORTRAIT_REGION = 0.5f
    // a face crop is this many eye distances wide, but at most MAX_ZOOM times narrower than the normal crop
    private const val FACE_ZOOM = 5.0f
    private const val MAX_ZOOM = 2.0f

    fun isSupportedOn(sdk: Int): Boolean = sdk >= MIN_SDK

    fun isSupported(item: FileItem): Boolean {
        val url = sourceUrl(item)
        return url.endsWith(".m4", true) || url.endsWith(".mp4", true) || url.endsWith(".mkv", true)
    }

    // .streaming files point at a file on the streaming server
    fun sourceUrl(item: FileItem): String = when (MediaFiles.isStreamingPointer(item.url)) {
        true -> item.streamingUrl
        false -> item.url
    }

    // the duration is read after the scan, so the frame waits for it or the wrong one gets cached
    fun canLoad(item: FileItem): Boolean = !item.error && item.duration != 0L

    fun cacheKey(item: FileItem): String =
        "${item.url}|${thumbnailTimeMs(item.position, item.duration, item.finished)}|${item.rotated}"

    // the streaming server could be down for a moment, and a time-out may be another read holding the media server, so
    // both are tried again later; a local file that fails otherwise never is
    fun retryAt(streaming: Boolean, now: Long, timedOut: Boolean = false): Long = when (streaming || timedOut) {
        true -> now + STREAMING_RETRY_DELAY
        false -> Long.MAX_VALUE
    }

    // a finished video is treated as unwatched
    fun thumbnailTimeMs(position: Long, duration: Long, finished: Boolean = false): Long = when {
        !finished && position > 180_000L -> position.coerceAtMost(duration - END_MARGIN).coerceAtLeast(0L)
        duration > 300_000L -> 180_000L
        duration > 30_000L -> 10_000L
        else -> 0L
    }

    // left, top, width, height of the largest crop with the given aspect ratio,
    // in the middle of the middle 3/4 height (skips letterbox bars)
    fun landscapeCropRect(frameWidth: Int, frameHeight: Int, aspectRatio: Float): List<Int> {
        val regionHeight = (frameHeight * LANDSCAPE_REGION).roundToInt().coerceIn(1, frameHeight)
        val regionTop = (frameHeight - regionHeight) / 2
        if (frameWidth.toFloat() / regionHeight > aspectRatio) {
            val width = (regionHeight * aspectRatio).roundToInt().coerceIn(1, frameWidth)
            return listOf((frameWidth - width) / 2, regionTop, width, regionHeight)
        }
        val height = (frameWidth / aspectRatio).roundToInt().coerceIn(1, regionHeight)
        return listOf(0, regionTop + (regionHeight - height) / 2, frameWidth, height)
    }

    // for portrait frames and rotated videos: take the centre 9:16 region (crops a landscape frame
    // into a portrait one), keep its top 1/2, then crop the middle of that, without rotating
    fun portraitCropRect(frameWidth: Int, frameHeight: Int, aspectRatio: Float): List<Int> {
        val regionWidth = when (frameWidth.toFloat() / frameHeight > PORTRAIT_RATIO) {
            true -> (frameHeight * PORTRAIT_RATIO).roundToInt().coerceIn(1, frameWidth)
            false -> frameWidth
        }
        val regionLeft = (frameWidth - regionWidth) / 2
        val regionHeight = (frameHeight * PORTRAIT_REGION).roundToInt().coerceIn(1, frameHeight)
        if (regionWidth.toFloat() / regionHeight > aspectRatio) {
            val width = (regionHeight * aspectRatio).roundToInt().coerceIn(1, regionWidth)
            return listOf(regionLeft + (regionWidth - width) / 2, 0, width, regionHeight)
        }
        val height = (regionWidth / aspectRatio).roundToInt().coerceIn(1, regionHeight)
        return listOf(regionLeft, (regionHeight - height) / 2, regionWidth, height)
    }

    // zooms the given crop (left, top, width, height) in on the face, keeping its aspect ratio,
    // centred on the face and kept inside the frame horizontally and inside the crop's rows vertically
    fun faceCropRect(frameWidth: Int, cropRect: List<Int>, faceX: Float, faceY: Float, eyesDistance: Float): List<Int> {
        val (_, cropTop, cropWidth, cropHeight) = cropRect
        val width = (eyesDistance * FACE_ZOOM).roundToInt().coerceIn((cropWidth / MAX_ZOOM).roundToInt(), cropWidth)
        val height = (width.toFloat() * cropHeight / cropWidth).roundToInt().coerceIn(1, cropHeight)
        // the eyes are above the middle of the face
        val centreY = faceY + eyesDistance / 2
        val left = (faceX - width / 2.0f).roundToInt().coerceIn(0, (frameWidth - width).coerceAtLeast(0))
        val top = (centreY - height / 2.0f).roundToInt().coerceIn(cropTop, cropTop + cropHeight - height)
        return listOf(left, top, width, height)
    }
}
