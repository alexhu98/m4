package com.prettygoodcomputing.m4.testing

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** K4's list rules, recorded by K4's LibraryRecordingTest on an emulator; k4-library.json is a byte-identical copy. */
object K4Library {
    @Serializable
    data class Environment(val sdk: Int, val locale: String)

    @Serializable
    data class SortFile(
        val name: String,
        val fileSize: Long,
        val duration: Long,
        val lastModified: Long,
        val rotated: Boolean,
        val finished: Boolean,
    )

    @Serializable
    data class SortStep(val files: List<SortFile>, val sorted: List<String>, val compared: List<String>)

    @Serializable
    data class SortCase(val name: String, val sortBy: String, val steps: List<SortStep>)

    @Serializable
    data class ClosestCase(val name: String, val sortBy: String, val files: List<SortFile>, val selected: SortFile, val closest: String)

    @Serializable
    data class PageSample(val page: Int, val folderIndex: Int, val pageInSameLap: Int?)

    @Serializable
    data class PagerCase(val folderCount: Int, val pageCount: Int, val startPage: Int, val samples: List<PageSample>)

    @Serializable
    data class ProgressCase(val position: Long, val duration: Long, val finished: Boolean, val icon: String)

    @Serializable
    data class TimeCase(val time: Long, val showZero: Boolean, val suffix: String, val text: String)

    @Serializable
    data class SizeCase(val size: Long, val text: String)

    @Serializable
    data class FileNameCase(val url: String, val text: String)

    @Serializable
    data class Recording(
        val about: String,
        val environment: Environment,
        val sorts: List<SortCase>,
        val closest: List<ClosestCase>,
        val pager: List<PagerCase>,
        val progressIcons: List<ProgressCase>,
        val times: List<TimeCase>,
        val fileSizes: List<SizeCase>,
        val folderSizes: List<SizeCase>,
        val fileNames: List<FileNameCase>,
    )

    const val SORT_BY_NAME = "sort-by-name"
    const val SORT_BY_DATE = "sort-by-date"
    const val SORT_BY_SIZE = "sort-by-file-size"
    const val SORT_BY_DURATION = "sort-by-duration"

    fun load(): Recording {
        val text = K4Library::class.java.getResource("/k4-library.json")?.readText()
            ?: error("k4-library.json is missing from test-fixtures' resources")
        return Json.decodeFromString(text)
    }
}
