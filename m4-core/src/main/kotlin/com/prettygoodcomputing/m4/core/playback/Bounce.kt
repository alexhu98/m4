package com.prettygoodcomputing.m4.core.playback

import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.core.library.Jav

/**
 * K4's two rules for Next with its two file types (PlayerController.shouldBounce, playNext and
 * shouldStopPlayNextIfNowSingleFileType), rows 116 and 117. Every Next asks them: a file's end, a tap or swipe, the
 * notification, a car and an error's skip.
 */
object Bounce {
    const val AUTO_BOUNCE_PART_LENGTH_MAX = 65 * 60 * 1000L

    // zstream, xstream and xsync's x: folder, matched on the playing file's link as it is stored
    private val bounceFolders = listOf("zstream", "xstream", "%3Ax%2F")

    fun isBounceFolder(url: String): Boolean = bounceFolders.any { url.contains(it) }

    /**
     * The file Next plays from current: the next playable one, or, when the playing file should bounce, the previous
     * one, so one type doesn't play twice in a row; PLAYLIST_ENDED when none is left.
     */
    fun nextIndex(playlist: Playlist, current: Int, url: String, record: (String) -> FileItem, seekForwardOffset: Int): Int {
        val next = playlist.findNext(current, record)
        if (next == Playlist.PLAYLIST_ENDED) return next
        val previous = playlist.findPrevious(current, record)
        if (previous == Playlist.PLAYLIST_ENDED) return next
        val bounces = shouldBounce(url, record(url), record(playlist.urls[next]), record(playlist.urls[previous]), seekForwardOffset)
        return if (bounces) previous else next
    }

    // in a bounce folder, a playing file of 3 min or more, past its first 15 min less a forward seek when it runs over
    // 40 min, bounces when the next file is its own type and the previous one the other
    fun shouldBounce(url: String, current: FileItem, next: FileItem, previous: FileItem, seekForwardOffset: Int): Boolean {
        if (!isBounceFolder(url)) return false
        if (current.duration < PlaybackRules.REALLY_SHORT_DURATION) return false
        if (current.position < PlaybackRules.SHORT_DURATION - seekForwardOffset && current.duration > PlaybackRules.NORMAL_DURATION) {
            return false
        }
        if (Jav.isJav(current.name) != Jav.isJav(next.name)) return false
        return Jav.isJav(current.name) != Jav.isJav(previous.name)
    }

    /**
     * Next during a seek repeat with only one type left among the playable files stops, unless one file is left or the
     * next one lasts 1 ms to 65 min by its saved duration; the caller checks the repeat.
     */
    fun stopsWhenOneTypeLeft(playlist: Playlist, current: Int, record: (String) -> FileItem): Boolean {
        val items = playlist.urls.map(record)
        if (Jav.hasBothFileTypes(items)) return false
        if (items.count(Playlist::isPlayable) == 1) return false
        return nextDuration(playlist, current, record) !in 1..AUTO_BOUNCE_PART_LENGTH_MAX
    }

    // PlayerController.findNextDuration, whose maxOf(0, duration, minOf(duration, duration - position)) is the duration
    private fun nextDuration(playlist: Playlist, current: Int, record: (String) -> FileItem): Long =
        when (val next = playlist.findNext(current, record)) {
            Playlist.PLAYLIST_ENDED -> 0L
            else -> maxOf(0L, record(playlist.urls[next]).duration)
        }
}
