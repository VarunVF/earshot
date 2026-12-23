package io.github.varunvf.player.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** What a song is called and where it belongs. People can change these in Earshot. */
data class SongDetails(
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    /** Disc number × 1000 + track number. */
    val trackNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
)

/**
 * What the file says about a song whose details the user has changed. The song itself has the
 * user's version, so everything that shows songs needs to look in only one place.
 */
@Entity(
    tableName = "file_details",
    foreignKeys = [ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE)],
)
data class FileDetails(
    @PrimaryKey val trackId: Long,
    @Embedded val details: SongDetails,
)

val Track.details get() = SongDetails(title, artist, album, albumArtist, trackNumber, year, genre)

fun Track.withDetails(d: SongDetails) = copy(
    title = d.title,
    artist = d.artist,
    album = d.album,
    albumArtist = d.albumArtist,
    trackNumber = d.trackNumber,
    year = d.year,
    genre = d.genre,
)

val TrackDetails.details get() = SongDetails(title, artist, album, albumArtist, trackNumber, year, genre)

fun TrackDetails.withDetails(d: SongDetails) = copy(
    title = d.title,
    artist = d.artist,
    album = d.album,
    albumArtist = d.albumArtist,
    trackNumber = d.trackNumber,
    year = d.year,
    genre = d.genre,
)

/** Takes each detail from [new], except where this one has been changed from what was in [old]. */
fun SongDetails.updatedFrom(old: SongDetails, new: SongDetails): SongDetails {
    fun <T> pick(part: SongDetails.() -> T): T = if (part() != old.part()) part() else new.part()
    return SongDetails(
        title = pick { title },
        artist = pick { artist },
        album = pick { album },
        albumArtist = pick { albumArtist },
        trackNumber = pick { trackNumber },
        year = pick { year },
        genre = pick { genre },
    )
}

/** Changes what Earshot shows for a song. The file is never touched. */
class SongEditor(private val database: AppDatabase) {
    private val tracks = database.trackDao()
    private val files = database.fileDetailsDao()

    /** What the song's file says, or null if nothing has been changed from that. */
    fun inFile(trackId: Long): Flow<SongDetails?> = files.observe(trackId).map { it?.details }

    /** Returns the song as it is now, or null if it isn't in the library any more. */
    suspend fun save(trackId: Long, wanted: SongDetails): Track? = database.withTransaction {
        val track = tracks.get(trackId) ?: return@withTransaction null
        val inFile = files.get(trackId)?.details ?: track.details
        tracks.updateDetails(listOf(track.toDetails().withDetails(wanted)))
        if (wanted == inFile) files.delete(trackId) else files.save(FileDetails(trackId, inFile))
        track.withDetails(wanted)
    }
}

/** The songs as their files describe them, for telling which file is which. */
suspend fun AppDatabase.asInFiles(tracks: List<Track>): List<Track> {
    val files = fileDetailsDao().getAll().associate { it.trackId to it.details }
    return if (files.isEmpty()) tracks else tracks.map { track -> files[track.id]?.let(track::withDetails) ?: track }
}
