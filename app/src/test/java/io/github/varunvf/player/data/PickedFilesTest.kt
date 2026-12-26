package io.github.varunvf.player.data

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Songs that the user adds by hand, whose files a scan may never see. */
@RunWith(AndroidJUnit4::class)
class PickedFilesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val library = LibraryRepository(context, db) { emptyList() }
    private val file = File(context.cacheDir, "Tide.mp3").apply { writeText("a song") }
    private val uri = Uri.fromFile(file)

    @After
    fun close() = db.close()

    /** After a backup is restored on a new phone, the songs are there but their files are still to be found. */
    @Test
    fun pickingTheFileOfARestoredSongBringsBackItsNotes() = runBlocking {
        db.trackDao().insertAll(listOf(track(1, "Tide", path = "Tide.mp3", uri = "${MISSING_PREFIX}1", folder = "Picked files", sizeBytes = file.length())))
        db.noteDao().save(Note(trackId = 1, positionMs = null, text = "Capo 2", createdAt = 1))
        library.addPickedFiles(listOf(uri))
        val song = db.trackDao().getAll().single()
        assertEquals(1L to uri.toString(), song.id to song.uri)
        assertEquals("Capo 2", db.noteDao().getAll().single().text)
    }

    @Test
    fun pickingTheFolderOfARestoredSongBringsItBack() = runBlocking {
        val storage = FolderProvider(File(context.filesDir, "Earshot")).apply { register(this@PickedFilesTest.context) }
        file.copyTo(File(storage.folder, "Tide.ogg"))
        db.trackDao().insertAll(listOf(track(1, "Tide", path = "Tide.ogg", uri = "${MISSING_PREFIX}1", folder = "Picked files", sizeBytes = file.length())))
        storage.type = "audio/ogg"
        library.addPickedFolder(FolderProvider.TREE)
        val song = db.trackDao().getAll().single()
        assertEquals(1L to false, song.id to song.isMissing)
    }

    /** The same file can be in the library twice, once from a scan and once by hand. */
    @Test
    fun pickingAFileAgainAfterItsScannedCopyLeftDoesNoHarm() = runBlocking {
        db.trackDao().insertAll(
            listOf(
                track(1, "Tide", sizeBytes = file.length()),
                track(2, "Tide", path = "Tide.mp3", uri = uri.toString(), source = SOURCE_PICKED, sizeBytes = file.length()),
            ),
        )
        db.trackDao().setRemoved(listOf(1), 5, comesBack = true)
        library.addPickedFiles(listOf(uri))
        assertEquals(listOf(2L), db.trackDao().getLibrary().map { it.id })
    }
}
