package io.github.varunvf.player.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** The parts of a [Track] that come from the file. Updating these keeps favourites and play counts. */
data class TrackDetails(
    val id: Long,
    val uri: String,
    val mediaStoreId: Long?,
    val title: String,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val folder: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val path: String?,
    val trackNumber: Int?,
    val albumArtist: String?,
    val year: Int?,
    val genre: String?,
)

@Dao
interface TrackDao {
    /** The songs in the library, without ones the user removed. */
    @Query("SELECT * FROM tracks WHERE removedAt IS NULL ORDER BY title COLLATE NOCASE")
    fun observeAll(): Flow<List<Track>>

    /** Like [observeAll], once. */
    @Query("SELECT * FROM tracks WHERE removedAt IS NULL")
    suspend fun getLibrary(): List<Track>

    /** Songs the user took out of the library one by one, the latest first. */
    @Query("SELECT * FROM tracks WHERE removedAt IS NOT NULL AND comesBack = 0 ORDER BY removedAt DESC, title COLLATE NOCASE")
    fun observeRemoved(): Flow<List<Track>>

    /** Null for [at] puts the songs back. See [Track.comesBack]. */
    @Query("UPDATE tracks SET removedAt = :at, comesBack = :comesBack WHERE id IN (:ids)")
    suspend fun setRemoved(ids: List<Long>, at: Long?, comesBack: Boolean = false)

    /** Puts back the songs that were waiting for these files. */
    @Query("UPDATE tracks SET removedAt = NULL, comesBack = 0 WHERE comesBack = 1 AND uri IN (:uris)")
    suspend fun bringBackFiles(uris: List<String>)

    /** Puts back a song that was waiting for its file, which the user has now picked by hand. */
    @Query(
        "UPDATE tracks SET uri = :uri, source = 'picked', mediaStoreId = NULL, folder = :folder, path = :path, " +
            "removedAt = NULL, comesBack = 0 WHERE id = :id",
    )
    suspend fun bringBackPicked(id: Long, uri: String, folder: String, path: String?)

    /** Every song Earshot knows, including removed ones. */
    @Query("SELECT * FROM tracks")
    suspend fun getAll(): List<Track>

    /** Includes removed songs, so that their files aren't taken for new ones. */
    @Query("SELECT * FROM tracks WHERE source = 'mediastore'")
    suspend fun getScanned(): List<Track>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun get(id: Long): Track?

    @Query("SELECT * FROM tracks WHERE uri = :uri")
    suspend fun getByUri(uri: String): Track?

    /** For a score without a recording, once it has changed. */
    @Query("UPDATE tracks SET durationMs = :durationMs, sizeBytes = :sizeBytes WHERE id = :id AND source = 'score'")
    suspend fun setScoreLength(id: Long, durationMs: Long, sizeBytes: Long)

    @Query("SELECT COUNT(*) FROM tracks WHERE source = 'mediastore' AND removedAt IS NULL")
    suspend fun countScanned(): Int

    /** Ignores tracks already in the library, so favourites and play counts are kept. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(tracks: List<Track>)

    @Insert
    suspend fun insert(track: Track): Long

    /** Also removes the tracks from every playlist. */
    @Query("DELETE FROM tracks WHERE id IN (:ids)")
    suspend fun deleteIds(ids: List<Long>)

    @Update(entity = Track::class)
    suspend fun updateDetails(details: List<TrackDetails>)

    /** Frees a track's address, which must be unique, so another track can take it. */
    @Query("UPDATE tracks SET uri = 'missing:' || id WHERE id = :id")
    suspend fun releaseUri(id: Long)

    @Query("UPDATE tracks SET favourite = :favourite WHERE id = :id")
    suspend fun setFavourite(id: Long, favourite: Boolean)

    @Query("UPDATE tracks SET favourite = NOT favourite WHERE id = :id")
    suspend fun toggleFavourite(id: Long)

    /** Null if the song isn't in the library. */
    @Query("SELECT favourite FROM tracks WHERE id = :id")
    fun observeFavourite(id: Long): Flow<Boolean?>

    @Query("UPDATE tracks SET cover = :cover WHERE id = :id")
    suspend fun setCover(id: Long, cover: String?)

    @Query("UPDATE tracks SET cover = :cover WHERE id = :id AND cover IS NULL")
    suspend fun setCoverIfNone(id: Long, cover: String)

    /** Counts removed songs too, as they can come back. */
    @Query("SELECT DISTINCT cover FROM tracks WHERE cover IS NOT NULL")
    suspend fun coversInUse(): List<String>

    @Query("UPDATE tracks SET genre = :genre WHERE id = :id")
    suspend fun setGenre(id: Long, genre: String)

    @Query("UPDATE tracks SET playCount = playCount + 1, lastPlayedAt = :at WHERE id = :id")
    suspend fun markPlayed(id: Long, at: Long)

    @Query("UPDATE tracks SET favourite = :favourite, playCount = :playCount, lastPlayedAt = :lastPlayedAt WHERE id = :id")
    suspend fun setHistory(id: Long, favourite: Boolean, playCount: Int, lastPlayedAt: Long?)
}

/** See [FileDetails]. */
@Dao
interface FileDetailsDao {
    @Query("SELECT * FROM file_details")
    suspend fun getAll(): List<FileDetails>

    @Query("SELECT * FROM file_details WHERE trackId = :trackId")
    suspend fun get(trackId: Long): FileDetails?

    @Query("SELECT * FROM file_details WHERE trackId = :trackId")
    fun observe(trackId: Long): Flow<FileDetails?>

    @Upsert
    suspend fun save(details: FileDetails)

    @Query("DELETE FROM file_details WHERE trackId = :trackId")
    suspend fun delete(trackId: Long)
}

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders")
    suspend fun getAll(): List<FolderChoice>

    @Query("SELECT COUNT(*) FROM folders")
    fun observeCount(): Flow<Int>

    @Upsert
    suspend fun upsertAll(choices: List<FolderChoice>)

    @Query("SELECT * FROM ignored_files")
    suspend fun getIgnored(): List<IgnoredFile>

    @Upsert
    suspend fun ignore(files: List<IgnoredFile>)

    @Query("DELETE FROM ignored_files WHERE path = :path")
    suspend fun stopIgnoring(path: String)
}

data class PlaylistSummary(
    val id: Long,
    val name: String,
    val songCount: Int,
    val durationMs: Long,
    /** The song whose cover stands for the playlist: its first. */
    val firstTrackId: Long? = null,
)

/** A song in a playlist. The same song can appear more than once, so [entryId] tells them apart. */
data class PlaylistTrack(
    val entryId: Long,
    @Embedded val track: Track,
    val stageStartMs: Long = 0,
    val stageTrimDb: Int = 0,
    val stagePlaysOn: Boolean? = null,
)

@Dao
interface PlaylistDao {
    @Query(
        """
        SELECT p.id, p.name, COUNT(t.id) AS songCount, COALESCE(SUM(t.durationMs), 0) AS durationMs,
            (SELECT f.trackId FROM playlist_entries f JOIN tracks ft ON ft.id = f.trackId
                WHERE f.playlistId = p.id AND ft.removedAt IS NULL ORDER BY f.position, f.id LIMIT 1) AS firstTrackId
        FROM playlists p
        LEFT JOIN playlist_entries e ON e.playlistId = p.id
        LEFT JOIN tracks t ON t.id = e.trackId AND t.removedAt IS NULL
        GROUP BY p.id
        ORDER BY p.name COLLATE NOCASE
        """,
    )
    fun observeAll(): Flow<List<PlaylistSummary>>

    @Query(
        """
        SELECT e.id AS entryId, e.startMs AS stageStartMs, e.trimDb AS stageTrimDb,
            e.playsOn AS stagePlaysOn, t.*
        FROM playlist_entries e JOIN tracks t ON t.id = e.trackId
        WHERE e.playlistId = :playlistId AND t.removedAt IS NULL
        ORDER BY e.position, e.id
        """,
    )
    fun observeTracks(playlistId: Long): Flow<List<PlaylistTrack>>

    @Query("SELECT * FROM playlists ORDER BY id")
    suspend fun getAll(): List<Playlist>

    @Query("SELECT * FROM playlist_entries ORDER BY playlistId, position, id")
    suspend fun getAllEntries(): List<PlaylistEntry>

    @Query("SELECT name FROM playlists")
    suspend fun names(): List<String>

    @Insert
    suspend fun insert(playlist: Playlist): Long

    /** Puts one song in place of another, or only takes it out of playlists that have both. */
    @Transaction
    suspend fun giveEntries(from: Long, to: Long) {
        deleteWhereBoth(from, to)
        replaceTrack(from, to)
    }

    @Query("DELETE FROM playlist_entries WHERE trackId = :from AND playlistId IN (SELECT playlistId FROM playlist_entries WHERE trackId = :to)")
    suspend fun deleteWhereBoth(from: Long, to: Long)

    @Query("UPDATE playlist_entries SET trackId = :to WHERE trackId = :from")
    suspend fun replaceTrack(from: Long, to: Long)

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT trackId FROM playlist_entries WHERE playlistId = :playlistId")
    suspend fun trackIds(playlistId: Long): List<Long>

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_entries WHERE playlistId = :playlistId")
    suspend fun lastPosition(playlistId: Long): Int

    @Insert
    suspend fun insertEntries(entries: List<PlaylistEntry>)

    @Query("DELETE FROM playlist_entries WHERE id = :entryId")
    suspend fun deleteEntry(entryId: Long)

    @Query("UPDATE playlist_entries SET startMs = :startMs, trimDb = :trimDb, playsOn = :playsOn WHERE id = :entryId")
    suspend fun setStageOptions(entryId: Long, startMs: Long, trimDb: Int, playsOn: Boolean?)

    @Query("UPDATE playlist_entries SET position = :position WHERE id = :entryId")
    suspend fun setPosition(entryId: Long, position: Int)

    @Transaction
    suspend fun append(playlistId: Long, trackIds: List<Long>) {
        val start = lastPosition(playlistId) + 1
        insertEntries(trackIds.mapIndexed { i, id -> PlaylistEntry(playlistId = playlistId, trackId = id, position = start + i) })
    }

    /** Makes a playlist from a backup. The entries say which songs, with their stage options. */
    @Transaction
    suspend fun createWithEntries(playlist: Playlist, entries: List<PlaylistEntry>) {
        val id = insert(playlist)
        insertEntries(entries.mapIndexed { i, entry -> entry.copy(id = 0, playlistId = id, position = i) })
    }

    @Transaction
    suspend fun create(playlist: Playlist, trackIds: List<Long>): Long {
        val id = insert(playlist)
        append(id, trackIds)
        return id
    }

    @Transaction
    suspend fun reorder(entryIds: List<Long>) {
        entryIds.forEachIndexed { position, id -> setPosition(id, position) }
    }
}

@Dao
interface NoteDao {
    /** General notes first, then in the order they come up in the song. */
    @Query("SELECT * FROM notes WHERE trackId = :trackId ORDER BY positionMs IS NOT NULL, positionMs, createdAt")
    fun observe(trackId: Long): Flow<List<Note>>

    @Query("SELECT DISTINCT trackId FROM notes")
    fun observeTracksWithNotes(): Flow<List<Long>>

    @Query("SELECT * FROM notes ORDER BY trackId, positionMs IS NOT NULL, positionMs, createdAt")
    fun observeAll(): Flow<List<Note>>

    @Query("SELECT * FROM notes ORDER BY id")
    suspend fun getAll(): List<Note>

    @Upsert
    suspend fun save(note: Note)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface LyricsDao {
    @Query("SELECT * FROM lyrics WHERE trackId = :trackId")
    fun observe(trackId: Long): Flow<SavedLyrics?>

    @Query("SELECT * FROM lyrics WHERE trackId = :trackId")
    suspend fun get(trackId: Long): SavedLyrics?

    @Query("SELECT * FROM lyrics")
    suspend fun getAll(): List<SavedLyrics>

    @Upsert
    suspend fun saveAll(lyrics: List<SavedLyrics>)

    @Query("DELETE FROM lyrics WHERE trackId = :trackId")
    suspend fun delete(trackId: Long)
}

@Dao
interface SmartPlaylistDao {
    @Query("SELECT * FROM smart_playlists ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<SmartPlaylist>>

    @Query("SELECT * FROM smart_playlists ORDER BY id")
    suspend fun getAll(): List<SmartPlaylist>

    @Upsert
    suspend fun save(playlist: SmartPlaylist): Long

    @Query("DELETE FROM smart_playlists WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface PracticeDao {
    @Query("SELECT * FROM sections WHERE trackId = :trackId ORDER BY startMs, endMs")
    fun observeSections(trackId: Long): Flow<List<Section>>

    @Query("SELECT * FROM sections ORDER BY id")
    suspend fun getAllSections(): List<Section>

    @Upsert
    suspend fun saveSection(section: Section)

    @Query("DELETE FROM sections WHERE id = :id")
    suspend fun deleteSection(id: Long)

    @Query("SELECT * FROM practice WHERE trackId = :trackId")
    suspend fun get(trackId: Long): Practice?

    @Query("SELECT * FROM practice")
    suspend fun getAll(): List<Practice>

    /** Does nothing if the song has just left the library. */
    @Transaction
    suspend fun save(practice: Practice) {
        if (trackExists(practice.trackId)) upsert(practice)
    }

    @Upsert
    suspend fun upsert(practice: Practice)

    @Query("SELECT EXISTS(SELECT 1 FROM tracks WHERE id = :id)")
    suspend fun trackExists(id: Long): Boolean
}

@Dao
interface ScoreDao {
    @Query("SELECT * FROM scores WHERE trackId = :trackId")
    suspend fun get(trackId: Long): SavedScore?

    @Query("SELECT EXISTS(SELECT 1 FROM scores WHERE trackId = :trackId)")
    fun observeHasOne(trackId: Long): Flow<Boolean>

    @Query("SELECT * FROM scores")
    fun observeAll(): Flow<List<SavedScore>>

    @Query("SELECT * FROM scores")
    suspend fun getAll(): List<SavedScore>

    @Query("SELECT DISTINCT file FROM scores")
    suspend fun filesInUse(): List<String>

    /** Does nothing if the song has just left the library. */
    @Transaction
    suspend fun save(score: SavedScore) {
        if (trackExists(score.trackId)) upsert(score)
    }

    @Upsert
    suspend fun upsert(score: SavedScore)

    @Query("UPDATE scores SET marks = :marks WHERE trackId = :trackId")
    suspend fun setMarks(trackId: Long, marks: String)

    @Query("UPDATE scores SET part = :part, notation = :notation WHERE trackId = :trackId")
    suspend fun setShown(trackId: Long, part: Int, notation: String)

    @Query("UPDATE scores SET prefersSongTuning = :prefers WHERE trackId = :trackId")
    suspend fun setPrefersSongTuning(trackId: Long, prefers: Boolean)

    @Query("UPDATE scores SET clicks = :clicks WHERE trackId = :trackId")
    suspend fun setClicks(trackId: Long, clicks: String)

    @Query("DELETE FROM scores WHERE trackId = :trackId")
    suspend fun delete(trackId: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM tracks WHERE id = :id)")
    suspend fun trackExists(id: Long): Boolean
}

@Dao
interface ChordsDao {
    @Query("SELECT * FROM chord_sheets WHERE trackId = :trackId")
    fun observe(trackId: Long): Flow<SavedChords?>

    @Query("SELECT * FROM chord_sheets WHERE trackId = :trackId")
    suspend fun get(trackId: Long): SavedChords?

    @Query("SELECT * FROM chord_sheets")
    suspend fun getAll(): List<SavedChords>

    /** Does nothing if the song has just left the library. */
    @Transaction
    suspend fun save(chords: SavedChords) {
        if (trackExists(chords.trackId)) upsert(chords)
    }

    @Upsert
    suspend fun upsert(chords: SavedChords)

    @Query("DELETE FROM chord_sheets WHERE trackId = :trackId")
    suspend fun delete(trackId: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM tracks WHERE id = :id)")
    suspend fun trackExists(id: Long): Boolean
}

@Dao
interface TuningDao {
    @Query("SELECT * FROM song_tunings WHERE trackId = :trackId")
    fun observe(trackId: Long): Flow<SongTuning?>

    @Query("SELECT * FROM song_tunings WHERE trackId = :trackId")
    suspend fun get(trackId: Long): SongTuning?

    @Query("SELECT * FROM song_tunings")
    suspend fun getAll(): List<SongTuning>

    /** Forgets the song's tuning if there's nothing in it. */
    @Transaction
    suspend fun save(tuning: SongTuning) {
        if (tuning.isEmpty) delete(tuning.trackId) else if (trackExists(tuning.trackId)) upsert(tuning)
    }

    @Upsert
    suspend fun upsert(tuning: SongTuning)

    @Query("DELETE FROM song_tunings WHERE trackId = :trackId")
    suspend fun delete(trackId: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM tracks WHERE id = :id)")
    suspend fun trackExists(id: Long): Boolean
}

data class QueueSummary(val id: Long, val name: String, val songCount: Int, val lastUsedAt: Long)

@Dao
interface QueueDao {
    @Query(
        """
        SELECT q.id, q.name, COUNT(e.id) AS songCount, q.lastUsedAt
        FROM queues q LEFT JOIN queue_entries e ON e.queueId = q.id
        GROUP BY q.id ORDER BY q.lastUsedAt DESC, q.id DESC
        """,
    )
    fun observeAll(): Flow<List<QueueSummary>>

    @Query("SELECT * FROM queues ORDER BY lastUsedAt DESC, id DESC LIMIT 1")
    suspend fun lastUsed(): SavedQueue?

    @Query("SELECT * FROM queues WHERE id = :id")
    suspend fun get(id: Long): SavedQueue?

    @Query("SELECT t.* FROM queue_entries e JOIN tracks t ON t.id = e.trackId WHERE e.queueId = :id ORDER BY e.position")
    suspend fun tracks(id: Long): List<Track>

    @Insert
    suspend fun insert(queue: SavedQueue): Long

    @Query("UPDATE queues SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("UPDATE queues SET edited = :edited WHERE id = :id")
    suspend fun setEdited(id: Long, edited: Boolean)

    @Query("UPDATE queues SET lastUsedAt = :at WHERE id = :id")
    suspend fun markUsed(id: Long, at: Long)

    @Query(
        "UPDATE queues SET currentIndex = :index, positionMs = :positionMs, shuffle = :shuffle, repeatMode = :repeatMode WHERE id = :id",
    )
    suspend fun savePlace(id: Long, index: Int, positionMs: Long, shuffle: Boolean, repeatMode: Int)

    @Query("DELETE FROM queues WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM queue_entries WHERE queueId = :id")
    suspend fun clear(id: Long)

    @Query("SELECT id FROM tracks WHERE removedAt IS NULL")
    suspend fun trackIds(): List<Long>

    @Insert
    suspend fun insertEntries(entries: List<QueueEntry>)

    @Transaction
    suspend fun replaceTracks(id: Long, trackIds: List<Long>) {
        if (get(id) == null) return
        // A song can leave the library while it's still in the player.
        val known = trackIds().toHashSet()
        clear(id)
        insertEntries(trackIds.filter { it in known }.mapIndexed { i, track -> QueueEntry(queueId = id, trackId = track, position = i) })
    }

    @Query("SELECT * FROM queues ORDER BY lastUsedAt DESC, id DESC")
    suspend fun getAll(): List<SavedQueue>

    @Query("SELECT trackId FROM queue_entries WHERE queueId = :id ORDER BY position")
    suspend fun songIds(id: Long): List<Long>

    /** Takes songs out of every queue, and keeps each queue at the song it had got to. */
    @Transaction
    suspend fun takeOut(trackIds: Set<Long>) {
        getAll().forEachIndexed { i, queue ->
            val songs = songIds(queue.id)
            val left = songs.filter { it !in trackIds }
            if (left.size == songs.size) return@forEachIndexed
            // The one used last is the player's own, which has to stay.
            if (left.isEmpty() && i > 0) return@forEachIndexed delete(queue.id)
            replaceTracks(queue.id, left)
            val index = songs.take(queue.currentIndex).count { it !in trackIds }
            val position = if (songs.getOrNull(queue.currentIndex) in trackIds) 0 else queue.positionMs
            savePlace(queue.id, index, position, queue.shuffle, queue.repeatMode)
        }
    }

    @Query("SELECT positionMs FROM resume_points WHERE trackId = :trackId")
    suspend fun resumePoint(trackId: Long): Long?

    @Query("INSERT OR REPLACE INTO resume_points (trackId, positionMs) SELECT id, :positionMs FROM tracks WHERE id = :trackId")
    suspend fun saveResumePoint(trackId: Long, positionMs: Long)

    @Query("DELETE FROM resume_points WHERE trackId = :trackId")
    suspend fun clearResumePoint(trackId: Long)
}

/** How much a song was heard over some time. */
data class HeardTrack(
    @Embedded val track: Track,
    val heardMs: Long,
    val plays: Int,
)

/** One time a song was heard, with the song. */
data class HeardOnce(
    @Embedded val track: Track,
    val startedAt: Long,
    val heardMs: Long,
    val counted: Boolean,
)

@Dao
interface ListenDao {
    /** Leaves out scores without a recording, as practising one isn't listening to music. */
    @Query(
        "INSERT OR REPLACE INTO listens (trackId, startedAt, heardMs, counted) " +
            "SELECT id, :startedAt, :heardMs, :counted FROM tracks WHERE id = :trackId AND source != 'score'",
    )
    suspend fun save(trackId: Long, startedAt: Long, heardMs: Long, counted: Boolean)

    @Query(
        """
        SELECT t.*, SUM(l.heardMs) AS heardMs, SUM(l.counted) AS plays
        FROM listens l JOIN tracks t ON t.id = l.trackId
        WHERE l.startedAt >= :since AND t.removedAt IS NULL
        GROUP BY t.id ORDER BY heardMs DESC
        """,
    )
    fun observeSince(since: Long): Flow<List<HeardTrack>>

    @Query(
        """
        SELECT t.*, l.startedAt, l.heardMs, l.counted
        FROM listens l JOIN tracks t ON t.id = l.trackId
        WHERE l.startedAt >= :from AND l.startedAt < :until AND t.removedAt IS NULL ORDER BY l.startedAt
        """,
    )
    fun observeBetween(from: Long, until: Long): Flow<List<HeardOnce>>

    @Query("SELECT MIN(startedAt) FROM listens")
    fun observeFirst(): Flow<Long?>

    @Query("SELECT * FROM listens ORDER BY startedAt")
    suspend fun getAll(): List<Listen>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(listens: List<Listen>)

    @Query("DELETE FROM listens")
    suspend fun clear()
}
