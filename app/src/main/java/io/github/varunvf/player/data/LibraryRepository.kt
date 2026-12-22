package io.github.varunvf.player.data

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A top-level folder found by a scan, shown on the folder picker. */
data class FolderSummary(
    val path: String,
    val count: Int,
    val shortCount: Int,
    val likelyNotMusic: Boolean,
    val included: Boolean,
)

/** What a rescan turned up. Nothing in it has been added or removed yet. */
data class ScanReview(
    val newFiles: List<FoundAudio>,
    val leftOut: List<FoundAudio>,
    val missing: List<Track>,
)

class LibraryRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val scanner: () -> List<FoundAudio> = { MediaScanner.scan(context) },
) {
    private val tracks = database.trackDao()
    private val folders = database.folderDao()

    val allTracks: Flow<List<Track>> = tracks.observeAll()

    /** Only one scan or import at a time, so they never work from each other's half-done changes. */
    private val lock = Mutex()

    @Volatile
    private var lastScan: List<FoundAudio> = emptyList()

    /** Whether the user has ever chosen folders to include. */
    val hasChosenFolders: Flow<Boolean> = folders.observeCount().map { it > 0 }

    /** Lists the folders on the phone without adding anything to the library. */
    suspend fun scanDevice(): List<FolderSummary> = exclusive {
        val found = scanner()
        lastScan = found
        val saved = folderChoices()
        val ignored = ignoredKeys()
        found.filter { it.ignoreKey !in ignored }
            .groupBy { it.root }
            .map { (root, items) ->
                val short = items.count { it.isShort }
                val notMusic = FolderClassifier.looksLikeNotMusic(root, items.size, short)
                FolderSummary(root, items.size, short, notMusic, included = saved[root] ?: !notMusic)
            }
            .sortedWith(compareBy<FolderSummary> { it.likelyNotMusic }.thenByDescending { it.count })
    }

    /** How many songs [importFolders] would remove from the library, and so from playlists. */
    suspend fun countRemovedBy(chosen: Set<String>, listed: Set<String>, skipShortClips: Boolean): Int =
        LibrarySync.removedByChoice(tracks.getScanned(), chosen, listed, skipShortClips).size

    /**
     * Adds the songs in the chosen folders and removes scanned songs from listed folders that
     * weren't chosen. Hand-picked files are never touched. Returns the number of songs from
     * scanned folders now in the library.
     */
    suspend fun importFolders(chosen: Set<String>, listed: Set<String>, skipShortClips: Boolean): Int = exclusive {
        val found = lastScan.ifEmpty { scanner() }
        database.withTransaction {
            applyUpdates(compare(found, skipShortClips))
            folders.upsertAll(listed.map { FolderChoice(it, it in chosen) })
            // Turning a folder off forgets which of its files were left out one by one.
            val ignored = folders.getIgnored()
            ignored.filter { FolderClassifier.root(it.folder) in listed - chosen }.forEach { folders.stopIgnoring(it.path) }

            LibrarySync.removedByChoice(tracks.getScanned(), chosen, listed, skipShortClips)
                .chunked(500)
                .forEach { batch -> tracks.deleteIds(batch.map { it.id }) }

            val ignoredKeys = ignored.mapTo(HashSet()) { it.path }
            tracks.insertAll(
                found.filter {
                    it.root in chosen && it.ignoreKey !in ignoredKeys && !(skipShortClips && it.isShort)
                }.map { it.toTrack() },
            )
            tracks.countScanned()
        }
    }

    /**
     * Compares the phone with the library. Songs already in the library get their details
     * updated, even if their file moved. New files are only listed, for the user to review.
     */
    suspend fun checkForChanges(skipShortClips: Boolean): ScanReview = exclusive {
        val found = scanner()
        val result = database.withTransaction { compare(found, skipShortClips).also { applyUpdates(it) } }
        ScanReview(result.newFiles, result.leftOut, result.missing)
    }

    /** Adds the files the user ticked and remembers the rest, so they aren't offered again. */
    suspend fun applyReview(review: ScanReview, chosenUris: Set<String>): Int = exclusive {
        database.withTransaction {
            val choices = folderChoices()
            for ((root, files) in review.newFiles.groupBy { it.root }) {
                val declined = files.filter { it.uri !in chosenUris }
                val wholeFolderDeclined = root !in choices && declined.size == files.size
                if (root !in choices) folders.upsertAll(listOf(FolderChoice(root, !wholeFolderDeclined)))
                if (!wholeFolderDeclined) folders.ignore(declined.map { IgnoredFile(it.ignoreKey, it.folder) })
            }
            val added = (review.newFiles + review.leftOut).filter { it.uri in chosenUris }
            review.leftOut.filter { it.uri in chosenUris }.forEach { folders.stopIgnoring(it.ignoreKey) }
            tracks.insertAll(added.map { it.toTrack() })
            added.size
        }
    }

    suspend fun removeTracks(ids: List<Long>) = exclusive {
        ids.chunked(500).forEach { tracks.deleteIds(it) }
    }

    private suspend fun folderChoices() = folders.getAll().associate { it.path to it.included }

    private suspend fun ignoredKeys() = folders.getIgnored().mapTo(HashSet()) { it.path }

    private suspend fun compare(found: List<FoundAudio>, skipShortClips: Boolean) =
        LibrarySync.compare(tracks.getScanned(), found, folderChoices(), ignoredKeys(), skipShortClips)

    private suspend fun applyUpdates(result: LibrarySync.Result) {
        // Addresses are unique, so free every one that is about to change hands first.
        val before = tracks.getScanned().associate { it.id to it.uri }
        result.staleUris.forEach { tracks.releaseUri(it) }
        result.updates.filter { before[it.id] != it.uri }.forEach { tracks.releaseUri(it.id) }
        tracks.updateDetails(result.updates)
    }

    private suspend fun <T> exclusive(block: suspend () -> T): T =
        withContext(Dispatchers.IO) { lock.withLock { block() } }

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
                    path = displayName,
                    trackNumber = retriever.trackNumber(),
                    albumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                        ?.takeIf { it.isNotBlank() },
                    year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                        ?.trim()?.take(4)?.toIntOrNull()?.takeIf { it > 0 },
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

    /** Combines tags like "2/2" (disc) and "7/12" (track) into 2007, the form Android's index uses. */
    private fun MediaMetadataRetriever.trackNumber(): Int? {
        fun number(key: Int) = extractMetadata(key)?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        val track = number(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER) ?: return null
        return (number(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER) ?: 0) * 1000 + track
    }
}
