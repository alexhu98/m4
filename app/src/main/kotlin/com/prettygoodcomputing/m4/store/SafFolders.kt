package com.prettygoodcomputing.m4.store

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.store.LocalFile
import com.prettygoodcomputing.m4.core.store.LocalFolderSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * Local folders through the Storage Access Framework, as K4 lists and changes them with DocumentFile: a picked tree's files with
 * the same URLs, read in one query. A query that returns nothing gives an empty list and one that fails gives the files
 * read before it failed, as DocumentFile's listFiles does, so a folder that can no longer be read counts as empty; a
 * size or time that can't be read is 0, as DocumentFile's length and lastModified give; a folder URL that isn't a tree
 * throws.
 */
class SafFolders(context: Context, private val log: M4Log) : LocalFolderSource {
    private val resolver = context.applicationContext.contentResolver

    override suspend fun list(folder: String): List<LocalFile> = withContext(Dispatchers.IO) {
        val tree = Uri.parse(folder)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val files = mutableListOf<LocalFile>()
        try {
            resolver.query(children, CHILD_COLUMNS, null, null)?.use { cursor ->
                val id = cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
                val size = cursor.getColumnIndex(Document.COLUMN_SIZE)
                val lastModified = cursor.getColumnIndex(Document.COLUMN_LAST_MODIFIED)
                while (cursor.moveToNext()) {
                    val url = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(id)).toString()
                    files += LocalFile(url, cursor.longOrZero(size), cursor.longOrZero(lastModified))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(TAG, "Failed query: $children", e)
        }
        files
    }

    // K4 reads a pointer only when it exists and is a file
    override suspend fun readText(url: String): String? = withContext(Dispatchers.IO) {
        val uri = Uri.parse(url)
        val mimeType = try {
            resolver.query(uri, arrayOf(Document.COLUMN_MIME_TYPE), null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(TAG, "Failed query: $uri", e)
            null
        }
        if (mimeType.isNullOrEmpty() || mimeType == Document.MIME_TYPE_DIR) {
            return@withContext null
        }
        resolver.openInputStream(uri)?.use { String(it.readBytes()) }
    }

    override fun exists(url: String): Boolean {
        val uri = Uri.parse(url)
        if (uri.scheme != CONTENT) {
            return false
        }
        return try {
            resolver.query(uri, arrayOf(Document.COLUMN_DOCUMENT_ID), null, null)?.use { it.count > 0 } ?: false
        } catch (e: Exception) {
            log.w(TAG, "Failed query: $uri", e)
            false
        }
    }

    override suspend fun hasFile(url: String, name: String): Boolean = withContext(Dispatchers.IO) {
        val tree = Uri.parse(url)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        try {
            resolver.query(children, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null)?.use { cursor ->
                var found = false
                while (!found && cursor.moveToNext()) {
                    found = cursor.getString(0) == name
                }
                found
            } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(TAG, "Failed query: $children", e)
            false
        }
    }

    override suspend fun createTextFile(url: String, name: String) {
        withContext(Dispatchers.IO) {
            try {
                DocumentsContract.createDocument(resolver, treeRoot(Uri.parse(url)), TEXT_PLAIN, name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.w(TAG, "Failed create: $name", e)
            }
        }
    }

    override suspend fun delete(url: String): Boolean = withContext(Dispatchers.IO) {
        try {
            DocumentsContract.deleteDocument(resolver, Uri.parse(url))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(TAG, "Failed delete: $url", e)
            false
        }
    }

    // DocumentFile.fromTreeUri in documentfile 1.0.0: the picked folder, for a file's URL too
    private fun treeRoot(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun Cursor.longOrZero(column: Int): Long = try {
        if (column < 0 || isNull(column)) 0L else getLong(column)
    } catch (_: Exception) {
        0L
    }

    private companion object {
        const val TAG = "SafFolders"
        const val CONTENT = "content"
        const val TEXT_PLAIN = "text/plain"
        val CHILD_COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
    }
}
