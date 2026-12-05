package com.prettygoodcomputing.m4.testing

import com.prettygoodcomputing.m4.core.store.FolderUrls
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.core.store.LocalFolderSource
import com.prettygoodcomputing.m4.core.store.StreamingFile
import com.prettygoodcomputing.m4.core.store.StreamingFolderSource
import java.net.URLEncoder

/** Local folders in SAF's URL shapes: a folder is a tree URL and its files are `<tree>/document/<id>%2F<name>`. */
class FakeLocalFolders : LocalFolderSource {
    val listings = mutableMapOf<String, List<LocalFile>?>()
    val texts = mutableMapOf<String, String>()
    var error: Exception? = null
    var onRead: (String) -> Unit = {}

    override suspend fun list(folder: String): List<LocalFile>? {
        error?.let { throw it }
        return listings[folder]
    }

    override suspend fun readText(url: String): String? {
        onRead(url)
        return texts[url]
    }

    override fun exists(url: String): Boolean = listings[FolderUrls.parseSelectedFolder(url)].orEmpty().any { it.url == url }

    override suspend fun hasFile(url: String, name: String): Boolean = exists(fileUrl(FolderUrls.parseSelectedFolder(url), name))

    // as the provider names a text file
    override suspend fun createTextFile(url: String, name: String) {
        val folder = FolderUrls.parseSelectedFolder(url)
        listings[folder] = listings[folder].orEmpty() + LocalFile(fileUrl(folder, "$name.txt"), 0L, 0L)
    }

    override suspend fun delete(url: String): Boolean {
        val folder = FolderUrls.parseSelectedFolder(url)
        val listing = listings[folder].orEmpty()
        listings[folder] = listing.filter { it.url != url }
        return listing.any { it.url == url }
    }

    companion object {
        fun folder(id: String): String = "content://com.android.externalstorage.documents/tree/${encode("primary:$id")}"

        fun fileUrl(folder: String, name: String): String {
            val id = java.net.URLDecoder.decode(folder.substringAfterLast("/tree/"), "UTF-8")
            return "$folder/document/${encode("$id/$name")}"
        }

        private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    }
}

/** The streaming server: each folder name's file list, or an empty list for a folder it doesn't answer for (down). */
class FakeStreamingFolders(private val serverPath: String = "http://192.0.2.1:8003/") : StreamingFolderSource {
    val listings = mutableMapOf<String, List<StreamingFile>>()

    override fun serverPath(): String = serverPath

    override suspend fun folders(): List<String> = listings.keys.map { folder(it) }

    override suspend fun list(folderName: String): List<StreamingFile> = listings[folderName].orEmpty()

    // the folder as K4's Folders screen saves it: the server's folder link, then /-/ and its name
    fun folder(name: String): String = "${serverPath}media/$name/-/$name"

    fun fileUrl(name: String, file: String): String = "${serverPath}media/$name/$file"
}
