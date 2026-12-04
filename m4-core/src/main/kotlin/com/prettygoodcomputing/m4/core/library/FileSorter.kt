package com.prettygoodcomputing.m4.core.library

import java.util.Locale

enum class SortBy(val prefValue: String) {
    NAME("sort-by-name"),
    DATE("sort-by-date"),
    SIZE("sort-by-file-size"),
    DURATION("sort-by-duration");

    companion object {
        fun fromPrefValue(value: String): SortBy = entries.firstOrNull { it.prefValue == value } ?: NAME
    }
}

/**
 * K4's list order (DataStore.sortFileItemList and FileItemsFragment.findClosest). One instance serves every folder,
 * as K4's DataStore does: the size and duration scores it keeps per URL stay until a sort meets a file with no score.
 */
class FileSorter {
    private val scores = mutableMapOf<String, Long>()

    // the order K4 shows: the comparator, then for size and duration the non-JAV part of K4's alternateVideoType
    @Synchronized
    fun sort(items: List<FileItem>, sortBy: SortBy, portraitFirst: Boolean = true): List<FileItem> {
        if (items.size <= 1) {
            return items
        }
        if (items.any { it.url !in scores }) {
            scores.clear()
        }
        val sorted = items.sortedWith(comparator(items, sortBy, portraitFirst && hasRotatedVideo(items)))
        return when (sortBy) {
            SortBy.SIZE, SortBy.DURATION -> {
                val (finished, remaining) = sorted.partition { it.finished }
                remaining.reversed() + finished
            }
            SortBy.NAME, SortBy.DATE -> sorted
        }
    }

    // the selection once the list changes: the same file while it is listed; for a file that left the list, compared in the comparator's order, not the shown one
    @Synchronized
    fun findClosest(shown: List<FileItem>, selected: FileItem, sortBy: SortBy): FileItem? {
        shown.firstOrNull { it.url == selected.url }?.let { return it }
        val compare = comparator(shown, sortBy, hasRotatedVideo(shown))
        val before = shown.firstOrNull { compare.compare(it, selected) < 0 }
        val after = shown.firstOrNull { compare.compare(it, selected) >= 0 }
        val result = after ?: before
        return if (result != null && result.url == shown.last().url) null else result
    }

    // K4's clearAllCalculatedSortScore, when a folder's options change
    @Synchronized
    fun clearScores() {
        scores.clear()
    }

    internal fun comparator(items: List<FileItem>, sortBy: SortBy, hasRotatedVideo: Boolean): Comparator<FileItem> {
        val maxFileSize = maxOrDefault(items, sortBy) { it.fileSize }
        val maxDuration = maxOrDefault(items, sortBy) { it.duration }
        val count = items.size
        val rotated: (FileItem) -> String = { if (it.rotated) "A" else "B" }
        val bySize: (FileItem) -> Long = { -scoreBySize(it, maxFileSize, maxDuration, count) }
        val byDuration: (FileItem) -> Long = { -scoreByDuration(it, maxFileSize, maxDuration, count) }
        val byName: (FileItem) -> String = { it.name.lowercase(Locale.getDefault()) }
        val byDate: (FileItem) -> Long = { it.lastModified }
        return when (sortBy) {
            SortBy.DATE -> if (hasRotatedVideo) compareBy(rotated, byDate) else compareBy(byDate)
            SortBy.SIZE -> if (hasRotatedVideo) compareBy(rotated, bySize) else compareBy(bySize)
            SortBy.DURATION -> if (hasRotatedVideo) compareBy(rotated, byDuration) else compareBy(byDuration)
            SortBy.NAME -> if (hasRotatedVideo) compareBy(rotated, byName) else compareBy(byName)
        }
    }

    private fun maxOrDefault(items: List<FileItem>, sortBy: SortBy, value: (FileItem) -> Long): Long {
        val max = when (sortBy) {
            SortBy.SIZE, SortBy.DURATION -> items.maxOfOrNull(value) ?: 0L
            SortBy.NAME, SortBy.DATE -> 0L
        }
        return if (max == 0L) UNKNOWN_MAX else max
    }

    private fun scoreBySize(item: FileItem, maxFileSize: Long, maxDuration: Long, count: Int): Long =
        scores.getOrPut(item.url) {
            val size = item.fileSize.toDouble() / maxFileSize
            val duration = item.duration.toDouble() / maxDuration
            val score = when {
                count <= NUDGE_MIN_COUNT -> size
                duration < 0.005 -> minOf(size, duration)
                duration > 0.995 -> maxOf(size, duration)
                else -> size
            }
            (score * SCORE_SCALE).toLong()
        }

    private fun scoreByDuration(item: FileItem, maxFileSize: Long, maxDuration: Long, count: Int): Long =
        scores.getOrPut(item.url) {
            val size = item.fileSize.toDouble() / maxFileSize
            val duration = item.duration.toDouble() / maxDuration
            val score = when {
                count <= NUDGE_MIN_COUNT -> duration
                size < 0.01 -> minOf(size, duration)
                size > 0.99 -> maxOf(size, duration)
                else -> duration
            }
            (score * SCORE_SCALE).toLong()
        }

    companion object {
        private const val UNKNOWN_MAX = 100_000_000L
        private const val NUDGE_MIN_COUNT = 10
        private const val SCORE_SCALE = 100_000_000.0

        fun hasRotatedVideo(items: List<FileItem>): Boolean = items.any { it.rotated }
    }
}
