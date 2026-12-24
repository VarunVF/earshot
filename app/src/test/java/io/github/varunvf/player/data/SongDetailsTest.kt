package io.github.varunvf.player.data

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.score.ScoreShelf
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The user's own details for songs, which have to outlast anything that happens to the files. */
@RunWith(AndroidJUnit4::class)
class SongDetailsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = database()
    private val editor = SongEditor(db)
    private var phone = listOf(found(1, "gemini_01"), found(2, "Lune"))
    private val library = LibraryRepository(context, db) { phone }

    private fun database() = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()

    private fun covers(db: AppDatabase) = CustomCovers(context, db.trackDao(), File(context.filesDir, "test-covers"))

    @After
    fun close() = db.close()

    private suspend fun song(id: Long = 1) = db.trackDao().get(id)!!

    private suspend fun addSongs() {
        library.importFolders(setOf("Music"), setOf("Music"), skipShortClips = false)
        db.trackDao().setFavourite(1, true)
    }

    @Test
    fun keepsTheEditAndWhatTheFileSays() = runBlocking {
        addSongs()
        val edited = editor.save(1, song().details.copy(title = "Tide", artist = "Kavi"))!!
        assertEquals(edited, song())
        assertEquals(listOf("Tide", "Kavi", true), song().run { listOf(title, artist, favourite) })
        assertEquals(SongDetails("gemini_01"), editor.inFile(1).first())

        editor.save(1, song().details.copy(title = "Tide 2"))
        assertEquals("the first title, not the one before", SongDetails("gemini_01"), editor.inFile(1).first())

        editor.save(1, editor.inFile(1).first()!!)
        assertEquals(SongDetails("gemini_01"), song().details)
        assertNull(editor.inFile(1).first())
        assertNull("not in the library", editor.save(99, SongDetails("x")))
    }

    @Test
    fun aScanChangesOnlyWhatTheUserDidNot() = runBlocking {
        addSongs()
        editor.save(1, song().details.copy(title = "Tide"))
        library.checkForChanges(false)
        assertEquals("Tide", song().title)

        // The file gets new tags, a new place and a new address, all of which count except the title.
        phone = listOf(
            phone[0].copy(title = "Track 1", artist = "Kavi", path = "/storage/emulated/0/Music/Kavi/1.mp3", folder = "Music/Kavi"),
            phone[1],
        )
        library.checkForChanges(false)
        assertEquals(listOf("Tide", "Kavi", "Music/Kavi"), song().run { listOf(title, artist, folder) })
        assertEquals(SongDetails("Track 1", "Kavi"), editor.inFile(1).first())

        // The file now says the same as the user, so there's no edit left.
        phone = listOf(phone[0].copy(title = "Tide"), phone[1])
        library.checkForChanges(false)
        assertNull(editor.inFile(1).first())
    }

    @Test
    fun findsAMovedFileByItsOwnTitle() = runBlocking {
        addSongs()
        editor.save(1, song().details.copy(title = "Tide"))
        phone = listOf(phone[0].copy(mediaId = 70, uri = "content://media/70", folder = "Download", path = "/storage/emulated/0/Download/x.mp3"), phone[1])
        val review = library.checkForChanges(false)
        assertTrue(review.newFiles.isEmpty() && review.missing.isEmpty())
        assertEquals(listOf("Tide", "content://media/70", true), song().run { listOf(title, uri, favourite) })

        phone = phone.drop(1)
        assertEquals("shown as the user knows it", listOf("Tide"), library.checkForChanges(false).missing.map { it.title })
    }

    @Test
    fun backupsCarryEdits() = runBlocking {
        addSongs()
        editor.save(1, song().details.copy(title = "Tide", year = 2021))
        editor.save(2, song(2).details.copy(genre = "Jazz"))
        val file = Uri.fromFile(File(context.cacheDir, "edits.backup"))
        val settings = SettingsStore(context)
        BackupRepository(context, db, settings, covers(db), ScoreShelf(context, db.scoreDao(), db.tuningDao())).backUp(file)

        // On a new phone, before the files are found and after.
        val other = database()
        BackupRepository(context, other, settings, covers(other), ScoreShelf(context, other.scoreDao(), other.tuningDao())).restore(file)
        assertEquals(setOf("Tide", "Lune"), other.trackDao().getAll().map { it.title }.toSet())
        val scan = LibraryRepository(context, other) { phone }.checkForChanges(false)
        assertTrue(scan.newFiles.isEmpty() && scan.missing.isEmpty())
        val tide = other.trackDao().getAll().single { it.title == "Tide" }
        assertEquals(2021, tide.year)
        assertEquals(SongDetails("gemini_01"), SongEditor(other).inFile(tide.id).first())

        // Where the song has been changed differently since, that stays. Restoring twice adds nothing.
        SongEditor(other).save(tide.id, tide.details.copy(title = "Tide (live)"))
        BackupRepository(context, other, settings, covers(other), ScoreShelf(context, other.scoreDao(), other.tuningDao())).restore(file)
        assertEquals(listOf("Lune" to "Jazz", "Tide (live)" to null), other.trackDao().getAll().map { it.title to it.genre }.sortedBy { it.first })
        other.close()
    }
}
