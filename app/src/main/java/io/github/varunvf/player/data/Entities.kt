package io.github.varunvf.player.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

const val SOURCE_MEDIASTORE = "mediastore"
const val SOURCE_PICKED = "picked"

/** Stands in for the address of a song whose file isn't there. */
const val MISSING_PREFIX = "missing:"

/** One song in the library: either found by a scan or picked by hand. */
@Entity(
    tableName = "tracks",
    indices = [Index(value = ["uri"], unique = true), Index(value = ["folder"])],
)
data class Track(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String,
    val source: String,
    val mediaStoreId: Long?,
    val title: String,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val folder: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val favourite: Boolean = false,
    val playCount: Int = 0,
    val lastPlayedAt: Long? = null,
    /** Full path for scanned songs, just the file name for picked ones. Null if not known. */
    val path: String? = null,
    /** Disc number × 1000 + track number, as Android's media index gives it. */
    val trackNumber: Int? = null,
    val albumArtist: String? = null,
    val year: Int? = null,
) {
    /** The song is remembered, but its file isn't on the phone as far as Earshot knows. */
    val isMissing: Boolean get() = uri.startsWith(MISSING_PREFIX)
}

/** Whether the user chose to include a top-level folder found by a scan. */
@Entity(tableName = "folders")
data class FolderChoice(
    @PrimaryKey val path: String,
    val included: Boolean,
)

/** A scanned file the user chose to leave out, so later scans don't offer it again. */
@Entity(tableName = "ignored_files")
data class IgnoredFile(
    @PrimaryKey val path: String,
    val folder: String,
)

@Entity(tableName = "playlists")
data class Playlist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
)

/** One song in a playlist. Removing the song or the playlist removes the entry. */
@Entity(
    tableName = "playlist_entries",
    foreignKeys = [
        ForeignKey(Playlist::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["playlistId", "position"]), Index(value = ["trackId"])],
)
data class PlaylistEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val trackId: Long,
    val position: Int,
)

/** Something the user wrote about a song, either in general or about one moment in it. */
@Entity(
    tableName = "notes",
    foreignKeys = [ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["trackId"])],
)
data class Note(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: Long,
    /** Where in the song this is about. Null for a note about the whole song. */
    val positionMs: Long?,
    val text: String,
    val createdAt: Long,
)

/** Lyrics the user added from a file. Lyrics inside the song itself are read when needed. */
@Entity(
    tableName = "lyrics",
    foreignKeys = [ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE)],
)
data class SavedLyrics(
    @PrimaryKey val trackId: Long,
    val text: String,
)

/** A playlist that fills itself. [rules] is what [SmartRules.toJson] writes. */
@Entity(tableName = "smart_playlists")
data class SmartPlaylist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val rules: String,
    val createdAt: Long,
)
