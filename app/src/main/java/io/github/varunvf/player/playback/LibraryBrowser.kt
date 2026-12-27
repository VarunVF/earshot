package io.github.varunvf.player.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import io.github.varunvf.player.data.AppDatabase
import io.github.varunvf.player.data.GroupSort
import io.github.varunvf.player.data.LibraryViews
import io.github.varunvf.player.data.SmartRules
import io.github.varunvf.player.data.SongSort
import io.github.varunvf.player.data.SortOrder
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.TrackGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Songs to play, and which one to start with. */
data class Selection(val name: String, val tracks: List<Track>, val index: Int)

/**
 * The library as folders of folders, for Android Auto and other apps that browse it. A song's
 * id names the list it was picked from, so that picking it plays the rest of the list too.
 */
class LibraryBrowser(private val database: AppDatabase) {

    val root: MediaItem = folder(ROOT, "Earshot", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)

    /** What's in a folder. Null if there's no such folder. */
    suspend fun children(id: String): List<MediaItem>? = withContext(Dispatchers.Default) {
        when (id) {
            ROOT -> listOf(
                folder(RECENT, "Recently played", MediaMetadata.MEDIA_TYPE_PLAYLIST),
                folder(FAVOURITES, "Favourites", MediaMetadata.MEDIA_TYPE_PLAYLIST),
                folder(PLAYLISTS, "Playlists", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
                folder(ALBUMS, "Albums", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
                folder(ARTISTS, "Artists", MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS),
                folder(SONGS, "Songs", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED),
            )
            PLAYLISTS -> smartPlaylists().map { folder("$SMART${it.first}", it.second, MediaMetadata.MEDIA_TYPE_PLAYLIST) } +
                database.playlistDao().observeAll().first()
                    .map { folder("$PLAYLIST${it.id}", it.name, MediaMetadata.MEDIA_TYPE_PLAYLIST) }
            ALBUMS -> albums().map { folder("$ALBUM${it.key}", it.title, MediaMetadata.MEDIA_TYPE_ALBUM, it.subtitle) }
            ARTISTS -> artists().map { folder("$ARTIST${it.key}", it.title, MediaMetadata.MEDIA_TYPE_ARTIST) }
            else -> list(id)?.second?.map { song(it, id) }
        }
    }

    suspend fun item(id: String): MediaItem? = if (id == ROOT) root else withContext(Dispatchers.Default) { findItem(id) }

    private suspend fun findItem(id: String): MediaItem? = when {
        id.startsWith(SONG) -> parse(id)?.let { (track, from) -> database.trackDao().get(track)?.let { song(it, from) } }
        else -> children(ROOT)?.firstOrNull { it.mediaId == id }
            ?: list(id)?.let { folder(id, it.first, MediaMetadata.MEDIA_TYPE_PLAYLIST) }
    }

    suspend fun search(query: String): List<MediaItem> = withContext(Dispatchers.Default) { find(query).map { song(it, "$SEARCH$query") } }

    /** What to play for a song or folder picked in another app. Null if it isn't one of ours. */
    suspend fun select(id: String): Selection? = withContext(Dispatchers.Default) {
        val (track, from) = parse(id) ?: (null to id)
        val (name, tracks) = list(from) ?: return@withContext null
        val index = if (track == null) 0 else tracks.indexOfFirst { it.id == track }
        if (index < 0 || tracks.isEmpty()) null else Selection(name, tracks, index)
    }

    /** For "play … on Earshot". An empty request plays anything. */
    suspend fun selectBySearch(query: String): Selection? = withContext(Dispatchers.Default) {
        val tracks = if (query.isBlank()) library().shuffled() else find(query)
        if (tracks.isEmpty()) null else Selection(query.ifBlank { "All songs" }, tracks, 0)
    }

    /** The name and songs of a folder that has songs in it. */
    private suspend fun list(id: String): Pair<String, List<Track>>? = when {
        id == RECENT -> "Recently played" to
            library().filter { it.lastPlayedAt != null }.sortedByDescending { it.lastPlayedAt }.take(100)
        id == FAVOURITES -> "Favourites" to byTitle(everything().filter { it.favourite })
        id == SONGS -> "All songs" to byTitle(library())
        id.startsWith(PLAYLIST) -> id.removePrefix(PLAYLIST).toLongOrNull()?.let { playlist ->
            database.playlistDao().getAll().firstOrNull { it.id == playlist }
                ?.let { it.name to database.playlistDao().observeTracks(playlist).first().map { entry -> entry.track } }
        }
        id.startsWith(SMART) -> smartPlaylists().firstOrNull { "$SMART${it.first}" == id }?.let { it.second to it.third() }
        id.startsWith(ALBUM) -> albums().firstOrNull { "$ALBUM${it.key}" == id }?.let { it.title to it.tracks }
        id.startsWith(ARTIST) -> artists().firstOrNull { "$ARTIST${it.key}" == id }?.let { it.title to it.tracks }
        id.startsWith(SEARCH) -> id.removePrefix(SEARCH).let { it to find(it) }
        else -> null
    }

    private suspend fun everything() = database.trackDao().getLibrary().filter { !it.isMissing }

    /** Without scores that have no recording. They only turn up where the user put them. */
    private suspend fun library() = everything().filter { !it.isScoreOnly }

    private suspend fun albums(): List<TrackGroup> =
        LibraryViews.sortGroups(LibraryViews.albums(library()), SortOrder(GroupSort.Name))

    private suspend fun artists(): List<TrackGroup> =
        LibraryViews.sortGroups(LibraryViews.artists(library()), SortOrder(GroupSort.Name))

    private fun byTitle(tracks: List<Track>) = LibraryViews.sortSongs(tracks, SortOrder(SongSort.Title))

    private suspend fun smartPlaylists(): List<Triple<Long, String, suspend () -> List<Track>>> =
        database.smartPlaylistDao().getAll().map { saved ->
            Triple(saved.id, saved.name) {
                val noted = database.noteDao().observeTracksWithNotes().first().toSet()
                SmartRules.fromJson(saved.rules).apply(library(), noted)
            }
        }

    /** Best matches first: the whole title or artist, then anything that has all the words. */
    private suspend fun find(query: String): List<Track> {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val whole = words.joinToString(" ")
        return byTitle(library())
            .filter { track ->
                val text = listOfNotNull(track.title, track.artist, track.album).joinToString(" ").lowercase()
                words.all { it in text }
            }
            .sortedByDescending { it.title.lowercase() == whole || it.artist?.lowercase() == whole }
    }

    private fun song(track: Track, from: String): MediaItem = track.toMediaItem().buildUpon()
        .setMediaId("$SONG${track.id}:$from")
        // Other apps can't open the file, and don't need to.
        .setUri(null as Uri?)
        .setRequestMetadata(MediaItem.RequestMetadata.EMPTY)
        .setMediaMetadata(track.toMediaItem().mediaMetadata.buildUpon().setArtworkUri(null).build())
        .build()

    /** Splits a song's id into the song and the list it's from. */
    private fun parse(id: String): Pair<Long, String>? {
        if (!id.startsWith(SONG)) return null
        val rest = id.removePrefix(SONG)
        return rest.substringBefore(':').toLongOrNull()?.let { it to rest.substringAfter(':') }
    }

    private fun folder(id: String, title: String, type: Int, subtitle: String? = null): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setMediaType(type)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .build(),
        )
        .build()

    private companion object {
        const val ROOT = "root"
        const val RECENT = "recent"
        const val FAVOURITES = "favourites"
        const val PLAYLISTS = "playlists"
        const val ALBUMS = "albums"
        const val ARTISTS = "artists"
        const val SONGS = "songs"
        const val PLAYLIST = "playlist:"
        const val SMART = "smart:"
        const val ALBUM = "album:"
        const val ARTIST = "artist:"
        const val SEARCH = "search:"
        const val SONG = "song:"
    }
}
