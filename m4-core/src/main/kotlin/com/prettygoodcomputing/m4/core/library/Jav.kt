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
        val listed = items.filter { !it.deleted && !it.error && (includeFinished || !it.finished) }
        val javCount = listed.count { isJav(it.name) }
        return javCount > 0 && listed.size != javCount
    }
}
