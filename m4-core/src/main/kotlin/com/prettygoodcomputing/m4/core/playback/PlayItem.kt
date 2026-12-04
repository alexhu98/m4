package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.LibraryText
import com.prettygoodcomputing.m4.core.library.MediaFiles
import com.prettygoodcomputing.m4.core.library.MediaSourceType

/**
 * What the player is given for a file (PlayerController.createMediaItem): mediaId stays the saved URL, uri is what
 * plays. A .streaming pointer plays its server URL (M4's fix of row 98; K4 plays the pointer file itself), and the
 * source type follows the URL that plays. resolve rewrites a link saved with the main server to the one that answered.
 */
data class PlayItem(val uri: String, val mediaId: String, val title: String, val sourceType: MediaSourceType) {
    companion object {
        fun of(item: FileItem, resolve: (String) -> String): PlayItem {
            val played = when (MediaFiles.isStreamingPointer(item.url) && item.streamingUrl.isNotEmpty()) {
                true -> item.streamingUrl
                false -> item.url
            }
            return PlayItem(
                uri = resolve(played),
                mediaId = item.url,
                title = LibraryText.formatFileName(item.url),
                sourceType = MediaFiles.sourceType(played),
            )
        }
    }
}
