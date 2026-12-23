package io.github.varunvf.player.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document

/** A file in a folder the user picked with the system's folder picker. */
data class DocumentFile(
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    /** Where it is, such as "Music/Live", as far as the folder's provider says. */
    val folder: String,
)

object DocumentTree {
    private val columns = arrayOf(
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE,
    )

    /** Every file in a picked folder and the folders inside it. A folder that can't be read is skipped. */
    fun files(context: Context, tree: Uri): List<DocumentFile> {
        val top = DocumentsContract.getTreeDocumentId(tree)
        // Phone storage ids look like "primary:Music/Live". Others mean nothing to people.
        val topPath = top.substringAfter(':', "").trim('/').ifEmpty { "Picked folder" }
        val files = ArrayList<DocumentFile>()
        val seen = hashSetOf(top)
        val folders = ArrayDeque(listOf(top to topPath))
        while (folders.isNotEmpty()) {
            val (folder, path) = folders.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder)
            val listed = try {
                context.contentResolver.query(children, columns, null, null, null)
            } catch (e: Exception) {
                if (folder == top) throw e
                null
            }
            listed?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1).orEmpty()
                    val type = c.getString(2).orEmpty()
                    if (type == Document.MIME_TYPE_DIR) {
                        if (seen.add(id)) folders += id to "$path/$name"
                    } else {
                        val size = if (c.isNull(3)) 0L else c.getLong(3)
                        files += DocumentFile(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, type, size, path)
                    }
                }
            }
        }
        return files
    }
}
