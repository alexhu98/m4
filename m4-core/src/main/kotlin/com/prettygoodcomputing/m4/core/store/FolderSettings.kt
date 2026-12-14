package com.prettygoodcomputing.m4.core.store

import com.prettygoodcomputing.m4.core.library.SortBy
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings
import com.prettygoodcomputing.m4.core.playback.AudioEffectSettings.EffectsMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** K4's per-folder options (SelectedFolderOptions.kt), with its JSON keys and defaults. */
@Serializable
data class SelectedFolderOptions(
    val sortBy: String = SortBy.NAME.prefValue,
    val showPortraitVideosFirst: Boolean = true,
    val audioEffectsMode: String = EffectsMode.OFF.prefValue,
) {
    val sort: SortBy get() = SortBy.fromPrefValue(sortBy)

    val effectsMode: EffectsMode get() = AudioEffectSettings.parseEffectsMode(audioEffectsMode)
}

/**
 * K4's saved folder data (DataStore): the selected folders, joined by new lines in `data-store`; each folder's
 * options in `selected-folder-options`; the last selected folder and last played file in `data-store`; and each
 * folder's last selected file in `last-selected-item-map`.
 */
class FolderSettings(stores: KeyValueStores) {
    private val dataStore = stores.open(FileItemStore.DATA_STORE)
    private val folderOptions = stores.open(SELECTED_FOLDER_OPTIONS)
    private val lastSelectedItems = stores.open(LAST_SELECTED_ITEM_MAP)

    @Synchronized
    fun selectedFolders(): List<String> {
        val value = dataStore.getString(SELECTED_FOLDERS).orEmpty()
        return if (value.isEmpty()) emptyList() else value.split("\n")
    }

    @Synchronized
    fun setSelectedFolders(folders: List<String>) {
        dataStore.edit { putString(SELECTED_FOLDERS, folders.joinToString("\n")) }
    }

    @Synchronized
    fun selectedFolderAt(index: Int): String = selectedFolders().getOrElse(index) { "" }

    @Synchronized
    fun options(folder: String): SelectedFolderOptions {
        val json = folderOptions.getString(FolderUrls.optionsKey(folder)) ?: return SelectedFolderOptions()
        return runCatching { JSON.decodeFromString<SelectedFolderOptions>(json) }.getOrElse { SelectedFolderOptions() }
    }

    @Synchronized
    internal fun setOptions(folder: String, options: SelectedFolderOptions) {
        folderOptions.edit { putString(FolderUrls.optionsKey(folder), JSON.encodeToString(options)) }
    }

    @Synchronized
    fun lastSelectedFolder(): String = dataStore.getString(LAST_SELECTED_FOLDER).orEmpty()

    @Synchronized
    fun setLastSelectedFolder(folder: String) {
        dataStore.edit { putString(LAST_SELECTED_FOLDER, folder) }
    }

    @Synchronized
    fun lastSelectedItems(): Map<String, String> = lastSelectedItems.all().mapValues { it.value.toString() }

    // adds or replaces each folder's entry; folders left out keep theirs, as in K4
    @Synchronized
    fun setLastSelectedItems(selected: Map<String, String>) {
        lastSelectedItems.edit { selected.forEach { (folder, url) -> putString(folder, url) } }
    }

    @Synchronized
    fun lastPlayItem(): String = dataStore.getString(LAST_PLAY_ITEM).orEmpty()

    @Synchronized
    fun setLastPlayItem(url: String) {
        dataStore.edit { putString(LAST_PLAY_ITEM, url) }
    }

    companion object {
        const val SELECTED_FOLDER_OPTIONS = "selected-folder-options"
        const val LAST_SELECTED_ITEM_MAP = "last-selected-item-map"
        private const val SELECTED_FOLDERS = "selected-folders"
        private const val LAST_SELECTED_FOLDER = "last-selected-folder"
        private const val LAST_PLAY_ITEM = "last-play-item"

        private val JSON = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}
