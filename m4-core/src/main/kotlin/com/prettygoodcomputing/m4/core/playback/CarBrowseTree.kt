package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.library.LibraryText

// a folder to open or a file to play, as K4's createMediaFolder and createMediaItem; mimeType is K4's MIME_TYPE extra
data class CarBrowseItem(val id: String, val title: String, val browsable: Boolean, val mimeType: String? = null)

/**
 * K4's browse tree for Android Auto and other media browsers (PlayerService.onLoadChildren): in car mode the root lists
 * every selected folder; elsewhere it lists folders 2 and on, then the first folder's files. Any other id lists that
 * folder's files: its cached list, which is empty until the list refreshed it, sorted by name.
 */
class CarBrowseTree(
    private val selectedFolders: () -> List<String>,
    private val filesByName: (folder: String) -> List<String>,
    private val folderName: (folder: String) -> String,
) {
    fun children(parentId: String, carMode: Boolean): List<CarBrowseItem> {
        if (parentId != ROOT_ID) {
            return files(parentId)
        }
        val folders = selectedFolders()
        if (folders.isEmpty()) {
            return emptyList()
        }
        return when (carMode) {
            true -> folderItems(folders)
            false -> folderItems(folders.drop(1)) + files(folders[0])
        }
    }

    private fun folderItems(folders: List<String>) = folders.filter(String::isNotEmpty).map(::folder)

    private fun folder(folder: String) = CarBrowseItem(folder, folderName(folder), browsable = true, mimeType(folder))

    private fun files(folder: String): List<CarBrowseItem> = when (folder.isEmpty()) {
        true -> emptyList()
        false -> filesByName(folder).map { CarBrowseItem(it, LibraryText.formatFileName(it), browsable = false, mimeType(it)) }
    }

    companion object {
        const val ROOT_ID = "com.prettygoodcomputing.m4.player.PlaybackService.Root"
        const val MIME_TYPE_KEY = "MIME_TYPE"

        // K4's createMediaDescription: any id with ".mkv" in it, folders included
        fun mimeType(url: String): String? = if (url.contains(".mkv")) "video/x-matroska" else null
    }
}
