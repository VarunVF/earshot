package io.github.varunvf.player.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks ORDER BY title COLLATE NOCASE")
    fun observeAll(): Flow<List<Track>>

    @Query("SELECT uri FROM tracks WHERE source = 'mediastore'")
    suspend fun mediaStoreUris(): List<String>

    /** Ignores tracks already in the library, so favourites and play counts are kept. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(tracks: List<Track>)

    @Query("DELETE FROM tracks WHERE source = 'mediastore' AND uri IN (:uris)")
    suspend fun deleteMediaStoreUris(uris: List<String>)

    @Query("UPDATE tracks SET favourite = :favourite WHERE id = :id")
    suspend fun setFavourite(id: Long, favourite: Boolean)

    @Query("UPDATE tracks SET playCount = playCount + 1, lastPlayedAt = :at WHERE id = :id")
    suspend fun markPlayed(id: Long, at: Long)
}

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders")
    suspend fun getAll(): List<FolderChoice>

    @Upsert
    suspend fun upsertAll(choices: List<FolderChoice>)
}
