package io.github.varunvf.player.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

const val SOURCE_MEDIASTORE = "mediastore"
const val SOURCE_PICKED = "picked"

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
)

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
