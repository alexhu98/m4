package com.prettygoodcomputing.m4.core.library

/**
 * K4's two file types (DataStore.isJav, hasPrefix and hasBothFileTypes): a name with JAPANHDV, S-CUTE or CARIB in it,
 * or the whole name shaped like "XX ABC-123…", is JAV; every other file is the other type.
 */
object Jav {
    private val javShape = Regex("[A-Z][A-Z] \\d*[A-Z][A-Z0-9]+-\\d+.*")
    private val prefix = Regex("^[A-Z][A-Z] .*")

    fun isJav(name: String): Boolean = when {
        name.contains("JAPANHDV") -> true
        name.contains("S-CUTE") -> true
        name.contains("CARIB") -> true
        javShape.matches(name) -> true
        else -> false
    }

    fun hasPrefix(name: String): Boolean = prefix.matches(name)

    // both types among the files neither deleted nor failed, and unless includeFinished, not finished
    fun hasBothFileTypes(items: List<FileItem>, includeFinished: Boolean = false): Boolean {
        val listed = listed(items, includeFinished)
        val javCount = listed.count { isJav(it.name) }
        return javCount > 0 && listed.size != javCount
    }

    // idea 8: while the files hold both types, finished ones included, the unfinished files of each, JAV first
    fun unfinishedCounts(items: List<FileItem>): UnfinishedCounts? {
        if (!hasBothFileTypes(items, includeFinished = true)) return null
        val unfinished = listed(items, includeFinished = false)
        val javCount = unfinished.count { isJav(it.name) }
        return UnfinishedCounts(jav = javCount, other = unfinished.size - javCount)
    }

    private fun listed(items: List<FileItem>, includeFinished: Boolean): List<FileItem> =
        items.filter { !it.deleted && !it.error && (includeFinished || !it.finished) }
}

/** A folder's unfinished JAV and other files, as the player's info bar shows them: "10:4". */
data class UnfinishedCounts(val jav: Int, val other: Int) {
    override fun toString(): String = "$jav:$other"
}
