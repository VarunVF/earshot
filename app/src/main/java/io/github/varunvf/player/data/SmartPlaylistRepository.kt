package io.github.varunvf.player.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

/** A smart playlist with the songs that fit it now. */
data class FilledSmartPlaylist(
    val id: Long,
    val name: String,
    val rules: SmartRules,
    val tracks: List<Track>,
)

class SmartPlaylistRepository(database: AppDatabase) {
    private val dao = database.smartPlaylistDao()

    val all: Flow<List<FilledSmartPlaylist>> = combine(
        dao.observeAll(),
        database.trackDao().observeAll(),
        database.noteDao().observeTracksWithNotes(),
    ) { playlists, tracks, noted ->
        val withNotes = noted.toSet()
        playlists.map {
            val rules = SmartRules.fromJson(it.rules)
            FilledSmartPlaylist(it.id, it.name, rules, rules.apply(tracks, withNotes))
        }
    }.flowOn(Dispatchers.Default)

    /** Pass [id] 0 to make a new one. */
    suspend fun save(id: Long, name: String, rules: SmartRules) =
        dao.save(SmartPlaylist(id, name.trim(), rules.toJson(), System.currentTimeMillis()))

    suspend fun delete(id: Long) = dao.delete(id)
}
