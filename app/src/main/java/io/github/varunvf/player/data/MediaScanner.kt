package io.github.varunvf.player.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/** An audio file reported by Android's media index. */
data class FoundAudio(
    val mediaId: Long,
    val uri: Uri,
    val title: String,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val folder: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val dateAddedSec: Long,
)

/** Reads every audio file Android knows about. Only runs when the user asks for a scan. */
object MediaScanner {
    // Column names spelled out: they are stable, and this avoids API-level ambiguity
    // between MediaColumns and AudioColumns constants.
    private const val ID = "_id"
    private const val TITLE = "title"
    private const val ARTIST = "artist"
    private const val ALBUM = "album"
    private const val DURATION = "duration"
    private const val MIME = "mime_type"
    private const val SIZE = "_size"
    private const val ADDED = "date_added"
    private const val NAME = "_display_name"
    private const val RELATIVE_PATH = "relative_path"
    private const val DATA = "_data"

    fun scan(context: Context): List<FoundAudio> {
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val collection: Uri = if (modern) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val pathColumn = if (modern) RELATIVE_PATH else DATA
        val projection = arrayOf(ID, TITLE, ARTIST, ALBUM, DURATION, MIME, SIZE, ADDED, NAME, pathColumn)

        val found = ArrayList<FoundAudio>()
        context.contentResolver.query(collection, projection, null, null, null)?.use { c ->
            val iId = c.getColumnIndexOrThrow(ID)
            val iTitle = c.getColumnIndexOrThrow(TITLE)
            val iArtist = c.getColumnIndexOrThrow(ARTIST)
            val iAlbum = c.getColumnIndexOrThrow(ALBUM)
            val iDuration = c.getColumnIndexOrThrow(DURATION)
            val iMime = c.getColumnIndexOrThrow(MIME)
            val iSize = c.getColumnIndexOrThrow(SIZE)
            val iAdded = c.getColumnIndexOrThrow(ADDED)
            val iName = c.getColumnIndexOrThrow(NAME)
            val iPath = c.getColumnIndexOrThrow(pathColumn)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val rawPath = c.getString(iPath)
                val folder = if (modern) rawPath.orEmpty().trim('/') else FolderClassifier.folderFromAbsolutePath(rawPath)
                val fileName = c.getString(iName)
                found += FoundAudio(
                    mediaId = id,
                    uri = ContentUris.withAppendedId(collection, id),
                    title = c.getString(iTitle)?.takeIf { it.isNotBlank() }
                        ?: fileName?.substringBeforeLast('.')
                        ?: "Unknown",
                    artist = c.getString(iArtist).cleanTag(),
                    album = c.getString(iAlbum).cleanTag(),
                    durationMs = c.getLong(iDuration),
                    folder = folder.ifEmpty { "Internal storage" },
                    mimeType = c.getString(iMime),
                    sizeBytes = c.getLong(iSize),
                    dateAddedSec = c.getLong(iAdded),
                )
            }
        }
        return found
    }

    private fun String?.cleanTag(): String? = this?.takeUnless { it.isBlank() || it == "<unknown>" }
}
