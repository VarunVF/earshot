package io.github.varunvf.player.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/** Reads every audio file Android knows about. It only lists them; nothing is added to the library here. */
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
    private const val TRACK = "track"
    private const val YEAR = "year"
    private const val ALBUM_ARTIST = "album_artist"

    fun scan(context: Context): List<FoundAudio> {
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val collection: Uri = if (modern) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val hasAlbumArtist = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val projection = buildList {
            addAll(listOf(ID, TITLE, ARTIST, ALBUM, DURATION, MIME, SIZE, ADDED, NAME, DATA, TRACK, YEAR))
            if (modern) add(RELATIVE_PATH)
            if (hasAlbumArtist) add(ALBUM_ARTIST)
        }.toTypedArray()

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
            val iPath = c.getColumnIndexOrThrow(DATA)
            val iTrack = c.getColumnIndexOrThrow(TRACK)
            val iYear = c.getColumnIndexOrThrow(YEAR)
            val iRelativePath = if (modern) c.getColumnIndexOrThrow(RELATIVE_PATH) else -1
            val iAlbumArtist = if (hasAlbumArtist) c.getColumnIndexOrThrow(ALBUM_ARTIST) else -1
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val path = c.getString(iPath)
                val folder = if (modern) {
                    c.getString(iRelativePath).orEmpty().trim('/')
                } else {
                    FolderClassifier.folderFromAbsolutePath(path)
                }
                val fileName = c.getString(iName)
                found += FoundAudio(
                    mediaId = id,
                    uri = ContentUris.withAppendedId(collection, id).toString(),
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
                    path = path,
                    trackNumber = c.getInt(iTrack).takeIf { it > 0 },
                    albumArtist = if (hasAlbumArtist) c.getString(iAlbumArtist).cleanTag() else null,
                    year = c.getInt(iYear).takeIf { it > 0 },
                )
            }
        }
        return found
    }

    private fun String?.cleanTag(): String? = this?.takeUnless { it.isBlank() || it == "<unknown>" }
}
