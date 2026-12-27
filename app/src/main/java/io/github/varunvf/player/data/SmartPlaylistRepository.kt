package io.github.varunvf.player.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** Smart playlists that every library has. The user can't change or delete them. */
enum class ReadyMade(val title: String, val about: String, val rules: SmartRules) {
    MostPlayed(
        "Most played",
        "Your top 50",
        SmartRules(
            listOf(SmartRule(SmartField.PlayCount, SmartOp.AtLeast, "1")),
            sort = SortOrder(SongSort.MostPlayed, descending = true),
            limit = 50,
        ),
    ),
    RecentlyAdded(
        "Recently added",
        "New in the last 30 days",
        SmartRules(
            listOf(SmartRule(SmartField.Added, SmartOp.InLast, "30")),
            sort = SortOrder(SongSort.DateAdded, descending = true),
        ),
    ),
    NotHeardLately(
        "Not heard in a while",
        "No plays in 90 days",
        SmartRules(
            // Songs that were never played would swamp this in a new library.
            listOf(SmartRule(SmartField.PlayCount, SmartOp.AtLeast, "1"), SmartRule(SmartField.LastPlayed, SmartOp.NotInLast, "90")),
            sort = SortOrder(SongSort.LastPlayed),
        ),
    ),
    HasNotes(
        "Has notes",
        "Songs you've written notes on",
        SmartRules(listOf(SmartRule(SmartField.HasNotes, SmartOp.Yes))),
    ),
    ;

    /** Below zero, so it can't be the id of one the user made. */
    val id: Long get() = -1L - ordinal

    companion object {
        fun withId(id: Long): ReadyMade? = entries.firstOrNull { it.id == id }
    }
}

/** A smart playlist with the songs that fit it now. */
data class FilledSmartPlaylist(
    val id: Long,
    val name: String,
    val rules: SmartRules,
    val tracks: List<Track>,
)

class SmartPlaylistRepository(database: AppDatabase) {
    private val dao = database.smartPlaylistDao()

    /** Scores without a recording don't turn up among music. */
    private val songs = database.trackDao().observeAll().map { tracks -> tracks.filterNot { it.isScoreOnly } }

    val all: Flow<List<FilledSmartPlaylist>> = combine(
        dao.observeAll(),
        songs,
        database.noteDao().observeTracksWithNotes(),
    ) { playlists, tracks, noted ->
        val withNotes = noted.toSet()
        playlists.map {
            val rules = SmartRules.fromJson(it.rules)
            FilledSmartPlaylist(it.id, it.name, rules, rules.apply(tracks, withNotes))
        }
    }.flowOn(Dispatchers.Default)

    val readyMade: Flow<List<FilledSmartPlaylist>> = combine(
        songs,
        database.noteDao().observeTracksWithNotes(),
    ) { tracks, noted ->
        val withNotes = noted.toSet()
        ReadyMade.entries.map { FilledSmartPlaylist(it.id, it.title, it.rules, it.rules.apply(tracks, withNotes)) }
    }.flowOn(Dispatchers.Default)

    /** Pass [id] 0 to make a new one. */
    suspend fun save(id: Long, name: String, rules: SmartRules) =
        dao.save(SmartPlaylist(id, name.trim(), rules.toJson(), System.currentTimeMillis()))

    suspend fun delete(id: Long) = dao.delete(id)
}
