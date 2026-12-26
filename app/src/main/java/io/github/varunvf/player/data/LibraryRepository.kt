package io.github.varunvf.player.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.room.withTransaction
import java.io.File
import kotlin.math.abs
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

/** Android can't keep access to more than [most] files and folders that were picked. */
class TooManyFilesException(val most: Int) : Exception()

private val MOST_KEPT = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) 512 else 128

/** What came of adding a folder. */
data class AddedFolder(
    val added: Int,
    /** Songs that the user removed before, whose files are in the folder. */
    val removed: List<RemovedFile>,
)

/** A song that the user removed, with its file. */
data class RemovedFile(val trackId: Long, val uri: String, val folder: String, val name: String?)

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

    /**
     * Adds files the user picked with the system file picker, keeping access after reboots. Throws [TooManyFilesException]
     * if Android wouldn't keep access to them all, as it would then forget the first ones without a word.
     */
    suspend fun addPickedFiles(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        val kept = context.contentResolver.persistedUriPermissions.mapTo(HashSet()) { it.uri }
        if ((kept + uris).size > MOST_KEPT) throw TooManyFilesException(MOST_KEPT)
        val picked = uris.mapNotNull { uri ->
            keepAccess(uri)
            val file = describe(uri)
            readPicked(uri, file.name, file.sizeBytes, "Picked files")
        }
        exclusive {
            database.withTransaction {
                // Picking the file of a song that was removed, or that lost its file, brings that song back, with its notes and all.
                val (gone, library) = tracks.getAll().partition { it.isRemoved || it.isMissing }
                val addresses = library.mapTo(HashSet()) { it.uri }
                tracks.insertAll(reconnect(picked.distinctBy { it.uri }.filter { it.uri !in addresses }, gone))
            }
        }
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
     * leaves out. Songs that are in the library already are left alone. Ones the user removed stay
     * out too, but the result has them, so the user can bring them back.
     */
    suspend fun addPickedFolder(tree: Uri): AddedFolder = withContext(Dispatchers.IO) {
        keepAccess(tree)
        val files = DocumentTree.files(context, tree).filter { it.mimeType.startsWith("audio/") || it.mimeType == "application/ogg" }
        // Reading a file takes a while, so ones that are in the library already are left out first.
        val present = presentIn(tracks.getAll())
        val songs = files.filterNot { present(it.uri.toString(), it.name, it.sizeBytes) }
            .mapNotNull { readPicked(it.uri, it.name, it.sizeBytes, it.folder) }
        exclusive {
            database.withTransaction {
                // The library may have changed while the files were being read.
                val all = tracks.getAll()
                val presentNow = presentIn(all)
                val added = songs.filterNot { presentNow(it.uri, it.path, it.sizeBytes) }
                tracks.insertAll(reconnect(added, all.filter { it.waitsForFolder }))
                AddedFolder(added.size, removedAmong(files, all))
            }
        }
    }

    /** The songs that the user removed whose files are among these, each with a file of its own. */
    private fun removedAmong(files: List<DocumentFile>, all: List<Track>): List<RemovedFile> {
        val inLibrary = presentIn(all.filterNot { it.isRemoved })
        val left = files.filterNot { inLibrary(it.uri.toString(), it.name, it.sizeBytes) }
        val byAddress = left.associateBy { it.uri.toString() }
        val byName = left.groupBy { it.name to it.sizeBytes }
        val removed = all.filter { it.isRemoved && !it.comesBack }
        val found = HashMap<Long, DocumentFile>()
        val claimed = HashSet<Uri>()
        fun pass(candidates: (Track) -> List<DocumentFile>) {
            for (song in removed) {
                if (song.id !in found) candidates(song).firstOrNull { claimed.add(it.uri) }?.let { found[song.id] = it }
            }
        }
        // Copies of a file look the same, so the songs that surely had these files choose before the others.
        pass { listOfNotNull(byAddress[it.uri]) }
        pass { song -> byName[song.fileName to song.sizeBytes].orEmpty().filter { it.folder == song.folder } }
        pass { byName[it.fileName to it.sizeBytes].orEmpty() }
        return found.map { (id, file) -> RemovedFile(id, file.uri.toString(), file.folder, file.name) }
    }

    /** Brings back songs that [addPickedFolder] left out. Returns how many came back. */
    suspend fun bringBackFrom(removed: List<RemovedFile>): Int = exclusive {
        database.withTransaction {
            val all = tracks.getAll().associateBy { it.id }
            val addresses = all.values.mapTo(HashSet()) { it.uri }
            removed.count { file ->
                val song = all[file.trackId]?.takeIf { it.isRemoved } ?: return@count false
                // One from a restored backup never had its file on this phone, and others may have been moved since.
                if (!song.isMissing && canOpen(song.uri)) tracks.setRemoved(listOf(song.id), null)
                else if (addresses.add(file.uri)) tracks.bringBackPicked(song.id, file.uri, file.folder, file.name)
                else return@count false
                true
            }
        }
    }

    private fun canOpen(uri: String) = runCatching { context.contentResolver.openFileDescriptor(uri.toUri(), "r")?.close() != null }.getOrDefault(false)

    /** Tells which files, by address, name and size, a folder doesn't need to add. That includes songs the user removed. */
    private fun presentIn(all: List<Track>): (String, String?, Long) -> Boolean {
        val songs = all.filterNot { it.waitsForFolder }
        val addresses = songs.mapTo(HashSet()) { it.uri }
        val names = songs.mapTo(HashSet()) { it.fileName to it.sizeBytes }
        return { uri, name, size -> uri in addresses || (name to size) in names }
    }

    /**
     * Whether adding a folder with the song's file in it brings the song back. Songs in a restored backup have no
     * file until it's found on this phone, but ones the user removed stay removed.
     */
    private val Track.waitsForFolder get() = comesBack || (isMissing && !isRemoved)

    /**
     * Brings back the songs among [gone] that these files belong to. Returns the files that belong to none.
     * No song in the library may have the address of one of the [files].
     */
    private suspend fun reconnect(files: List<Track>, gone: List<Track>): List<Track> {
        val left = gone.toMutableList()
        suspend fun bringBack(song: Track, file: Track) {
            // A song the user removed still has its own file.
            if (song.comesBack || song.isMissing) tracks.bringBackPicked(song.id, file.uri, file.folder, file.path)
            else tracks.setRemoved(listOf(song.id), null)
            left.removeAll { it.id == song.id }
        }

        // Songs that had one of these addresses go first, as no two songs can have the same one.
        val others = files.filter { file ->
            val song = left.firstOrNull { it.uri == file.uri } ?: return@filter true
            if (song.stillHas(file)) {
                bringBack(song, file)
                return@filter false
            }
            // Android gave the address to another file.
            tracks.releaseUri(song.id)
            left[left.indexOf(song)] = song.copy(uri = "$MISSING_PREFIX${song.id}")
            true
        }
        return others.filter { file ->
            // Copies of a file look the same, so this prefers songs that weren't removed, then the most similar folder.
            val address = file.uri.toUri().path.orEmpty()
            val song = left.filter { it.isSameFile(file) }.maxWithOrNull(
                compareBy({ !it.isRemoved }, { it.comesBack }, { "${it.folder}/${it.fileName}".commonSuffixWith(address).length }),
            ) ?: return@filter true
            bringBack(song, file)
            false
        }
    }

    private val Track.fileName get() = path?.substringAfterLast('/')

    /** Whether [file], at this song's address, is the song's. It can have been renamed or edited, but not both. */
    private fun Track.stillHas(file: Track) =
        path == null || file.path == null || fileName == file.fileName || sizeBytes == file.sizeBytes

    private fun Track.isSameFile(other: Track) = sizeBytes > 0 && sizeBytes == other.sizeBytes &&
        path != null && fileName == other.fileName &&
        // Not every file says how long it is, and it isn't always worked out the same way.
        (durationMs <= 0 || other.durationMs <= 0 || abs(durationMs - other.durationMs) <= 2_000)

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
