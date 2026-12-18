package com.prettygoodcomputing.m4.core.library

import kotlin.math.max
import kotlin.math.min

enum class ResumeAction { NONE, REFRESH, SHOW_SAVED_LIST }

// where the list scrolls to bring the selection into view: the row index to put at the top, or at the bottom
data class ListScroll(val index: Int, val atBottom: Boolean)

sealed class ListVolumeUp {
    data class Play(val item: FileItem) : ListVolumeUp()
    data object RaiseVolume : ListVolumeUp()
}

// K4's list screen rules (MainActivity)
object ListRules {
    const val TIME_TO_USE_LAST_SELECTED_FOLDER = 5 * 60 * 1000L
    const val AUTO_REFRESH_TIME = 60 * 60 * 1000L
    const val PLAYLIST_ITEM_NEAR_ENDING = 5 * 60 * 1000L
    const val SMOOTH_SCROLL_MIN_MILLIS = 250
    const val SMOOTH_SCROLL_MAX_MILLIS = 600
    const val SMOOTH_SCROLL_DP_PER_MS = 4f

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

    // FileItemsFragment.setSelectedItem: a selection off screen scrolls to near the middle, from the rows wholly on
    // screen (first to last); RecyclerView's scrollToPosition puts a row above at the top and a row below at the bottom
    fun scrollToSelection(index: Int, first: Int, last: Int, size: Int): ListScroll? {
        if (index < 0 || first < 0 || last < 0 || index in first..last) {
            return null
        }
        val onScreen = last - first + 1
        return when (index < first) {
            true -> ListScroll(max(index - (onScreen / 2 - 1), 0), atBottom = false)
            false -> ListScroll(min(index + onScreen / 2 + 1, size - 1), atBottom = true)
        }
    }

    // FileItemsFragment.smoothScrollToCenter: the scroll in px that brings row index to the middle of a view viewHeight
    // tall, from the top and index of the first row wholly on screen and the rows' height
    fun scrollToCenter(firstTop: Int, first: Int, index: Int, rowHeight: Int, viewHeight: Int): Int =
        firstTop + (index - first) * rowHeight - (viewHeight - rowHeight) / 2

    // FileItemsFragment.smoothScrollToCenter's length for a scroll of distanceDp: 250 ms and 1 ms per 4 dp, at most 600 ms
    fun smoothScrollMillis(distanceDp: Float): Int =
        (SMOOTH_SCROLL_MIN_MILLIS + distanceDp / SMOOTH_SCROLL_DP_PER_MS).toInt().coerceAtMost(SMOOTH_SCROLL_MAX_MILLIS)

    // marks all finished, or unmarks them if all already are; a file within 5 min of its end goes back to the start
    fun toggleFinished(items: List<FileItem>): List<FileItem> {
        val finished = !items.all { it.finished }
        return items.map { item ->
            val position = if (shouldResetPosition(item.position, item.duration)) RESTART_POSITION else item.position
            item.copy(position = position, finished = finished)
        }
    }

    // MainActivity.updateActionModeTitle: "selected / total, size" over the selected files' sizes; null with none selected
    fun selectionTitle(selectedSizes: List<Long>, total: Int): String? = when {
        selectedSizes.isEmpty() -> null
        else -> "${selectedSizes.size} / $total, ${LibraryText.formatFolderSize(selectedSizes.sum())}"
    }

    // FileItemRecyclerViewAdapter's tap in selection mode: the file joins the selection, or leaves it when it's in it
    fun toggleSelected(selection: List<String>, url: String): List<String> =
        if (url in selection) selection - url else selection + url

    // MainActivity.selectAll: every row selected, or none when all already are (by count, as K4), which ends the mode
    fun selectAll(selection: List<String>, files: List<String>): List<String> =
        if (selection.size == files.size) emptyList() else files

    private fun shouldResetPosition(position: Long, duration: Long): Boolean =
        position > 0 && duration > 0 && position + PLAYLIST_ITEM_NEAR_ENDING > duration

    private const val RESTART_POSITION = 1L
}
