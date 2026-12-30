package com.prettygoodcomputing.m4.core.store

import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * The selection bar's Move, Flag and Delete without the screen, as MainActivity's moveFiles, flagFiles and deleteFiles
 * run them: the files leave their folder's list at once, and 100 ms later DataStore's moveFiles, flagFiles and
 * deleteFiles act on them. A list's first file decides the way: a streaming list goes to the server in one
 * `POST api/media`, a local one file by file through the folder's documents provider. An action runs to its end and
 * saves the changed records even when its caller is cancelled, as M4 closing does. The caller takes the rows off the
 * screen and rescans an emptied list.
 */
class ListActions(
    private val files: FileItemStore,
    private val lists: FileLists,
    private val local: LocalFolderSource,
    private val server: StreamingFileActions,
    private val freeSpace: FreeSpace,
    private val log: M4Log,
    private val io: CoroutineContext = Dispatchers.IO,
) {
    private val running = AtomicInteger()

    val isRunning: Boolean
        get() = running.get() > 0

    suspend fun move(urls: List<String>) = act(urls) { moveFiles(it) }

    suspend fun flag(urls: List<String>) = act(urls) { flagFiles(it) }

    suspend fun delete(urls: List<String>) = act(urls) { deleteFiles(it) }

    private suspend fun act(urls: List<String>, action: suspend (List<String>) -> Unit) {
        lists.hide(urls)
        running.incrementAndGet()
        try {
            withContext(NonCancellable) {
                delay(INTERACTIVE_DELAY)
                if (urls.isNotEmpty()) {
                    withContext(io) {
                        action(urls)
                        files.save()
                    }
                }
            }
        } finally {
            running.decrementAndGet()
        }
    }

    // a streaming Move resets the files to unplayed whatever the server answers
    private suspend fun moveFiles(urls: List<String>) = when (FolderUrls.isStreamingLink(urls.first())) {
        true -> {
            server.execute(StreamingAction.MOVE, urls)
            files.updateAll(urls) { items -> items.map { it.copy(finished = false, position = 0L) } }
            Unit
        }
        false -> eachFile(urls) { mark(it, MOVED) }
    }

    private suspend fun flagFiles(urls: List<String>) = when (FolderUrls.isStreamingLink(urls.first())) {
        true -> {
            server.execute(StreamingAction.FLAG, urls)
            files.updateAll(urls) { items -> items.map { it.copy(finished = false, position = 0L) } }
            Unit
        }
        false -> eachFile(urls) { mark(it, FLAGGED) }
    }

    // a streaming Delete marks the files removed on any answer from the server, and keeps them on none
    private suspend fun deleteFiles(urls: List<String>) = when (FolderUrls.isStreamingLink(urls.first())) {
        true -> {
            if (server.execute(StreamingAction.DELETE, urls) != null) {
                files.updateAll(urls) { items -> items.map { removed(it) } }
            }
            Unit
        }
        false -> eachFile(urls) { deleteFile(it) }
    }

    private suspend fun eachFile(urls: List<String>, action: suspend (String) -> Unit) {
        for (url in urls) {
            try {
                action(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.logException(TAG, e)
            }
            yield()
        }
    }

    // moveFile and flagFile: a file still in its folder starts over and gets its marker, once
    private suspend fun mark(url: String, suffix: String) {
        val name = files[url].name
        if (!local.hasFile(url, name)) {
            return
        }
        files.update(url) { it.copy(finished = false, position = 0L) }
        val marker = name + suffix
        if (!local.hasFile(url, "$marker.txt")) {
            local.createTextFile(url, marker)
        }
    }

    // deleteFile: a deleted file is marked removed, frees its size and, unless an .m4 or .mp4, leaves a marker; a
    // playlist's marker for its .ts goes with it
    private suspend fun deleteFile(url: String) {
        if (!local.exists(url)) {
            return
        }
        val name = files[url].name
        if (!local.delete(url)) {
            return
        }
        val item = files.update(url) { removed(it) }
        val folder = FolderUrls.parseSelectedFolder(url)
        lists.deletedFrom(folder)
        freeSpace.adjust(folder, item.fileSize)
        if (!name.endsWith(".m4", ignoreCase = true) && !name.endsWith(".mp4", ignoreCase = true)) {
            local.createTextFile(url, name + DELETED)
        }
        if (name.endsWith(".m3u8")) {
            local.createTextFile(url, name.replace(".m3u8", ".ts") + DELETED)
        }
        if (name.endsWith(".mpd")) {
            local.createTextFile(url, name.replace(".mpd", ".ts") + DELETED)
        }
    }

    private fun removed(item: FileItem) = item.copy(finished = false, deleted = true, position = 0L)

    companion object {
        private const val TAG = "ListActions"

        // MainActivity.COROUTINE_INTERACTIVE_DELAY
        const val INTERACTIVE_DELAY = 100L
        const val MOVED = "_moved"
        const val FLAGGED = "_flagged"
        const val DELETED = "_deleted"
    }
}

/**
 * DataStore's just-removed list: files taken off a list by an action, all kept out of the folder lists until 3 minutes
 * after the last action ([JUST_REMOVED_TIME], on [elapsed]); a file that is listed again after being removed leaves it.
 */
class JustRemoved(private val elapsed: () -> Long) {
    private val urls = mutableListOf<String>()
    private var time = 0L

    @Synchronized
    fun add(list: List<String>) {
        urls += list
        time = elapsed()
    }

    @Synchronized
    fun filter(list: List<String>): List<String> {
        if (urls.isEmpty()) {
            return list
        }
        val hidden = urls.toHashSet()
        return list.filter { it !in hidden }
    }

    @Synchronized
    fun remove(url: String) {
        urls.remove(url)
    }

    // the files whose window is over, now forgotten
    @Synchronized
    fun expire(): List<String> {
        if (elapsed() - time <= JUST_REMOVED_TIME) {
            return emptyList()
        }
        return urls.toList().also { urls.clear() }
    }

    companion object {
        const val JUST_REMOVED_TIME = 3 * 60_000L
    }
}
