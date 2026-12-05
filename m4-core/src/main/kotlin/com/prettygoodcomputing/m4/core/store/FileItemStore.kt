package com.prettygoodcomputing.m4.core.store

import com.prettygoodcomputing.m4.core.library.FileItem
import kotlinx.serialization.json.Json

/**
 * K4's per-file records (DataStore's file item map, loadDatabase, saveDatabase, removeMissingFileItems and
 * cleanUpSelectedFolder): one JSON string per file in `file-items`, keyed by its URL. A record counts as changed only
 * when a field differs, and a save writes only changed records. Removed records stay in memory, marked deleted, as
 * in K4, so a file that comes back in the same session keeps its size and duration.
 */
class FileItemStore(stores: KeyValueStores, private val wallClock: () -> Long) {
    private val fileItems = stores.open(FILE_ITEMS)
    private val dataStore = stores.open(DATA_STORE)
    private val items = mutableMapOf<String, FileItem>()
    private val changed = mutableSetOf<String>()
    private var loaded = false

    @Synchronized
    operator fun get(url: String): FileItem {
        ensureLoaded()
        items[url]?.let { return it }
        val item = FileItem(url)
        if (url.isNotEmpty()) {
            items[url] = item
        }
        return item
    }

    // stores the record and stamps it changed only when a field differs from the one held
    @Synchronized
    fun update(item: FileItem): FileItem {
        val current = get(item.url)
        if (item.copy(lastUpdated = current.lastUpdated) == current || item.url.isEmpty()) {
            return current
        }
        val stamped = item.copy(lastUpdated = wallClock())
        items[item.url] = stamped
        changed += item.url
        return stamped
    }

    @Synchronized
    fun update(url: String, change: (FileItem) -> FileItem): FileItem = update(change(get(url)))

    @Synchronized
    fun updateAll(updated: List<FileItem>): List<FileItem> = updated.map { update(it) }

    @Synchronized
    fun updateAll(urls: List<String>, change: (List<FileItem>) -> List<FileItem>): List<FileItem> = updateAll(change(urls.map(::get)))

    // files of the listed folders that the listing no longer has; an empty listing (a server that is down) removes nothing
    @Synchronized
    fun removeMissing(listed: List<FileItem>) {
        ensureLoaded()
        if (listed.isEmpty()) {
            return
        }
        val folders = listed.map { FolderUrls.parseSelectedFolder(it.url) }.toSet()
        val urls = listed.map { it.url }.toSet()
        val missing = items.values.filter { !it.deleted && it.url !in urls && FolderUrls.parseSelectedFolder(it.url) in folders }
        missing.forEach { update(it.copy(deleted = true)) }
        if (missing.isNotEmpty()) {
            save(removeDeleted = true)
        }
    }

    // a local folder with nothing playable in it removes all its records
    @Synchronized
    fun cleanUpFolder(folder: String) {
        ensureLoaded()
        val inFolder = items.values.filter { folder == FolderUrls.parseSelectedFolder(it.url) && !FolderUrls.isStreamingLink(it.url) }
        inFolder.forEach { update(it.copy(deleted = true)) }
        if (inFolder.isNotEmpty()) {
            save(removeDeleted = true)
        }
    }

    @Synchronized
    fun save(removeDeleted: Boolean = false) {
        ensureLoaded()
        var written = false
        fileItems.edit {
            for (item in items.values) {
                if (removeDeleted && item.deleted) {
                    remove(item.url)
                    changed -= item.url
                } else if (item.url in changed) {
                    putString(item.url, JSON.encodeToString(item))
                    written = true
                }
            }
        }
        changed.clear()
        if (written) {
            dataStore.edit { putLong(DATABASE_LAST_UPDATE, wallClock()) }
        }
    }

    @Synchronized
    fun databaseLastUpdateTime(): Long = dataStore.getLong(DATABASE_LAST_UPDATE, 0L)

    private fun ensureLoaded() {
        if (loaded) {
            return
        }
        loaded = true
        for ((url, value) in fileItems.all()) {
            items[url] = decode(url, value.toString()).copy(lastUpdated = 0L)
        }
    }

    private fun decode(url: String, json: String): FileItem =
        runCatching { JSON.decodeFromString<FileItem>(json).copy(url = url) }.getOrElse { FileItem(url) }

    companion object {
        const val FILE_ITEMS = "file-items"
        const val DATA_STORE = "data-store"
        private const val DATABASE_LAST_UPDATE = "database-last-update"

        private val JSON = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
            allowSpecialFloatingPointValues = true
        }
    }
}
