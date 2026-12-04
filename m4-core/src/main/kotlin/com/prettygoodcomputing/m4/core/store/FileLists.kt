package com.prettygoodcomputing.m4.core.store

import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.MediaFiles
import kotlin.coroutines.cancellation.CancellationException

/**
 * K4's folder lists (DataStore.refreshFileList and its list cache): a refresh prunes removed records, lists the
 * folder, updates its records, marks missing files removed, sorts by the folder's options and keeps the sorted URLs
 * until the next refresh or an options change. The app keeps one instance, with the one FileSorter.
 */
class FileLists(
    private val files: FileItemStore,
    private val settings: FolderSettings,
    private val sorter: FileSorter,
    private val local: LocalFolderSource,
    private val streaming: StreamingFolderSource,
    private val log: M4Log,
) {
    private val cache = mutableMapOf<String, List<String>>()

    @Synchronized
    fun cached(folder: String): List<String> = cache[folder].orEmpty()

    suspend fun refresh(folder: String): List<String> {
        files.save(removeDeleted = true)
        var sorted = emptyList<String>()
        try {
            val listed = when (FolderUrls.isStreamingLink(folder)) {
                true -> listStreaming(folder)
                false -> listLocal(folder)
            }
            files.removeMissing(listed)
            val options = settings.options(folder)
            sorted = sorter.sort(listed, options.sort, options.showPortraitVideosFirst).map { it.url }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.logException(TAG, e)
        }
        synchronized(this) {
            cache[folder] = sorted
        }
        return sorted
    }

    // K4's setSelectedFolderOptions: a new sort order or portrait setting drops the folder's list and every sort score
    fun setOptions(folder: String, options: SelectedFolderOptions, resort: Boolean = true) {
        settings.setOptions(folder, options)
        if (resort) {
            synchronized(this) {
                cache.remove(folder)
            }
            sorter.clearScores()
        }
    }

    private suspend fun listLocal(folder: String): List<FileItem> {
        val listing = local.list(folder)
        if (listing.isNullOrEmpty()) {
            files.cleanUpFolder(folder)
            return emptyList()
        }
        val listed = mutableListOf<FileItem>()
        for (file in listing.filter { MediaFiles.isAccepted(it.url) }) {
            var item = files[file.url]
            if (item.fileSize == 0L) {
                item = item.copy(fileSize = file.length, lastModified = file.lastModified, error = false)
                if (MediaFiles.isStreamingPointer(file.url)) {
                    item = withPointer(item)
                }
            }
            listed += files.update(comeBack(item))
        }
        if (listed.isEmpty()) {
            files.cleanUpFolder(folder)
        }
        return listed
    }

    private suspend fun withPointer(item: FileItem): FileItem {
        val text = try {
            local.readText(item.url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.logException(TAG, e)
            null
        } ?: return item
        val pointer = MediaFiles.parseStreamingPointer(text)
        return item.copy(
            streamingUrl = pointer.streamingUrl,
            fileSize = pointer.fileSize ?: item.fileSize,
            duration = pointer.duration ?: item.duration,
        )
    }

    private suspend fun listStreaming(folder: String): List<FileItem> {
        val listing = streaming.list(FolderUrls.parseStreamingFolderName(folder))
        val serverPath = streaming.serverPath()
        return listing.map { file ->
            val item = files[serverPath + file.url]
            val updated = item.copy(
                fileSize = file.fileSize,
                lastModified = file.lastModified,
                duration = file.duration * 1000,
                width = file.width,
                height = file.height,
                rotated = MediaFiles.rotatedFromServer(item.rotated, file.width, file.height),
                streamingUrl = file.url,
            )
            files.update(comeBack(updated))
        }
    }

    // a file that was removed and shows up again starts over: not finished, from the start
    private fun comeBack(item: FileItem): FileItem = when (item.deleted) {
        true -> item.copy(finished = false, deleted = false, position = 0L)
        false -> item
    }

    private companion object {
        const val TAG = "FileLists"
    }
}
