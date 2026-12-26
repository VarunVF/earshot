package io.github.varunvf.player.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.room.withTransaction
import java.io.File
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

    /** Songs the user took out of the library, the latest first. */
    val removedTracks: Flow<List<Track>> = tracks.observeRemoved()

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
        val removed = tracks.getScanned().filter { it.isRemoved && !it.comesBack }.mapTo(HashSet()) { it.uri }
        found.filter { it.ignoreKey !in ignored && it.uri !in removed }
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
     * Adds the songs in the chosen folders and takes out scanned songs from listed folders that
     * weren't chosen, until their folder is chosen again. Hand-picked files are never touched. Returns the number of songs from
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

            takeOut(LibrarySync.removedByChoice(tracks.getScanned(), chosen, listed, skipShortClips).map { it.id }, comesBack = true)

            val ignoredKeys = ignored.mapTo(HashSet()) { it.path }
            add(found.filter { it.root in chosen && it.ignoreKey !in ignoredKeys && !(skipShortClips && it.isShort) })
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
            add(added)
            added.size
        }
    }

    /** Adds files to the library. Songs that were waiting for theirs come back with everything they had. */
    private suspend fun add(files: List<FoundAudio>) {
        files.chunked(500).forEach { batch -> tracks.bringBackFiles(batch.map { it.uri }) }
        tracks.insertAll(files.map { it.toTrack() })
    }

    /** Takes out songs whose files are gone. If a file turns up again, adding it brings its song back. */
    suspend fun removeMissing(ids: List<Long>) = exclusive {
        database.withTransaction { takeOut(ids, comesBack = true) }
    }

    /**
     * Takes songs out of the library and everywhere they're listed. Their files aren't touched, and
     * their notes, playlist places and the rest are kept in case they're brought back.
     */
    suspend fun removeTracks(ids: List<Long>) = exclusive {
        database.withTransaction { takeOut(ids, comesBack = false) }
    }

    private suspend fun takeOut(ids: List<Long>, comesBack: Boolean) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        ids.chunked(500).forEach { tracks.setRemoved(it, now, comesBack) }
        database.queueDao().takeOut(ids.toSet())
    }

    /** Brings back songs that [removeTracks] took out, except to queues. */
    suspend fun bringBack(ids: List<Long>) = exclusive {
        database.withTransaction { ids.chunked(500).forEach { tracks.setRemoved(it, null) } }
    }

    private suspend fun folderChoices() = folders.getAll().associate { it.path to it.included }

    private suspend fun ignoredKeys() = folders.getIgnored().mapTo(HashSet()) { it.path }

    /** Songs are matched by what their files say, whatever the user has changed it to. */
    private suspend fun compare(found: List<FoundAudio>, skipShortClips: Boolean): LibrarySync.Result {
        val library = tracks.getScanned()
        val result = LibrarySync.compare(database.asInFiles(library), found, folderChoices(), ignoredKeys(), skipShortClips)
        val missing = result.missing.mapTo(HashSet()) { it.id }
        return result.copy(missing = library.filter { it.id in missing })
    }

    private suspend fun applyUpdates(result: LibrarySync.Result) {
        // Addresses are unique, so free every one that is about to change hands first.
        val before = tracks.getScanned().associateBy { it.id }
        result.staleUris.forEach { tracks.releaseUri(it) }
        result.updates.filter { before[it.id]?.uri != it.uri }.forEach { tracks.releaseUri(it.id) }

        // What the user changed stays as they have it. The rest follows the file.
        val files = database.fileDetailsDao()
        val edited = files.getAll().associate { it.trackId to it.details }
        tracks.updateDetails(
            result.updates.map { update ->
                val old = edited[update.id] ?: return@map update
                val mine = before.getValue(update.id).details.updatedFrom(old, update.details)
                if (mine == update.details) files.delete(update.id) else files.save(FileDetails(update.id, update.details))
                update.withDetails(mine)
            },
        )
    }

    private suspend fun <T> exclusive(block: suspend () -> T): T =
        withContext(Dispatchers.IO) { lock.withLock { block() } }

    /** Adds files the user picked with the system file picker, keeping access after reboots. */
    suspend fun addPickedFiles(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        val picked = uris.mapNotNull { uri ->
            keepAccess(uri)
            val file = describe(uri)
            readPicked(uri, file.name, file.sizeBytes, "Picked files")
        }
        val (gone, library) = tracks.getAll().partition { it.isRemoved || it.isMissing }
        val addresses = library.mapTo(HashSet()) { it.uri }
        // Picking the file of a song that was removed, or that lost its file, brings that song back, with its notes and all.
        val (waiting, removed) = gone.partition { it.isWaiting }
        val rest = bringBackPicked(picked.distinctBy { it.uri }.filter { it.uri !in addresses }, waiting)
        val (again, new) = rest.partition { file -> removed.any { it.isSameFile(file) } }
        bringBack(removed.filter { song -> again.any { song.isSameFile(it) } }.map { it.id })
        tracks.insertAll(new)
        picked.size
    }

    private fun describe(uri: Uri): OpenedFile {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return File(uri.path.orEmpty()).let { OpenedFile(uri, it.name, it.length()) }
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return runCatching {
            context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                // Not every app answers with both columns, or in this order.
                val name = c.getColumnIndex(columns[0]).takeIf { it >= 0 }?.let(c::getString)
                val size = c.getColumnIndex(columns[1]).takeIf { it >= 0 && !c.isNull(it) }?.let(c::getLong)
                OpenedFile(uri, name, size ?: 0)
            }
        }.getOrNull() ?: OpenedFile(uri, null, 0)
    }

    /**
     * The song for a file that another app opened Earshot with. It's the library's own if it's in there, or else
     * one that [Track.isOutside]. Null for a playlist, which other apps count as audio.
     */
    suspend fun songAt(uri: Uri): Track? = withContext(Dispatchers.IO) {
        val type = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        val file = describe(uri)
        val ending = file.name.orEmpty().substringAfterLast('.').lowercase()
        if ("mpegurl" in type || "scpls" in type || ending in setOf("m3u", "m3u8", "pls")) return@withContext null
        file.findIn(tracks.getLibrary())
            ?: readPicked(uri, file.name, file.sizeBytes, folder = "")
            ?: outsideSong(uri.toString(), file.name?.substringBeforeLast('.') ?: "Unknown") // The player may know better.
    }

    /**
     * Adds the songs in a folder the user picked, which can be one that Android's media index
     * leaves out. Songs that are in the library already are left alone. Returns how many were added.
     */
    suspend fun addPickedFolder(tree: Uri): Int = withContext(Dispatchers.IO) {
        keepAccess(tree)
        val (waiting, library) = tracks.getAll().partition { it.isWaiting }
        val addresses = library.mapTo(HashSet()) { it.uri }
        val names = library.mapTo(HashSet()) { it.path?.substringAfterLast('/') to it.sizeBytes }
        val songs = DocumentTree.files(context, tree)
            .filter { it.mimeType.startsWith("audio/") || it.mimeType == "application/ogg" }
            .filter { it.uri.toString() !in addresses && (it.name to it.sizeBytes) !in names }
            .mapNotNull { readPicked(it.uri, it.name, it.sizeBytes, it.folder) }
        tracks.insertAll(bringBackPicked(songs, waiting))
        songs.size
    }

    /** Songs in a restored backup have no file until it's found on this phone. */
    private val Track.isWaiting get() = comesBack || isMissing

    /** Brings back the songs [waiting] for one of these files. Returns the files that none of them waited for. */
    private suspend fun bringBackPicked(files: List<Track>, waiting: List<Track>): List<Track> {
        val left = waiting.toMutableList()
        // A song that had this very file goes first, as no two songs can have the same one.
        val (known, others) = files.partition { file -> left.any { it.uri == file.uri } }
        return (known + others).filter { file ->
            val song = left.firstOrNull { it.uri == file.uri } ?: left.firstOrNull { it.isSameFile(file) } ?: return@filter true
            tracks.bringBackPicked(song.id, file.uri, file.folder, file.path)
            left -= song
            false
        }
    }

    private fun Track.isSameFile(other: Track) = uri == other.uri ||
        (sizeBytes > 0 && sizeBytes == other.sizeBytes && path != null && path.substringAfterLast('/') == other.path?.substringAfterLast('/'))

    private fun keepAccess(uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // The provider doesn't offer lasting access; the file still plays until reboot.
        }
    }

    /** Null if it isn't a playable audio file. */
    private fun readPicked(uri: Uri, displayName: String?, size: Long, folder: String): Track? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            fun text(key: Int) = retriever.extractMetadata(key)?.takeIf { it.isNotBlank() }
            Track(
                uri = uri.toString(),
                source = SOURCE_PICKED,
                mediaStoreId = null,
                title = text(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: displayName?.substringBeforeLast('.') ?: "Unknown",
                artist = text(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = text(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                durationMs = text(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                folder = folder,
                mimeType = context.contentResolver.getType(uri),
                sizeBytes = size,
                dateAddedSec = System.currentTimeMillis() / 1000,
                path = displayName,
                trackNumber = retriever.trackNumber(),
                albumArtist = text(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                year = text(MediaMetadataRetriever.METADATA_KEY_YEAR)?.trim()?.take(4)?.toIntOrNull()?.takeIf { it > 0 },
                genre = text(MediaMetadataRetriever.METADATA_KEY_GENRE),
            )
        } catch (_: Exception) {
            null
        } finally {
            retriever.release()
        }
    }

    /** Reads the genres of songs added by hand before Earshot kept genres. A scan does the rest. */
    suspend fun fillPickedGenres() = withContext(Dispatchers.IO) {
        for (track in tracks.getAll()) {
            if (track.source != SOURCE_PICKED || track.genre != null || track.isMissing) continue
            readPicked(track.uri.toUri(), track.path, track.sizeBytes, track.folder)?.genre?.let { tracks.setGenre(track.id, it) }
        }
    }

    suspend fun setFavourite(id: Long, favourite: Boolean) = tracks.setFavourite(id, favourite)

    /** Combines tags like "2/2" (disc) and "7/12" (track) into 2007, the form Android's index uses. */
    private fun MediaMetadataRetriever.trackNumber(): Int? {
        fun number(key: Int) = extractMetadata(key)?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        val track = number(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER) ?: return null
        return (number(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER) ?: 0) * 1000 + track
    }
}
