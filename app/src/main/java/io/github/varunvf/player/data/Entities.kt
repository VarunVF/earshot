package io.github.varunvf.player.data

import androidx.room.Entity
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
)

/** Whether the user chose to include a top-level folder found by a scan. */
@Entity(tableName = "folders")
data class FolderChoice(
    @PrimaryKey val path: String,
    val included: Boolean,
)
