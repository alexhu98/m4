package com.prettygoodcomputing.m4.core.store

import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.FileSorter
import com.prettygoodcomputing.m4.core.library.MediaFiles
import com.prettygoodcomputing.m4.core.library.SortBy
import com.prettygoodcomputing.m4.core.library.StreamingPointer
import kotlin.coroutines.cancellation.CancellationException

/**
 * K4's folder lists (DataStore.refreshFileList and its list cache): a refresh prunes removed records, lists the
 * folder, updates its records, marks missing files removed, sorts by the folder's options and keeps the sorted URLs
 * until the next refresh or an options change, which also drop the folder's volume's free space. Files a list action
 * took off the list stay out of both for 3 minutes after the last such action ([JustRemoved], on [elapsed]), and out
 * of a cached list read in that time until the next refresh. The app keeps one instance, with the one FileSorter and
 * FreeSpace.
 */
class FileLists(
    private val files: FileItemStore,
    private val settings: FolderSettings,
    private val sorter: FileSorter,
    private val local: LocalFolderSource,
    private val streaming: StreamingFolderSource,
    private val log: M4Log,
    private val freeSpace: FreeSpace,
    elapsed: () -> Long = { 0L },
) {
    private val cache = mutableMapOf<String, List<String>>()
    private val justRemoved = JustRemoved(elapsed)
    private val needUpdate = mutableSetOf<String>()

    var lastPauseTime = 0L

    // getFileListFromCache: a folder a delete changed drops its removed records first, and the just-removed files a
    // read leaves out stay out of the cached list until the next refresh
    fun cached(folder: String): List<String> {
        expireJustRemoved()
        synchronized(this) {
            if (needUpdate.remove(folder)) {
                cache[folder]?.let { list -> cache[folder] = list.filter { !files[it].deleted } }
            }
            val list = cache[folder] ?: return emptyList()
            return justRemoved.filter(list).also { if (it.size != list.size) cache[folder] = it }
        }
    }

    // the cached list of the folder that holds url, the just-removed files left out: a streaming folder's list is kept
    // under its link and name, where the file's URL gives only the link. Unlike cached(), the read changes nothing: no
    // window ends, so no file is looked up on the main thread, and the list isn't written back, as the player reads it
    // every second
    fun cachedFolderOf(url: String): List<String> {
        val folder = FolderUrls.parseSelectedFolder(url)
        val list = synchronized(this) {
            val key = when (FolderUrls.isStreamingLink(url)) {
                true -> cache.keys.firstOrNull { FolderUrls.parseStreamingFolderUrl(it) == folder }
                false -> folder
            }
            key?.let { cache[it] }
        }
        return list?.let { justRemoved.filter(it) }.orEmpty()
    }

    // PlayerService.addFolderToMediaItems: the cached list sorted by name, portrait videos first, as K4's
    // sortFileList(fileList, OPTIONS_SORT_BY_NAME) whatever the folder's own options
    fun cachedByName(folder: String): List<String> = sorter.sort(cached(folder).map { files[it] }, SortBy.NAME).map { it.url }

    // addJustRemovedList: the files a list action takes off its list
    fun hide(urls: List<String>) {
        expireJustRemoved()
        justRemoved.add(urls)
    }

    // deleteFile's mFileListNeedUpdate
    @Synchronized
    fun deletedFrom(folder: String) {
        needUpdate += folder
    }

    suspend fun refresh(folder: String): List<String> {
        files.save(removeDeleted = true)
        val listed = try {
            val listed = when (FolderUrls.isStreamingLink(folder)) {
                true -> listStreaming(folder)
                false -> listLocal(folder)
            }
            files.removeMissing(listed)
            listed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.logException(TAG, e)
            null
        }
        val sorted = synchronized(this) {
            val sorted = listed?.let { sort(folder, it) }.orEmpty()
            freeSpace.uncache(folder)
            cache[folder] = sorted
            sorted
        }
        expireJustRemoved()
        return justRemoved.filter(sorted)
    }

    // FileItemsFragment.findClosest under the lock the sort holds, as the two share the sort scores: the file to select
    // in shown when url left it, or "" for none
    @Synchronized
    fun findClosest(folder: String, shown: List<String>, url: String): String {
        if (shown.isEmpty()) {
            return ""
        }
        val options = settings.options(folder)
        return sorter.findClosest(shown.map { files[it] }, files[url], options.sort, options.showPortraitVideosFirst)?.url.orEmpty()
    }

    // K4's setSelectedFolderOptions: a new sort order or portrait setting drops the folder's list and every sort score
    fun setOptions(folder: String, options: SelectedFolderOptions, resort: Boolean = true) {
        synchronized(this) {
            settings.setOptions(folder, options)
            if (resort) {
                cache.remove(folder)
                freeSpace.uncache(folder)
                sorter.clearScores()
            }
        }
    }

    // expireJustRemovedList: once the window is over, a file that is gone leaves its folder's list and the rest come back
    // where no read in the window dropped them
    private fun expireJustRemoved() {
        val expired = justRemoved.expire()
        if (expired.isEmpty()) {
            return
        }
        val gone = expired.filter { !local.exists(it) }
        synchronized(this) {
            for (url in gone) {
                val folder = FolderUrls.parseSelectedFolder(url)
                cache[folder]?.let { list -> if (url in list) cache[folder] = list - url }
            }
        }
    }

    private fun sort(folder: String, listed: List<FileItem>): List<String> = try {
        val options = settings.options(folder)
        sorter.sort(listed, options.sort, options.showPortraitVideosFirst).map { it.url }
    } catch (e: Exception) {
        log.logException(TAG, e)
        emptyList()
    }

    private suspend fun listLocal(folder: String): List<FileItem> {
        val listing = local.list(folder)
        if (listing.isNullOrEmpty()) {
            files.cleanUpFolder(folder)
            return emptyList()
        }
        val listed = mutableListOf<FileItem>()
        for (file in listing.filter { MediaFiles.isAccepted(it.url) }) {
            val pointer = when (files[file.url].fileSize == 0L && MediaFiles.isStreamingPointer(file.url)) {
                true -> readPointer(file.url)
                false -> null
            }
            listed += files.update(file.url) { item ->
                val sized = when (item.fileSize) {
                    0L -> withPointer(item.copy(fileSize = file.length, lastModified = file.lastModified, error = false), pointer)
                    else -> item
                }
                comeBack(sized)
            }
        }
        if (listed.isEmpty()) {
            files.cleanUpFolder(folder)
        }
        return listed
    }

    private suspend fun readPointer(url: String): StreamingPointer? {
        val text = try {
            local.readText(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.logException(TAG, e)
            null
        }
        return text?.let { MediaFiles.parseStreamingPointer(it) }
    }

    private fun withPointer(item: FileItem, pointer: StreamingPointer?): FileItem = when (pointer) {
        null -> item
        else -> item.copy(
            streamingUrl = pointer.streamingUrl,
            fileSize = pointer.fileSize ?: item.fileSize,
            duration = pointer.duration ?: item.duration,
        )
    }

    private suspend fun listStreaming(folder: String): List<FileItem> {
        val listing = streaming.list(FolderUrls.parseStreamingFolderName(folder))
        val serverPath = streaming.serverPath()
        return listing.map { file ->
            files.update(serverPath + file.url) { item ->
                comeBack(
                    item.copy(
                        fileSize = file.fileSize,
                        lastModified = file.lastModified,
                        duration = file.duration * 1000,
                        width = file.width,
                        height = file.height,
                        rotated = MediaFiles.rotatedFromServer(item.rotated, file.width, file.height),
                        streamingUrl = file.url,
                    ),
                )
            }
        }
    }

    // a file that was removed and shows up again starts over: not finished, from the start, and back on the list
    private fun comeBack(item: FileItem): FileItem = when (item.deleted) {
        true -> item.copy(finished = false, deleted = false, position = 0L).also { justRemoved.remove(it.url) }
        false -> item
    }

    private companion object {
        const val TAG = "FileLists"
    }
}
