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
 * K4's list order (DataStore.sortFileItemList and FileItemsFragment.findClosest), but for one difference: in the size
 * and duration sorts a JAV file scores by its size or duration alone, where K4 nudges every file in a folder of more
 * than 10 by the other measure (row 414). One instance serves every folder, as K4's DataStore does: the size and
 * duration scores it keeps per URL stay until a sort meets a file with no score.
 */
class FileSorter {
    private val scores = mutableMapOf<String, Long>()

    // the order K4 shows: the comparator, then K4's alternateVideoType, which TimeProfile.alternateVideoType keeps on
    @Synchronized
    fun sort(items: List<FileItem>, sortBy: SortBy, portraitFirst: Boolean = true): List<FileItem> {
        if (items.size <= 1) {
            return items
        }
        if (items.any { it.url !in scores }) {
            scores.clear()
        }
        val sorted = items.sortedWith(comparator(items, sortBy, portraitFirst && hasRotatedVideo(items)))
        return alternateVideoType(sorted, sortBy)
    }

    // size and duration: unfinished JAV, the other unfinished files reversed, then the finished JAV and other files;
    // name and date: the smaller type spread through the larger
    private fun alternateVideoType(sorted: List<FileItem>, sortBy: SortBy): List<FileItem> {
        val (jav, others) = sorted.partition { Jav.isJav(it.name) }
        return when (sortBy) {
            SortBy.SIZE, SortBy.DURATION -> interleaveBySize(jav, others)
            SortBy.NAME, SortBy.DATE -> interleave(jav, others)
        }
    }

    private fun interleaveBySize(jav: List<FileItem>, others: List<FileItem>): List<FileItem> {
        val (finishedJav, remainingJav) = jav.partition { it.finished }
        val (finishedOthers, remainingOthers) = others.partition { it.finished }
        return remainingJav + remainingOthers.reversed() + finishedJav + finishedOthers
    }

    // DataStore.interleaveLists: list2's files go into list1 one place apart, a place further each time the step passes
    // the ratio; the shorter list is always list1, starting at index 1 when it is the JAV list and 0 when it isn't
    private fun interleave(list1: List<FileItem>, list2: List<FileItem>, insertIndex: Int = 1): List<FileItem> = when {
        list1.isEmpty() -> list2
        list2.isEmpty() -> list1
        ratio(list2, list1) < 1.0 -> interleave(list2, list1, 0)
        else -> {
            var index = insertIndex
            val interval = ratio(list2, list1)
            var step = 0.0
            list1.toMutableList().also { merged ->
                list2.forEach {
                    var increment = 1
                    merged.add(minOf(merged.size, index), it)
                    step += 1.0
                    if (step >= interval) {
                        step -= interval
                        increment++
                    }
                    index += increment
                }
            }
        }
    }

    private fun ratio(list1: List<FileItem>, list2: List<FileItem>) = list1.size.toDouble() / list2.size.toDouble()

    // the selection once the list changes: the same file while it is listed; for a file that left the list, the row
    // shown where it was shown (P5-D63), or the first row when it was shown last; never the last row, as K4
    @Synchronized
    fun findClosest(shown: List<FileItem>, selected: FileItem, sortBy: SortBy, portraitFirst: Boolean = true): FileItem? {
        shown.firstOrNull { it.url == selected.url }?.let { return it }
        if (shown.isEmpty()) {
            return null
        }
        val withSelected = listOf(selected) + shown
        val scored = scores.keys.toSet()
        val compare = comparator(withSelected, sortBy, portraitFirst && hasRotatedVideo(withSelected))
        val place = alternateVideoType(withSelected.sortedWith(compare), sortBy).indexOfFirst { it.url == selected.url }
        scores.keys.retainAll(scored)
        return rowInPlace(shown, place)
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
                count <= NUDGE_MIN_COUNT || Jav.isJav(item.name) -> size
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
                count <= NUDGE_MIN_COUNT || Jav.isJav(item.name) -> duration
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

        // the row at a file's place once it left the list, the first row when it was shown last; never the last row, as K4
        fun <T> rowInPlace(shown: List<T>, place: Int): T? {
            val result = shown.getOrElse(place) { shown.firstOrNull() ?: return null }
            return if (result == shown.last()) null else result
        }
    }
}
