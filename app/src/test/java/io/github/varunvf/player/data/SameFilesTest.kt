package io.github.varunvf.player.data

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.score.ScoreShelf
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Songs and playlists that are hard to tell apart. */
@RunWith(AndroidJUnit4::class)
class SameFilesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val oldPhone = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val newPhone = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val uri = Uri.fromFile(File(context.cacheDir, "same.backup"))

    @After
    fun close() {
        oldPhone.close()
        newPhone.close()
    }

    private fun backups(db: AppDatabase) = BackupRepository(
        context, db, SettingsStore(context),
        CustomCovers(context, db.trackDao(), File(context.filesDir, "covers")),
        ScoreShelf(context, db.scoreDao(), db.tuningDao(), File(context.filesDir, "scores")),
    )

    /** Stems of one song, as recording apps save them, have the same length and size to the byte. */
    @Test
    fun `stems keep their own notes after Android numbers its files again`() {
        val drums = track(1, "Drums", durationMs = 180_000, sizeBytes = 31_752_044)
        val bass = track(2, "Bass", durationMs = 180_000, sizeBytes = 31_752_044)
        val now = listOf(
            found(1, "Bass", durationMs = 180_000, sizeBytes = 31_752_044),
            found(2, "Drums", durationMs = 180_000, sizeBytes = 31_752_044),
        )
        val updates = LibrarySync.compare(listOf(drums, bass), now, emptyMap(), emptySet(), false).updates
        assertEquals(mapOf(1L to "Drums", 2L to "Bass"), updates.associate { it.id to it.title })
    }

    /** Android keeps a file's number when it's renamed, so the notes go along, even if the new name was another song's. */
    @Test
    fun `renamed songs keep their own notes when they take over each other's names`() {
        val first = track(1, "Take 1")
        val second = track(2, "Take 2")
        fun files(vararg now: FoundAudio) =
            LibrarySync.compare(listOf(first, second), now.toList(), emptyMap(), emptySet(), false).updates.associate { it.id to it.uri }
        // The first was deleted, and the second was given its name. Without tags, the title is the file's name.
        assertEquals(mapOf(2L to second.uri), files(found(2, "Take 1")))
        // Two songs with tags have swapped names.
        assertEquals(
            mapOf(1L to first.uri, 2L to second.uri),
            files(found(1, "Take 1", path = second.path), found(2, "Take 2", path = first.path)),
        )
    }

    /** The song that was deleted since comes later in the backup, and may not take the other's file. */
    @Test
    fun `a renamed song's notes come back to it, not to the song that had its name before`() = runBlocking {
        val renamed = track(7, "Tide", path = "/storage/emulated/0/Music/Tide (1).mp3")
        val deleted = track(8, "Tide", path = "/storage/emulated/0/Music/Tide.mp3")
        oldPhone.trackDao().insertAll(listOf(renamed, deleted))
        oldPhone.noteDao().save(Note(trackId = 7, positionMs = null, text = "Capo 2", createdAt = 3))
        backups(oldPhone).backUp(uri)
        newPhone.trackDao().insertAll(listOf(renamed.copy(id = 1, path = deleted.path)))
        backups(newPhone).restore(uri)
        assertEquals(listOf(1L), newPhone.noteDao().getAll().map { it.trackId })
    }

    /** A copy that has been deleted since can come before the song in the backup. */
    @Test
    fun `a song's notes come back to its own file, not to a copy`() = runBlocking {
        val copy = track(7, "Tide", path = "/storage/emulated/0/Old/Tide.mp3", sizeBytes = 5, durationMs = 9_000)
        val real = track(8, "Tide", sizeBytes = 5, durationMs = 9_000)
        oldPhone.trackDao().insertAll(listOf(copy, real))
        oldPhone.noteDao().save(Note(trackId = 8, positionMs = null, text = "Capo 2", createdAt = 3))
        backups(oldPhone).backUp(uri)
        newPhone.trackDao().insertAll(listOf(real.copy(id = 1)))
        backups(newPhone).restore(uri)
        assertEquals(listOf(1L), newPhone.noteDao().getAll().map { it.trackId })
    }

    /** Nothing stops two playlists from having the same name. */
    @Test
    fun `restoring onto the same phone doesn't copy a playlist whose name is used twice`() = runBlocking {
        oldPhone.trackDao().insertAll(listOf(track(1), track(2)))
        oldPhone.playlistDao().create(Playlist(name = "Set", createdAt = 1), listOf(1))
        oldPhone.playlistDao().create(Playlist(name = "Set", createdAt = 2), listOf(2))
        backups(oldPhone).backUp(uri)
        backups(oldPhone).restore(uri)
        assertEquals(listOf("Set", "Set"), oldPhone.playlistDao().getAll().map { it.name })
    }
}
