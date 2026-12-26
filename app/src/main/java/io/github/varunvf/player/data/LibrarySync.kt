package io.github.varunvf.player.data

/** An audio file reported by Android's media index. */
data class FoundAudio(
    val mediaId: Long,
    val uri: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val folder: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val path: String?,
    val trackNumber: Int?,
    val albumArtist: String?,
    val year: Int?,
    val genre: String? = null,
) {
    /** The folder the user chooses to include or not. */
    val root: String get() = FolderClassifier.root(folder)
    val isShort: Boolean get() = durationMs in 1 until FolderClassifier.SHORT_CLIP_MS

    /** What a left-out file is remembered by. */
    val ignoreKey: String get() = path ?: uri

    fun toTrack() = Track(
        uri = uri,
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
        path = path,
        trackNumber = trackNumber,
        albumArtist = albumArtist,
        year = year,
        genre = genre,
    )

    fun toDetails(trackId: Long) = TrackDetails(
        id = trackId,
        uri = uri,
        mediaStoreId = mediaId,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        folder = folder,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        path = path,
        trackNumber = trackNumber,
        albumArtist = albumArtist,
        year = year,
        genre = genre,
    )
}

fun Track.toDetails() = TrackDetails(
    id, uri, mediaStoreId, title, artist, album, durationMs, folder, mimeType, sizeBytes, path, trackNumber, albumArtist, year, genre,
)

/**
 * Compares the library with what's on the phone now. Songs that were moved or renamed keep
 * their place in the library, so their playlists, favourites and play counts survive.
 */
object LibrarySync {
    data class Result(
        /** Songs whose file details changed, including moved ones. */
        val updates: List<TrackDetails>,
        /** Songs whose saved address now belongs to a different file. */
        val staleUris: List<Long>,
        /** Files that aren't in the library, in folders the user hasn't turned down. */
        val newFiles: List<FoundAudio>,
        /** Files the user chose to leave out earlier. */
        val leftOut: List<FoundAudio>,
        /** Songs whose file isn't on the phone, or is on a memory card that isn't inserted. Leaves out removed ones. */
        val missing: List<Track>,
    )

    fun compare(
        scanned: List<Track>,
        found: List<FoundAudio>,
        folderChoices: Map<String, Boolean>,
        ignored: Set<String>,
        skipShortClips: Boolean,
    ): Result {
        val matches = match(scanned, found, folderChoices)
        // Files of songs that left with their folder or file are offered again, to bring the songs back.
        val claimed = scanned.filter { !it.comesBack }.mapNotNullTo(HashSet()) { matches[it.id]?.uri }
        val foundUris = found.mapTo(HashSet()) { it.uri }

        val updates = scanned.mapNotNull { track ->
            matches[track.id]?.toDetails(track.id)?.takeIf { it != track.toDetails() }
        }
        val missing = scanned.filter { it.id !in matches }
        val offered = found.filter {
            it.uri !in claimed && folderChoices[it.root] != false && !(skipShortClips && it.isShort)
        }
        val (leftOut, newFiles) = offered.partition { it.ignoreKey in ignored }
        return Result(
            updates = updates,
            staleUris = missing.filter { it.uri in foundUris }.map { it.id },
            newFiles = newFiles,
            leftOut = leftOut,
            missing = missing.filter { !it.isRemoved },
        )
    }

    /**
     * Pairs each song with its file. The address alone isn't enough: Android hands out new
     * numbers when it rebuilds its media index, so an old address can point to another song.
     */
    private fun match(
        scanned: List<Track>,
        found: List<FoundAudio>,
        folderChoices: Map<String, Boolean>,
    ): Map<Long, FoundAudio> {
        val matches = HashMap<Long, FoundAudio>()
        val claimed = HashSet<String>()

        fun pass(candidate: (Track) -> FoundAudio?) {
            for (track in scanned) {
                if (track.id in matches) continue
                val file = candidate(track) ?: continue
                if (claimed.add(file.uri)) matches[track.id] = file
            }
        }

        val byUri = found.associateBy { it.uri }
        // Songs saved by 0.1.0 have no path to check against.
        pass { track -> byUri[track.uri]?.takeIf { track.path == null || track.path == it.path } }

        fun sameFile(track: Track, file: FoundAudio) = track.sizeBytes == file.sizeBytes && track.durationMs == file.durationMs

        val byPath = found.filter { it.path != null }.associateBy { it.path }
        pass { track -> track.path?.let { byPath[it] }?.takeIf { sameFile(track, it) && track.title == it.title } }

        // Renamed, maybe to the name another song had, so this comes before the path alone. The parts of a song can all
        // have the same size and length, so without the same title, there has to be only one file and one song it could be.
        val filesAlike = found.groupingBy { it.sizeBytes to it.durationMs }.eachCount()
        val songsAlike = scanned.groupingBy { it.sizeBytes to it.durationMs }.eachCount()
        pass { track ->
            val key = track.sizeBytes to track.durationMs
            byUri[track.uri]?.takeIf {
                sameFile(track, it) && (track.title == it.title || (filesAlike[key] == 1 && songsAlike[key] == 1))
            }
        }

        pass { track -> track.path?.let { byPath[it] } }

        // Moved: the same size, length and title, with only one file and one song it could be.
        val spareFiles = found
            .filter { it.uri !in claimed && it.sizeBytes > 0 && folderChoices[it.root] != false }
            .groupBy { Triple(it.sizeBytes, it.durationMs, it.title) }
        val lostTracks = scanned
            .filter { it.id !in matches }
            .groupBy { Triple(it.sizeBytes, it.durationMs, it.title) }
        pass { track ->
            val key = Triple(track.sizeBytes, track.durationMs, track.title)
            if (lostTracks[key]?.size == 1) spareFiles[key]?.singleOrNull() else null
        }

        // Moved, and given another title, with others it could be. The ones above are surer, so this comes late.
        pass { track -> byUri[track.uri]?.takeIf { sameFile(track, it) } }

        // Moved and edited at once: the address still leads to a file with the same name or title.
        pass { track ->
            byUri[track.uri]?.takeIf {
                track.title == it.title || track.path?.substringAfterLast('/') == it.path?.substringAfterLast('/')
            }
        }
        return matches
    }

    /**
     * Songs that leave the library when the user picks [chosen] out of [listed] folders. Ones the
     * user removed have left already, and are kept to bring back.
     */
    fun removedByChoice(
        scanned: List<Track>,
        chosen: Set<String>,
        listed: Set<String>,
        skipShortClips: Boolean,
    ): List<Track> = scanned.filter { !it.isRemoved }.filter { track ->
        val root = FolderClassifier.root(track.folder)
        when (root) {
            in chosen -> skipShortClips && track.durationMs in 1 until FolderClassifier.SHORT_CLIP_MS
            // Folders that weren't listed may be on a memory card that isn't inserted. Keep those.
            else -> root in listed
        }
    }
}
