package io.github.varunvf.player.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource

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
        fillFolder("Tide.ogg")
        db.trackDao().insertAll(listOf(track(1, "Tide", path = "Tide.ogg", uri = "${MISSING_PREFIX}1", folder = "Picked files", sizeBytes = file.length())))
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

    /** A backup keeps the songs that the user removed, and says so. */
    @Test
    fun pickingAFolderLeavesRemovedSongsRemoved() = runBlocking {
        fillFolder("Tide.ogg")
        db.trackDao().insertAll(listOf(waiting(1, "Tide.ogg")))
        db.trackDao().setRemoved(listOf(1), 5)
        assertEquals(0, library.addPickedFolder(FolderProvider.TREE).added)
        assertTrue(db.trackDao().getAll().single().isRemoved)

        // Picking the file itself does bring it back.
        library.addPickedFiles(listOf(Uri.fromFile(File(context.filesDir, "Earshot/Tide.ogg"))))
        val song = db.trackDao().getAll().single()
        assertEquals(listOf<Any?>(1L, false, null), listOf(song.id, song.isMissing, song.removedAt))
    }

    /** The user hears how many there were, and can ask for them. */
    @Test
    fun pickingAFolderOffersItsRemovedSongs() = runBlocking {
        fillFolder("Tide.ogg")
        fillFolder("Lune.ogg")
        fillFolder("Harbour.ogg")
        fillFolder("Moved.ogg")
        db.trackDao().insertAll(
            listOf(
                waiting(1, "Tide.ogg"),
                track(2, "Lune", path = "Music/Lune.ogg", uri = uri.toString(), sizeBytes = file.length()),
                track(6, "Moved", path = "Music/Moved.ogg", uri = "file:///gone/Moved.ogg", sizeBytes = file.length()),
                track(3, "Not here", path = "Music/Not here.ogg", sizeBytes = file.length()),
                // Two songs of one file, of which only one was removed.
                track(4, "Harbour", path = "Music/Harbour.ogg", sizeBytes = file.length()),
                track(5, "Harbour", path = "Harbour.ogg", sizeBytes = file.length(), source = SOURCE_PICKED),
            ),
        )
        db.noteDao().save(Note(trackId = 1, positionMs = null, text = "Capo 2", createdAt = 1))
        db.trackDao().setRemoved(listOf(1, 2, 3, 4, 6), 5)
        val result = library.addPickedFolder(FolderProvider.TREE)
        assertEquals(0 to listOf(1L, 2L, 6L), result.added to result.removed.map { it.trackId }.sorted())
        assertEquals(listOf(5L), db.trackDao().getLibrary().map { it.id })

        val before = db.trackDao().get(2)!!.uri
        assertEquals(3, library.bringBackFrom(result.removed))
        val songs = db.trackDao().getLibrary().associateBy { it.id }
        assertEquals(setOf(1L, 2L, 5L, 6L), songs.keys)
        assertEquals(false, songs.getValue(1).isMissing)
        assertTrue(songs.getValue(6).uri.startsWith("content://"))
        assertEquals(before, songs.getValue(2).uri)
        assertEquals("Capo 2", db.noteDao().getAll().single().text)
        assertEquals(0, library.bringBackFrom(result.removed))
    }

    /** Copies look the same, so a file goes to the song it was before, and then to one from its folder. */
    @Test
    fun aFolderOffersTheRemovedCopiesThatWereInIt() = runBlocking {
        fillFolder("Tide.ogg")
        fillFolder("Lune.ogg")
        val address = DocumentTree.files(context, FolderProvider.TREE).single { it.name == "Tide.ogg" }.uri.toString()
        db.trackDao().insertAll(
            listOf(
                waiting(1, "Tide.ogg"),
                track(2, "Tide", path = "Tide.ogg", uri = address, source = SOURCE_PICKED, sizeBytes = file.length()),
                track(3, "Lune", path = "Music/Lune.ogg", folder = "Music", sizeBytes = file.length()),
                track(4, "Lune", path = "Documents/Earshot/Lune.ogg", folder = "Documents/Earshot", sizeBytes = file.length()),
            ),
        )
        db.trackDao().setRemoved(listOf(1, 2, 3, 4), 5)
        val removed = library.addPickedFolder(FolderProvider.TREE).removed
        assertEquals(setOf(2L, 4L), removed.mapTo(HashSet()) { it.trackId })
        assertEquals(2, library.bringBackFrom(removed))
        assertEquals(setOf(2L, 4L), db.trackDao().getLibrary().mapTo(HashSet()) { it.id })
    }

    @Test
    fun pickingTheFileOfARemovedSongBringsThatOneBackWhenACopyWaitsForItsFile() = runBlocking {
        db.trackDao().insertAll(
            listOf(
                waiting(1, "Tide.mp3"),
                track(2, "Tide", path = "Tide.mp3", uri = uri.toString(), source = SOURCE_PICKED, sizeBytes = file.length()),
            ),
        )
        db.trackDao().setRemoved(listOf(2), 5)
        library.addPickedFiles(listOf(uri))
        assertEquals(mapOf(1L to "${MISSING_PREFIX}1", 2L to uri.toString()), db.trackDao().getLibrary().associate { it.id to it.uri })
    }

    @Test
    fun anotherSongsFileAtAnOldAddressIsAddedAsNew() = runBlocking {
        db.trackDao().insertAll(listOf(track(1, "Lune", path = "Lune.mp3", uri = uri.toString(), source = SOURCE_PICKED, sizeBytes = 99)))
        db.trackDao().setRemoved(listOf(1), 5, comesBack = true)
        library.addPickedFiles(listOf(uri))
        val new = db.trackDao().getLibrary().single()
        assertEquals("Tide" to uri.toString(), new.title to new.uri)
        assertTrue(db.trackDao().get(1)!!.isRemoved)
    }

    @Test
    fun aFileOfAnotherLengthIsNotTheSame() = runBlocking {
        ShadowMediaMetadataRetriever.addMetadata(
            DataSource.toDataSource(context, uri), MediaMetadataRetriever.METADATA_KEY_DURATION, "90000",
        )
        db.trackDao().insertAll(listOf(waiting(1, "Tide.mp3"), waiting(2, "Tide.mp3").copy(durationMs = 90_500)))
        library.addPickedFiles(listOf(uri))
        assertEquals(mapOf(1L to true, 2L to false), db.trackDao().getAll().associate { it.id to it.isMissing })
        db.trackDao().deleteIds(listOf(2))
        library.addPickedFiles(listOf(uri))
        assertEquals(listOf(true, false), db.trackDao().getAll().map { it.isMissing })
    }

    @Test
    fun aFileGoesToTheCopyFromItsFolderAndNotToARemovedOne() = runBlocking {
        val picked = file.copyTo(File(context.cacheDir, "Music/Live/Tide.mp3"))
        db.trackDao().insertAll(
            listOf(
                waiting(1, "Tide.mp3", folder = "Music/Live"),
                waiting(2, "Tide.mp3", folder = "Music/Lessons"),
                waiting(3, "Tide.mp3", folder = "Music/Live"),
            ),
        )
        db.trackDao().setRemoved(listOf(1), 5)
        library.addPickedFiles(listOf(Uri.fromFile(picked)))
        assertEquals(listOf(3L), db.trackDao().getAll().filter { !it.isMissing }.map { it.id })
    }

    private fun waiting(id: Long, name: String, folder: String = "Picked files") =
        track(id, "Tide", path = name, uri = "$MISSING_PREFIX$id", folder = folder, sizeBytes = file.length())

    private fun fillFolder(name: String) {
        val storage = FolderProvider(File(context.filesDir, "Earshot")).apply { register(this@PickedFilesTest.context) }
        storage.type = "audio/ogg"
        file.copyTo(File(storage.folder, name))
    }
}
