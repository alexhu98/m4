package com.prettygoodcomputing.m4.store

import android.Manifest
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException

/**
 * Android's external storage documents provider for Robolectric, backed by a folder: document `<volume>:<path>` is
 * the file `<volume>/<path>` under it. Set [failing] to make every query fail, as an unplugged drive's does, and
 * [unreadableSizes] to give each file's size as text that isn't a number.
 */
class FakeDocumentsProvider : DocumentsProvider() {
    lateinit var root: File
    var failing = false
    var unreadableSizes = false

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(projection ?: arrayOf(Root.COLUMN_ROOT_ID))

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        failIfFailing()
        val cursor = MatrixCursor(projection ?: ALL_COLUMNS)
        val file = fileOf(documentId)
        if (file.exists()) {
            addRow(cursor, documentId, file)
        }
        return cursor
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        failIfFailing()
        val cursor = MatrixCursor(projection ?: ALL_COLUMNS)
        val folder = fileOf(parentDocumentId)
        val children = folder.listFiles() ?: throw FileNotFoundException(parentDocumentId)
        for (child in children.sortedBy { it.name }) {
            addRow(cursor, "$parentDocumentId/${child.name}", child)
        }
        return cursor
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        failIfFailing()
        return ParcelFileDescriptor.open(fileOf(documentId), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    // as Android's external storage provider names a new file: a text file gets ".txt", and a taken name " (1)" and on
    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        failIfFailing()
        val folder = fileOf(parentDocumentId)
        val extension = if (mimeType == "text/plain" && !displayName.endsWith(".txt")) ".txt" else ""
        val name = generateSequence(0) { it + 1 }
            .map { n -> if (n == 0) "$displayName$extension" else "$displayName ($n)$extension" }
            .first { !File(folder, it).exists() }
        File(folder, name).createNewFile()
        return "$parentDocumentId/$name"
    }

    override fun deleteDocument(documentId: String) {
        failIfFailing()
        if (!fileOf(documentId).delete()) {
            throw FileNotFoundException(documentId)
        }
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = documentId.startsWith("$parentDocumentId/")

    private fun failIfFailing() {
        if (failing) {
            throw FileNotFoundException("volume unplugged")
        }
    }

    private fun fileOf(documentId: String): File = File(root, documentId.replaceFirst(':', '/'))

    private fun addRow(cursor: MatrixCursor, documentId: String, file: File) {
        val row = cursor.newRow()
        row.add(Document.COLUMN_DOCUMENT_ID, documentId)
        row.add(Document.COLUMN_DISPLAY_NAME, file.name)
        row.add(Document.COLUMN_MIME_TYPE, if (file.isDirectory) Document.MIME_TYPE_DIR else "video/mp4")
        row.add(Document.COLUMN_SIZE, if (file.isDirectory) null else if (unreadableSizes) "unknown" else file.length())
        row.add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
    }

    companion object {
        const val AUTHORITY = "com.android.externalstorage.documents"
        private val ALL_COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )

        fun register(root: File): FakeDocumentsProvider {
            val info = ProviderInfo().apply {
                authority = AUTHORITY
                exported = true
                grantUriPermissions = true
                readPermission = Manifest.permission.MANAGE_DOCUMENTS
                writePermission = Manifest.permission.MANAGE_DOCUMENTS
            }
            return Robolectric.buildContentProvider(FakeDocumentsProvider::class.java).create(info).get().also { it.root = root }
        }
    }
}
