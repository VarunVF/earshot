package io.github.varunvf.player.data

import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException
import org.robolectric.shadows.ShadowContentResolver

/** Stands in for the phone's storage, with one folder in it that the user can pick. */
class FolderProvider(val folder: File) : DocumentsProvider() {
    /** What kind of files the folder says it has. */
    var type = "application/octet-stream"

    /** Set to cut each new file short, as when the storage fails. */
    var broken = false
    val names get() = folder.list().orEmpty().sorted()

    fun register(context: Context) {
        folder.mkdirs()
        attachInfo(
            context,
            ProviderInfo().apply {
                authority = AUTHORITY
                exported = true
                grantUriPermissions = true
                readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
                writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
            },
        )
        ShadowContentResolver.registerProviderInternal(AUTHORITY, this)
    }

    private fun file(id: String) = if (id == TOP) folder else File(folder, id.substringAfter("$TOP/"))

    override fun onCreate() = true
    override fun queryRoots(projection: Array<String>?): Cursor = MatrixCursor(projection ?: emptyArray())
    override fun isChildDocument(parentDocumentId: String, documentId: String) = documentId.startsWith("$parentDocumentId/")

    override fun queryDocument(documentId: String, projection: Array<String>?): Cursor = list(listOf(documentId), projection)

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<String>?, sortOrder: String?): Cursor {
        if (!folder.exists()) throw FileNotFoundException()
        val inside = if (parentDocumentId == TOP) names else file(parentDocumentId).list().orEmpty().sorted()
        return list(inside.map { "$parentDocumentId/$it" }, projection)
    }

    private fun list(ids: List<String>, projection: Array<String>?): Cursor {
        val columns = projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE)
        return MatrixCursor(columns).apply {
            for (id in ids) addRow(columns.map {
                when (it) {
                    Document.COLUMN_DOCUMENT_ID -> id
                    Document.COLUMN_SIZE -> file(id).length()
                    Document.COLUMN_MIME_TYPE -> if (file(id).isDirectory) Document.MIME_TYPE_DIR else type
                    else -> file(id).name
                }
            })
        }
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        check(File(folder, displayName).createNewFile())
        return "$TOP/$displayName"
    }

    override fun deleteDocument(documentId: String) {
        if (!file(documentId).delete()) throw FileNotFoundException()
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val target = if (broken && 'w' in mode) File.createTempFile("lost", null) else file(documentId)
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.parseMode(mode))
    }

    companion object {
        const val AUTHORITY = "com.android.externalstorage.documents"
        private const val TOP = "primary:Documents/Earshot"
        val TREE: Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, TOP)
    }
}
