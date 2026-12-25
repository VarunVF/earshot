package io.github.varunvf.player.data

import android.content.ContentResolver
import android.net.Uri
import android.os.Environment

/** A file that another app opened Earshot with. Every app has its own way to say which file it means. */
data class OpenedFile(val uri: Uri, val name: String?, val sizeBytes: Long) {

    /** The song this is the file of, or null if it isn't in the [library]. */
    fun findIn(library: List<Track>): Track? {
        val songs = library.filter { !it.isMissing }
        val mediaId = mediaId()
        val path = path()
        return songs.firstOrNull { it.uri == uri.toString() && agreesWith(it) }
            ?: mediaId?.let { id -> songs.firstOrNull { it.mediaStoreId == id && agreesWith(it) } }
            ?: path?.let { songs.firstOrNull { song -> song.path == it } }
            // Copies of a file look the same, so this picks the one whose folders are most like the address.
            ?: songs.filter { sizeBytes > 0 && it.sizeBytes == sizeBytes && name != null && it.fileName == name }
                .maxByOrNull { it.path.orEmpty().commonSuffixWith(uri.path.orEmpty()).length }
    }

    /** Android hands out new numbers when it rebuilds its media index, so a song's saved one can be another file's now. */
    private fun agreesWith(song: Track): Boolean {
        val sameName = if (name == null || song.fileName == null) null else name == song.fileName
        val sameSize = if (sizeBytes <= 0) null else sizeBytes == song.sizeBytes
        return sameName == true || sameSize == true || (sameName == null && sameSize == null)
    }

    private val Track.fileName: String? get() = path?.substringAfterLast('/')

    /** Without the user's number, which some phones put in front, as in "0@media". */
    private val authority: String? get() = uri.authority?.substringAfterLast('@')

    /** The file's number in Android's media index, if the address has it. */
    private fun mediaId(): Long? {
        val last = uri.lastPathSegment ?: return null
        return when (authority) {
            "media" -> last.takeIf { uri.pathSegments.first() != "internal" }
            "com.android.providers.media.documents" -> last.removePrefix("audio:")
            "com.android.providers.downloads.documents" -> last.takeIf { it.startsWith("msf:") }?.removePrefix("msf:")
            else -> null
        }?.toLongOrNull()
    }

    /** Where the file is on the phone, if the address has it. */
    private fun path(): String? {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return uri.path
        val last = uri.lastPathSegment ?: return null
        return when (authority) {
            "com.android.providers.downloads.documents" -> last.takeIf { it.startsWith("raw:") }?.removePrefix("raw:")
            "com.android.externalstorage.documents" -> {
                val volume = last.substringBefore(':')
                val root = if (volume == "primary") Environment.getExternalStorageDirectory().path else "/storage/$volume"
                "$root/${last.substringAfter(':')}"
            }
            else -> null
        }
    }
}

/** A song that [Track.isOutside], with what's known about it. */
fun outsideSong(uri: String, title: String, artist: String? = null, album: String? = null, durationMs: Long = 0) = Track(
    uri = uri,
    source = SOURCE_PICKED,
    mediaStoreId = null,
    title = title,
    artist = artist,
    album = album,
    durationMs = durationMs,
    folder = "",
    mimeType = null,
    sizeBytes = 0,
    dateAddedSec = 0,
)
