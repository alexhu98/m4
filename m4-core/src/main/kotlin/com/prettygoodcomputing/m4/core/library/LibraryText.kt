package com.prettygoodcomputing.m4.core.library

import java.net.URLDecoder

// K4's progress icons, named after its ic_progress_* drawables
enum class ProgressIcon(val drawableName: String) {
    NOT_STARTED("ic_progress_0"),
    STARTED("ic_progress_1"),
    QUARTER("ic_progress_25"),
    HALF("ic_progress_50"),
    THREE_QUARTERS("ic_progress_75"),
    FINISHED("ic_progress_100"),
}

// K4's Formatter, in the phone's locale as K4's is
object LibraryText {
    // Media3's C.TIME_UNSET
    const val TIME_UNSET = Long.MIN_VALUE + 1

    fun formatFileSize(fileSize: Long): String = if (fileSize == 0L) "" else "%dM".format(fileSize / 1024 / 1024)

    fun formatTime(time: Long, showZero: Boolean = false, suffix: String = ""): String {
        if ((!showZero && time == 0L) || time == TIME_UNSET) {
            return ""
        }
        val seconds = time / 1000L % 60
        val minutes = (time / 60000L) % 60
        val hours = time / 3600000
        if (hours > 0) {
            return "%d:%02d:%02d".format(hours, minutes, seconds) + suffix
        }
        return "%d:%02d".format(minutes, seconds) + suffix
    }

    fun formatFolderSize(folderSize: Long): String = "%.1fG".format(folderSize / 1024.0 / 1024.0 / 1024.0)

    // volumeName gives the saved or the system's name of a removable volume, or "" when it has none
    fun formatFolderName(url: String, volumeName: (url: String, uuid: String) -> String): String {
        var name = URLDecoder.decode(url, "UTF-8").substringAfterLast("/")
        val tokens = name.split(":")
        if (tokens.size > 1) {
            val uuid = tokens[0]
            val folder = tokens[1]
            if (uuid == "primary") {
                name = folder
            } else if (volumeName(url, uuid).isNotEmpty()) {
                name = folder
            } else {
                val dashes = uuid.split("-")
                if (dashes.size > 4) {
                    name = dashes[0] + "://" + folder
                }
            }
        }
        return name
    }

    fun formatFileName(url: String): String =
        URLDecoder.decode(url, "UTF-8").substringAfterLast("/").substringAfterLast(":").substringBeforeLast(".").replace(".m4", "")

    fun progressIcon(item: FileItem): ProgressIcon = with(item) {
        when {
            finished -> ProgressIcon.FINISHED
            position > 0 && duration > 0 -> {
                val progress = position * 100 / duration
                when {
                    progress >= 75 -> ProgressIcon.THREE_QUARTERS
                    progress >= 50 -> ProgressIcon.HALF
                    progress >= 25 -> ProgressIcon.QUARTER
                    else -> ProgressIcon.STARTED
                }
            }
            else -> ProgressIcon.NOT_STARTED
        }
    }
}
