package com.prettygoodcomputing.m4.core.store

import com.prettygoodcomputing.m4.core.library.MediaFiles
import java.util.concurrent.atomic.AtomicBoolean

/** What a file's metadata gives: duration in ms, width and height; all 0 when it can't be read. */
data class MediaInfo(val duration: Long = 0L, val width: Int = 0, val height: Int = 0)

fun interface MediaInfoReader : AutoCloseable {
    fun read(url: String): MediaInfo

    override fun close() {}
}

/**
 * K4's background media scan (FileItemsFragment.extractMediaInfo): after a folder's list loads, each local file
 * with no duration yet, removed files left out, gets its duration, width and height from its metadata, an error mark
 * when none could be read and the portrait mark. One scan runs at a time; a scan asked for while one runs is skipped.
 * The list isn't re-sorted.
 */
class MediaScan(
    private val files: FileItemStore,
    private val lists: FileLists,
    private val newReader: () -> MediaInfoReader,
) {
    private val scanning = AtomicBoolean(false)

    // true when a file was scanned, so the list can be redrawn
    fun scan(folder: String): Boolean {
        if (!scanning.compareAndSet(false, true)) {
            return false
        }
        try {
            var updated = false
            newReader().use { reader ->
                for (url in lists.cached(folder)) {
                    if (FolderUrls.isStreamingLink(url) || files[url].let { it.deleted || it.duration != 0L }) {
                        continue
                    }
                    val info = reader.read(url)
                    files.update(url) { item ->
                        item.copy(
                            duration = info.duration,
                            width = info.width,
                            height = info.height,
                            error = info.duration == 0L,
                            rotated = MediaFiles.rotatedAfterScan(info.width, info.height),
                        )
                    }
                    updated = true
                }
            }
            return updated
        } finally {
            scanning.set(false)
        }
    }
}
