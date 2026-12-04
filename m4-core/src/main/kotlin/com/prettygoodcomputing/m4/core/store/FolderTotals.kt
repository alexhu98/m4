package com.prettygoodcomputing.m4.core.store

/**
 * K4's free space per storage volume (DataStore.getFreeSpace and its cache): read for a local folder's volume at
 * `<volume>/Android/media`, kept per volume until that folder is refreshed or re-sorted, adjusted by deletes while
 * kept; 0 for a streaming folder or when it can't be read.
 */
class FreeSpace(private val bytesFree: (path: String) -> Long) {
    private val cache = mutableMapOf<String, Long>()

    @Synchronized
    fun of(folder: String): Long {
        if (FolderUrls.isStreamingLink(folder)) {
            return 0L
        }
        val uuid = FolderUrls.parseUuid(folder)
        cache[uuid]?.takeIf { it > 0L }?.let { return it }
        return try {
            bytesFree(volumePath(folder, uuid)).also { cache[uuid] = it }
        } catch (_: Exception) {
            0L
        }
    }

    @Synchronized
    fun adjust(folder: String, adjustment: Long) {
        val uuid = FolderUrls.parseUuid(folder)
        cache[uuid]?.let { cache[uuid] = it + adjustment }
    }

    @Synchronized
    fun uncache(folder: String) {
        cache.remove(FolderUrls.parseUuid(folder))
    }

    private fun volumePath(folder: String, uuid: String): String = when {
        !folder.startsWith("content://") -> folder
        uuid == FolderUrls.PRIMARY_VOLUME -> "/storage/emulated/0/Android/media"
        else -> "/storage/$uuid/Android/media"
    }
}

/** K4's folder totals for the list's subtitle: files, finished files and size of the folder's list, removed files left out. */
class FolderTotals(private val files: FileItemStore, private val lists: FileLists, private val freeSpace: FreeSpace) {
    fun numberOfFiles(folder: String): Int = lists.cached(folder).count { !files[it].deleted }

    fun numberOfFinishedFiles(folder: String): Int = lists.cached(folder).count { url ->
        files[url].let { !it.deleted && it.finished }
    }

    fun folderSize(folder: String): Long = lists.cached(folder).sumOf { url ->
        files[url].let { if (it.deleted) 0L else it.fileSize }
    }

    fun freeSpace(folder: String): Long = freeSpace.of(folder)

    fun adjustFreeSpace(folder: String, adjustment: Long) = freeSpace.adjust(folder, adjustment)
}
