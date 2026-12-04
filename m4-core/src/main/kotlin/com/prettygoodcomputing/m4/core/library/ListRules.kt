package com.prettygoodcomputing.m4.core.library

enum class ResumeAction { NONE, REFRESH, SHOW_SAVED_LIST }

sealed class ListVolumeUp {
    data class Play(val item: FileItem) : ListVolumeUp()
    data object RaiseVolume : ListVolumeUp()
}

// K4's list screen rules (MainActivity)
object ListRules {
    const val TIME_TO_USE_LAST_SELECTED_FOLDER = 5 * 60 * 1000L
    const val AUTO_REFRESH_TIME = 60 * 60 * 1000L
    const val PLAYLIST_ITEM_NEAR_ENDING = 5 * 60 * 1000L

    // the folder to open at launch: the last one, if data was saved in the last 5 min, else the first; times are wall clock
    fun launchFolderIndex(selectedFolders: List<String>, lastSelectedFolder: String, lastUpdateTime: Long, now: Long): Int {
        val folderIndex = selectedFolders.indexOf(lastSelectedFolder)
        return if (folderIndex >= 0 && now - lastUpdateTime < TIME_TO_USE_LAST_SELECTED_FOLDER) folderIndex else 0
    }

    // coming back to the list after over 1 hour away rescans; times are since boot, and 0 means never paused
    fun onResume(folderCount: Int, lastPauseTime: Long, now: Long): ResumeAction = when {
        folderCount <= 0 -> ResumeAction.NONE
        lastPauseTime > 0 && now - lastPauseTime > AUTO_REFRESH_TIME -> ResumeAction.REFRESH
        else -> ResumeAction.SHOW_SAVED_LIST
    }

    // what the play button and volume up play: the selected file, or the first one if it isn't in the list
    fun itemToPlay(files: List<FileItem>, selectedUrl: String): FileItem? =
        files.firstOrNull { it.url == selectedUrl } ?: files.firstOrNull()

    fun volumeUp(files: List<FileItem>, selectedUrl: String): ListVolumeUp =
        itemToPlay(files, selectedUrl)?.let { ListVolumeUp.Play(it) } ?: ListVolumeUp.RaiseVolume

    // marks all finished, or unmarks them if all already are; a file within 5 min of its end goes back to the start
    fun toggleFinished(items: List<FileItem>): List<FileItem> {
        val finished = !items.all { it.finished }
        return items.map { item ->
            val position = if (shouldResetPosition(item.position, item.duration)) RESTART_POSITION else item.position
            item.copy(position = position, finished = finished)
        }
    }

    private fun shouldResetPosition(position: Long, duration: Long): Boolean =
        position > 0 && duration > 0 && position + PLAYLIST_ITEM_NEAR_ENDING > duration

    private const val RESTART_POSITION = 1L
}
