package com.prettygoodcomputing.m4.core.library

import java.net.URLDecoder
import java.util.Locale

enum class MediaSourceType { PROGRESSIVE, HLS, DASH }

// what a .streaming pointer file holds: the link, then optionally the file size and the duration in seconds
data class StreamingPointer(val streamingUrl: String, val fileSize: Long? = null, val duration: Long? = null)

// K4's file types (DataStore.acceptExtension, PlayerController.getMediaSourceFactory), portrait rule and pointer files
object MediaFiles {
    const val STREAMING_POINTER_EXTENSION = ".streaming"
    private val ACCEPTED_EXTENSIONS = setOf("m4", "mp4", "mp3", "m3", "streaming", "m3u8", "mpd")

    fun isAccepted(url: String): Boolean {
        val ext = URLDecoder.decode(url, "UTF-8").substringAfterLast(".").lowercase(Locale.getDefault())
        return ext in ACCEPTED_EXTENSIONS
    }

    fun sourceType(url: String): MediaSourceType = when {
        url.endsWith(".m3u8", true) -> MediaSourceType.HLS
        url.endsWith(".mpd", true) -> MediaSourceType.DASH
        else -> MediaSourceType.PROGRESSIVE
    }

    fun isStreamingLink(url: String): Boolean = url.startsWith("http")

    fun isStreamingPointer(url: String): Boolean = url.endsWith(STREAMING_POINTER_EXTENSION)

    // a size or duration K4 can't read stops the parse there and keeps what came before it
    fun parseStreamingPointer(text: String): StreamingPointer {
        val lines = text.split('\n')
        val streamingUrl = lines[0].trim()
        val fileSize = lines.getOrNull(1)?.trim()?.toLongOrNull()
            ?: return StreamingPointer(streamingUrl)
        val duration = lines.getOrNull(2)?.trim()?.toLongOrNull()?.times(1000L)
        return StreamingPointer(streamingUrl, fileSize, duration)
    }

    fun isPortrait(width: Int, height: Int): Boolean = width < height

    // a local scan sets the mark from the file; the server's list only ever adds it
    fun rotatedAfterScan(width: Int, height: Int): Boolean = isPortrait(width, height)

    fun rotatedFromServer(rotated: Boolean, width: Int, height: Int): Boolean = rotated || isPortrait(width, height)
}
