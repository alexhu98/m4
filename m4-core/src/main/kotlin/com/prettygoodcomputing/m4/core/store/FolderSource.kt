package com.prettygoodcomputing.m4.core.store

import java.net.URLDecoder

/** A file in a local folder's listing: its content URL, size in bytes and last change time. */
data class LocalFile(val url: String, val length: Long, val lastModified: Long)

/** A file in the streaming server's folder list, as K4's StreamingMediaFile holds it; the duration is in seconds. */
data class StreamingFile(
    val url: String,
    val fileSize: Long,
    val lastModified: Long,
    val duration: Long,
    val width: Int,
    val height: Int,
)

/**
 * Local folders (step 6): null or empty when the folder holds nothing; an error is thrown. The file actions work as
 * K4's DocumentFile calls do, in the picked folder that holds the file (`fromTreeUri` of a file's URL is its tree's
 * root in documentfile 1.0.0, K4's).
 */
interface LocalFolderSource {
    suspend fun list(folder: String): List<LocalFile>?
    suspend fun readText(url: String): String?

    // DocumentFile.fromSingleUri(url).exists(): false for a link that isn't a document's
    fun exists(url: String): Boolean

    // DocumentFile.fromTreeUri(url).findFile(name) found a file
    suspend fun hasFile(url: String, name: String): Boolean

    // DocumentFile.fromTreeUri(url).createFile("text/plain", name): the provider adds ".txt"
    suspend fun createTextFile(url: String, name: String)

    // DocumentFile.delete: true when the file was deleted
    suspend fun delete(url: String): Boolean
}

/** The streaming server: its folders as the Folders screen saves them, and a folder's files; empty when it is down or fails. */
interface StreamingFolderSource {
    fun serverPath(): String
    suspend fun folders(): List<String>
    suspend fun list(folderName: String): List<StreamingFile>
}

/** K4's StreamingMediaAction names for `POST api/media`. */
enum class StreamingAction { MOVE, FLAG, DELETE }

/** K4's StreamingMediaResult. */
data class StreamingResult(val success: Boolean, val message: String)

/** The streaming server's file actions: its result, or null when it is unset, down or fails. */
interface StreamingFileActions {
    suspend fun execute(action: StreamingAction, list: List<String>): StreamingResult?
}

// K4's folder and link parsing (DataStore.parseSelectedFolder, encodeStreamingFolderName and the two parsers)
object FolderUrls {
    private const val STREAMING_FOLDER_SEPARATOR = "/-/"

    fun isStreamingLink(url: String): Boolean = url.startsWith("http")

    fun parseSelectedFolder(url: String): String = when (isStreamingLink(url)) {
        true -> url.substringBeforeLast("/")
        false -> url.substringBefore("/document/")
    }

    fun encodeStreamingFolderName(url: String, name: String): String = "$url$STREAMING_FOLDER_SEPARATOR$name"

    fun parseStreamingFolderName(url: String): String = URLDecoder.decode(url, "UTF-8").substringAfterLast("/")

    fun parseStreamingFolderUrl(url: String): String = url.substringBeforeLast(STREAMING_FOLDER_SEPARATOR)

    // the storage volume a folder is on, read from the text after its last slash; "primary" when it names none
    fun parseUuid(url: String): String {
        val decoded = try {
            URLDecoder.decode(url, "UTF-8")
        } catch (_: IllegalArgumentException) {
            url
        }
        val tokens = decoded.substringAfterLast("/").split(":")
        return if (tokens.size > 1) tokens[0] else PRIMARY_VOLUME
    }

    const val PRIMARY_VOLUME = "primary"

    // the key a folder's options are saved under: a streaming folder's link without its name
    fun optionsKey(folder: String): String = when (folder.contains(STREAMING_FOLDER_SEPARATOR)) {
        true -> parseStreamingFolderUrl(folder)
        false -> folder
    }
}
