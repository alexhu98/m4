package com.prettygoodcomputing.m4.store

import android.content.Context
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
 * Local folders through the Storage Access Framework, as K4 lists them with DocumentFile: a picked tree's files with
 * the same URLs, read in one query. A query that fails or returns nothing gives an empty list, as DocumentFile's
 * listFiles does, so a folder that can no longer be read counts as empty; a folder URL that isn't a tree throws.
 */
class SafFolders(context: Context, private val log: M4Log) : LocalFolderSource {
    private val resolver = context.applicationContext.contentResolver

    override suspend fun list(folder: String): List<LocalFile> = withContext(Dispatchers.IO) {
        val tree = Uri.parse(folder)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        try {
            val files = mutableListOf<LocalFile>()
            resolver.query(children, CHILD_COLUMNS, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val url = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)).toString()
                    files += LocalFile(url, cursor.longOrZero(1), cursor.longOrZero(2))
                }
            }
            files
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(TAG, "Failed query: $children", e)
            emptyList()
        }
    }

    // K4 reads a pointer only when it exists and is a file
    override suspend fun readText(url: String): String? = withContext(Dispatchers.IO) {
        val uri = Uri.parse(url)
        val mimeType = resolver.query(uri, arrayOf(Document.COLUMN_MIME_TYPE), null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else null
        }
        if (mimeType.isNullOrEmpty() || mimeType == Document.MIME_TYPE_DIR) {
            return@withContext null
        }
        resolver.openInputStream(uri)?.use { String(it.readBytes()) }
    }

    private fun android.database.Cursor.longOrZero(column: Int): Long = if (isNull(column)) 0L else getLong(column)

    private companion object {
        const val TAG = "SafFolders"
        val CHILD_COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
    }
}
