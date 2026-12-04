package com.prettygoodcomputing.m4.core.library

import java.net.URLDecoder
import kotlinx.serialization.Serializable

// K4's per-file record (FileItem.kt), with its field names and defaults
@Serializable
data class FileItem(
    val url: String,
    val alt: String = "",
    val position: Long = 0L,
    val duration: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val rotated: Boolean = false,
    val resizeMode: Int = -1,
    val scaleFactor: Float = 0.0f,
    val finished: Boolean = false,
    val fileSize: Long = 0L,
    val deleted: Boolean = false,
    val error: Boolean = false,
    val lastModified: Long = 0L,
    val streamingUrl: String = "",
    val lastUpdated: Long = 0L,
) {
    val name: String by lazy { URLDecoder.decode(url, "UTF-8").substringAfterLast("/") }
}
