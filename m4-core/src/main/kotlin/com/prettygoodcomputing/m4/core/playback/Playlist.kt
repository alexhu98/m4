package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.remote.Cancelable
import com.prettygoodcomputing.m4.core.remote.Timers

sealed interface PlaylistMove {
    // no unfinished file left: playback pauses and the player closes
    data object Ended : PlaylistMove

    // item is the file's record with its start applied, to save before seeking to index at startPosition
    data class Play(val index: Int, val url: String, val startPosition: Long, val item: FileItem) : PlaylistMove
}

/**
 * K4's playlist (PlayerController): the folder's files rotated so the chosen one is first, and Next and Previous,
 * which skip finished, removed and errored files and stop after one pass round the list (M4's fix of rows 112 and 114).
 */
class Playlist(val urls: List<String>) {

    fun findNext(current: Int, record: (String) -> FileItem): Int = find(current, record, step = 1)

    fun findPrevious(current: Int, record: (String) -> FileItem): Int = find(current, record, step = -1)

    fun next(current: Int, playingDuration: Long, record: (String) -> FileItem): PlaylistMove =
        moveTo(findNext(current, record), playingDuration, record)

    fun previous(current: Int, playingDuration: Long, record: (String) -> FileItem): PlaylistMove =
        moveTo(findPrevious(current, record), playingDuration, record)

    private fun find(current: Int, record: (String) -> FileItem, step: Int): Int {
        var index = current
        repeat(urls.size - 1) {
            index = Math.floorMod(index + step, urls.size)
            if (isPlayable(record(urls[index]))) return index
        }
        return PLAYLIST_ENDED
    }

    private fun moveTo(index: Int, playingDuration: Long, record: (String) -> FileItem): PlaylistMove {
        if (index == PLAYLIST_ENDED) return PlaylistMove.Ended
        val url = urls[index]
        val start = PlaybackRules.startPoint(record(url), playingDuration)
        return PlaylistMove.Play(index, url, start.position, start.item)
    }

    companion object {
        const val PLAYLIST_ENDED = -1

        // the chosen file first and the rest in list order after it, wrapping round; a file not in the list goes first
        fun startingAt(url: String, files: List<String>): Playlist {
            val list = if (url in files) files else listOf(url) + files
            val index = list.indexOf(url)
            return Playlist(list.subList(index, list.size) + list.subList(0, index))
        }

        fun isPlayable(item: FileItem): Boolean = !item.deleted && !item.finished && !item.error
    }
}

/** K4's player screen closes 10 ms after the playlist ends (PlayerFragment.onPlayerStopped); a new end restarts the wait. */
class PlaylistEndCloser(private val timers: Timers, private val close: () -> Unit) {
    private var pending: Cancelable? = null

    fun playlistEnded() {
        pending?.cancel()
        pending = timers.post(FINISH_DELAY) {
            pending = null
            close()
        }
    }

    fun cancel() {
        pending?.cancel()
        pending = null
    }

    companion object {
        const val FINISH_DELAY = 10L
    }
}
