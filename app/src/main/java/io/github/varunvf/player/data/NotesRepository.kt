package io.github.varunvf.player.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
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

    fun notesFor(trackId: Long): Flow<List<Note>> = notes.observe(trackId)

    suspend fun save(note: Note) = notes.save(note)

    suspend fun delete(note: Note) = notes.delete(note.id)

    fun savedLyrics(trackId: Long): Flow<Lyrics?> = lyrics.observe(trackId).map { it?.let(Lyrics::parse) }

    suspend fun removeLyrics(trackId: Long) = lyrics.delete(trackId)

    /** Returns false if the file has no lyrics in it. */
    suspend fun addLyrics(trackId: Long, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val text = readLyrics(uri) ?: return@withContext false
        lyrics.saveAll(listOf(SavedLyrics(trackId, text)))
        true
    }

    /**
     * Finds the .lrc files in a folder and those inside it, and adds each to the song with the
     * same file name. Returns how many songs got lyrics.
     */
    suspend fun addLyricsFolder(tree: Uri): Int = withContext(Dispatchers.IO) {
        val songs = tracks.getAll().filter { it.path != null }.groupBy { baseName(it.path!!) }
        val found = ArrayList<SavedLyrics>()
        val folders = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree)))
        while (folders.isNotEmpty()) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folders.removeFirst())
            context.contentResolver.query(children, documentColumns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1).orEmpty()
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        folders += id
                    } else if (name.endsWith(".lrc", ignoreCase = true)) {
                        val matches = songs[baseName(name)] ?: continue
                        val text = runCatching { readLyrics(DocumentsContract.buildDocumentUriUsingTree(tree, id)) }.getOrNull()
                        if (text != null) matches.mapTo(found) { SavedLyrics(it.id, text) }
                    }
                }
            }
        }
        val unique = found.distinctBy { it.trackId }
        lyrics.saveAll(unique)
        unique.size
    }

    private fun baseName(path: String) = path.substringAfterLast('/').substringBeforeLast('.').lowercase()

    /** The file's text, or null if it isn't lyrics. */
    private fun readLyrics(uri: Uri): String? {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readUpTo(MAX_LYRICS_BYTES) }
            ?: throw IOException("Couldn't open the file")
        // Text never has zero bytes, except in UTF-16, which starts with a mark that decodeText removes.
        return decodeText(bytes).takeIf { '\u0000' !in it && Lyrics.parse(it) != null }
    }

    private companion object {
        const val MAX_LYRICS_BYTES = 1024 * 1024
        val documentColumns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
    }
}
