package io.github.varunvf.player.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** How an M3U import went. [playlistId] is null if no songs were found, so nothing was created. */
data class ImportedPlaylist(
    val playlistId: Long?,
    val name: String,
    val matched: Int,
    /** Songs the file lists that aren't in the library. */
    val notFound: List<String>,
)

class PlaylistRepository(private val context: Context, database: AppDatabase) {
    private val playlists = database.playlistDao()
    private val tracks = database.trackDao()

    val all: Flow<List<PlaylistSummary>> = playlists.observeAll()

    fun tracksIn(playlistId: Long): Flow<List<PlaylistTrack>> = playlists.observeTracks(playlistId)

    suspend fun create(name: String, trackIds: List<Long> = emptyList()): Long =
        playlists.create(Playlist(name = name.trim(), createdAt = System.currentTimeMillis()), trackIds)

    suspend fun rename(id: Long, name: String) = playlists.rename(id, name.trim())

    suspend fun delete(id: Long) = playlists.delete(id)

    /** Adds songs to the end, leaving out any already in the playlist. Returns how many were added. */
    suspend fun add(playlistId: Long, trackIds: List<Long>): Int {
        val present = playlists.trackIds(playlistId).toHashSet()
        val new = trackIds.filter { present.add(it) }
        playlists.append(playlistId, new)
        return new.size
    }

    suspend fun removeEntry(entryId: Long) = playlists.deleteEntry(entryId)

    suspend fun reorder(entryIds: List<Long>) = playlists.reorder(entryIds)

    /** Reads an M3U file and makes a playlist from the songs in it that are in the library. */
    suspend fun importM3u(uri: Uri): ImportedPlaylist = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            // A playlist is a few hundred kilobytes at most; anything bigger is some other file.
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_M3U_BYTES) throw IOException("Too big to be a playlist")
            }
            out.toByteArray()
        } ?: throw IOException("Couldn't open the file")

        val parsed = M3u.parse(bytes)
        val name = parsed.name ?: fileName(uri)?.substringBeforeLast('.')?.ifBlank { null } ?: "Imported playlist"
        val matches = M3u.match(parsed.entries, tracks.getAll())
        val found = matches.filterNotNull()
        val notFound = parsed.entries.zip(matches).filter { it.second == null }
            .map { (entry, _) -> entry.label ?: entry.location.substringAfterLast('/').substringAfterLast('\\') }
        if (found.isEmpty()) return@withContext ImportedPlaylist(null, name, 0, notFound)
        val unique = uniqueName(name, playlists.names())
        ImportedPlaylist(create(unique, found.map { it.id }), unique, found.size, notFound)
    }

    suspend fun exportM3u(name: String, songs: List<Track>, uri: Uri) = withContext(Dispatchers.IO) {
        // "wt" empties the file first, in case the user chose to replace a longer one.
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Couldn't open the file")
        out.use { it.write(M3u.write(name, songs).toByteArray()) }
    }

    private fun fileName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }

    companion object {
        private const val MAX_M3U_BYTES = 5 * 1024 * 1024

        /** "Running", then "Running (2)", "Running (3)" and so on. */
        fun uniqueName(name: String, taken: Collection<String>): String {
            fun free(candidate: String) = taken.none { it.equals(candidate, ignoreCase = true) }
            if (free(name)) return name
            return generateSequence(2) { it + 1 }.map { "$name ($it)" }.first(::free)
        }
    }
}
