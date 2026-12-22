package io.github.varunvf.player.data

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** A top-level folder found by a scan, shown on the folder picker. */
data class FolderSummary(
    val path: String,
    val count: Int,
    val shortCount: Int,
    val likelyNotMusic: Boolean,
    val included: Boolean,
)

class LibraryRepository(
    private val context: Context,
    private val tracks: TrackDao,
    private val folders: FolderDao,
) {
    val allTracks: Flow<List<Track>> = tracks.observeAll()

    @Volatile
    private var lastScan: List<FoundAudio> = emptyList()

    /** Lists what's on the phone without adding anything to the library. */
    suspend fun scanDevice(): List<FolderSummary> = withContext(Dispatchers.IO) {
        val found = MediaScanner.scan(context)
        lastScan = found
        val saved = folders.getAll().associate { it.path to it.included }
        found.groupBy { FolderClassifier.root(it.folder) }
            .map { (root, items) ->
                val short = items.count { it.durationMs in 1 until FolderClassifier.SHORT_CLIP_MS }
                val notMusic = FolderClassifier.looksLikeNotMusic(root, items.size, short)
                FolderSummary(root, items.size, short, notMusic, included = saved[root] ?: !notMusic)
            }
            .sortedWith(compareBy<FolderSummary> { it.likelyNotMusic }.thenByDescending { it.count })
    }

    /**
     * Adds the songs in the chosen folders and removes scanned songs from folders that are
     * no longer chosen. Hand-picked files are never touched. Returns the number of songs
     * from scanned folders now in the library.
     */
    suspend fun importFolders(chosen: Set<String>, allFolders: Collection<String>, skipShortClips: Boolean): Int =
        withContext(Dispatchers.IO) {
            folders.upsertAll(allFolders.map { FolderChoice(it, it in chosen) })
            val found = lastScan.ifEmpty { MediaScanner.scan(context) }
            val wanted = found.filter { audio ->
                FolderClassifier.root(audio.folder) in chosen &&
                    !(skipShortClips && audio.durationMs in 1 until FolderClassifier.SHORT_CLIP_MS)
            }
            val wantedUris = wanted.mapTo(HashSet()) { it.uri.toString() }
            tracks.mediaStoreUris()
                .filter { it !in wantedUris }
                .chunked(500)
                .forEach { tracks.deleteMediaStoreUris(it) }
            tracks.insertAll(wanted.map { it.toTrack() })
            wanted.size
        }

    /** Adds files the user picked with the system file picker, keeping access after reboots. */
    suspend fun addPickedFiles(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val picked = uris.mapNotNull { uri ->
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // The provider doesn't offer lasting access; the file still plays until reboot.
            }
            var displayName: String? = null
            var size = 0L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        displayName = c.getString(0)
                        size = if (c.isNull(1)) 0L else c.getLong(1)
                    }
                }
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                Track(
                    uri = uri.toString(),
                    source = SOURCE_PICKED,
                    mediaStoreId = null,
                    title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                        ?.takeIf { it.isNotBlank() }
                        ?: displayName?.substringBeforeLast('.')
                        ?: "Unknown",
                    artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                    album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                    durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L,
                    folder = "Picked files",
                    mimeType = resolver.getType(uri),
                    sizeBytes = size,
                    dateAddedSec = System.currentTimeMillis() / 1000,
                )
            } catch (e: Exception) {
                null // Not a playable audio file.
            } finally {
                retriever.release()
            }
        }
        tracks.insertAll(picked)
        picked.size
    }

    suspend fun setFavourite(id: Long, favourite: Boolean) = tracks.setFavourite(id, favourite)

    private fun FoundAudio.toTrack() = Track(
        uri = uri.toString(),
        source = SOURCE_MEDIASTORE,
        mediaStoreId = mediaId,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        folder = folder,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        dateAddedSec = dateAddedSec,
    )
}
