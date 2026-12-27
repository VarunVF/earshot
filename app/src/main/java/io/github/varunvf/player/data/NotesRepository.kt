package io.github.varunvf.player.data

import android.content.Context
import android.net.Uri
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** What the user adds to songs: notes and lyrics. */
class NotesRepository(private val context: Context, database: AppDatabase) {
    private val notes = database.noteDao()
    private val lyrics = database.lyricsDao()
    private val tracks = database.trackDao()

    val tracksWithNotes: Flow<Set<Long>> = notes.observeTracksWithNotes().map { it.toSet() }

    /** Every note, by the song it's about. */
    val all: Flow<Map<Long, List<Note>>> = notes.observeAll().map { all -> all.groupBy { it.trackId } }

    fun notesFor(trackId: Long): Flow<List<Note>> = notes.observe(trackId)

    suspend fun save(note: Note) = notes.save(note)

    suspend fun delete(note: Note) = notes.delete(note.id)

    fun savedLyrics(trackId: Long): Flow<Lyrics?> = lyrics.observe(trackId).map { it?.read() }

    /** Takes away what the user added, and returns it. */
    suspend fun removeLyrics(trackId: Long): SavedLyrics? = lyrics.get(trackId).also { lyrics.delete(trackId) }

    suspend fun lyricsAdded(trackId: Long): SavedLyrics? = lyrics.get(trackId)

    suspend fun putBackLyrics(before: SavedLyrics) = lyrics.saveAll(listOf(before))

    /** Keeps lyrics that the user typed or timed. The song's file, and any lyrics in it, stay as they are. */
    suspend fun saveTypedLyrics(trackId: Long, typed: Lyrics) =
        lyrics.saveAll(listOf(SavedLyrics(trackId, TypedLyrics.write(typed), typed = true)))

    /** Returns false if the file has no lyrics in it. */
    suspend fun addLyrics(trackId: Long, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val text = readLyrics(uri) ?: return@withContext false
        lyrics.saveAll(listOf(SavedLyrics(trackId, text)))
        true
    }

    /**
     * Finds the .lrc files in a folder and those inside it, and adds each to the song with the
     * same file name. Where several have it, such as the first songs of two albums, the folders they're in decide.
     * Lyrics that the user typed or timed stay. Returns how many songs got lyrics.
     */
    suspend fun addLyricsFolder(tree: Uri): Int = withContext(Dispatchers.IO) {
        val typed = lyrics.getAll().filter { it.typed }.mapTo(HashSet()) { it.trackId }
        val songs = tracks.getLibrary().filter { it.path != null && it.id !in typed }.groupBy { baseName(it.path!!) }
        val found = ArrayList<Pair<Int, SavedLyrics>>()
        val files = DocumentTree.files(context, tree).filter { it.name.endsWith(".lrc", ignoreCase = true) }.groupBy { baseName(it.name) }
        for ((name, alike) in files) {
            val matches = songs[name] ?: continue
            for (file in alike) {
                // Albums can have folders with the same names inside, such as CD1, so the ones that those are in count too.
                val shared = matches.groupBy { foldersShared(it, file.folder) }
                val most = shared.keys.max()
                if (most == 0 && alike.size > 1 && matches.size > 1) continue
                val text = runCatching { readLyrics(file.uri) }.getOrNull()
                if (text != null) shared.getValue(most).mapTo(found) { most to SavedLyrics(it.id, text) }
            }
        }
        val unique = found.sortedByDescending { it.first }.map { it.second }.distinctBy { it.trackId }
        lyrics.saveAll(unique)
        unique.size
    }

    private fun baseName(path: String) = path.substringAfterLast('/').substringBeforeLast('.').lowercase()

    /** How many folders the song and [folder] have in common, counting up from the one that the file is in. */
    private fun foldersShared(song: Track, folder: String): Int {
        // The path of a song from a picked folder is only its file's name.
        val its = song.path!!.substringBeforeLast('/', song.folder).lowercase().split('/')
        return its.asReversed().zip(folder.lowercase().split('/').asReversed()).takeWhile { (a, b) -> a == b }.size
    }

    /** The file's text, or null if it isn't lyrics. */
    private fun readLyrics(uri: Uri): String? {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readUpTo(MAX_LYRICS_BYTES) }
            ?: throw IOException("Couldn't open the file")
        // Text never has zero bytes, except in UTF-16, which starts with a mark that decodeText removes.
        return decodeText(bytes).takeIf { '\u0000' !in it && Lyrics.parse(it) != null }
    }

    private companion object {
        const val MAX_LYRICS_BYTES = 1024 * 1024
    }
}
