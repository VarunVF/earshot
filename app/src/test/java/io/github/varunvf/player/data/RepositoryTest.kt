package io.github.varunvf.player.data

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private var phone = listOf<FoundAudio>()
    private val library = LibraryRepository(context, db) { phone }
    private val playlists = PlaylistRepository(context, db)

    @After
    fun close() = db.close()

    private suspend fun import(vararg folders: String) {
        val listed = library.scanDevice().map { it.path }.toSet()
        library.importFolders(folders.toSet(), listed, skipShortClips = true)
    }

    private suspend fun songs() = library.allTracks.first()
    private suspend fun titles() = songs().map { it.title }
    private suspend fun titlesIn(playlist: Long) = playlists.tracksIn(playlist).first().map { it.track.title }

    @Test
    fun movedSongKeepsItsPlaylistAndFavourite() = runBlocking {
        phone = listOf(found(1, "Tide"), found(2, "Lune"))
        import("Music")
        val tide = songs().first { it.title == "Tide" }
        library.setFavourite(tide.id, true)
        val mix = playlists.create("Mix", listOf(tide.id))

        phone = listOf(found(1, "Tide").copy(uri = "content://media/50", folder = "Music/New", path = "/x/Tide.mp3"), found(2, "Lune"))
        val review = library.checkForChanges(skipShortClips = true)

        assertTrue(review.newFiles.isEmpty() && review.missing.isEmpty())
        val moved = playlists.tracksIn(mix).first().single().track
        assertEquals("content://media/50", moved.uri)
        assertTrue(moved.favourite)
    }

    @Test
    fun swappedAddressesDoNotBreakTheUniqueRule() = runBlocking {
        phone = listOf(found(1, "A"), found(2, "B"))
        import("Music")
        phone = listOf(found(1, "A").copy(uri = "content://media/2"), found(2, "B").copy(uri = "content://media/1"))
        library.checkForChanges(skipShortClips = true)
        assertEquals(
            mapOf("A" to "content://media/2", "B" to "content://media/1"),
            songs().associate { it.title to it.uri },
        )
    }

    @Test
    fun newSongCanTakeTheAddressOfADeletedOne() = runBlocking {
        phone = listOf(found(1, "Gone"))
        import("Music")
        phone = listOf(found(1, "Other", sizeBytes = 5))
        val review = library.checkForChanges(skipShortClips = true)
        library.applyReview(review, setOf("content://media/1"))
        assertEquals(listOf("Gone", "Other"), titles())

        // The first song's file comes back under another address.
        phone = listOf(found(1, "Other", sizeBytes = 5), found(1, "Gone").copy(uri = "content://media/9"))
        assertTrue(library.checkForChanges(skipShortClips = true).missing.isEmpty())
        assertEquals("content://media/9", songs().first { it.title == "Gone" }.uri)
    }

    @Test
    fun filesLeftOutAreNotOfferedAgainButCanBeAddedLater() = runBlocking {
        phone = listOf(found(1, "Tide"))
        import("Music")
        phone = phone + listOf(found(2, "Keep"), found(3, "Skip"))
        library.applyReview(library.checkForChanges(true), setOf("content://media/2"))
        assertEquals(listOf("Keep", "Tide"), titles())

        val again = library.checkForChanges(true)
        assertTrue(again.newFiles.isEmpty())
        assertEquals(listOf("Skip"), again.leftOut.map { it.title })
        // Going through the folder list again doesn't bring it back either.
        import("Music")
        assertEquals(listOf("Keep", "Tide"), titles())

        library.applyReview(again, setOf("content://media/3"))
        assertEquals(listOf("Keep", "Skip", "Tide"), titles())
        assertTrue(library.checkForChanges(true).leftOut.isEmpty())
    }

    @Test
    fun turningDownAWholeNewFolderTurnsTheFolderOff() = runBlocking {
        phone = listOf(found(1, "Tide"))
        import("Music")
        phone = phone + found(2, "Memo", folder = "Recordings")
        library.applyReview(library.checkForChanges(true), emptySet())
        phone = phone + found(3, "Memo 2", folder = "Recordings")
        val again = library.checkForChanges(true)
        assertTrue(again.newFiles.isEmpty() && again.leftOut.isEmpty())
        // It can still be turned on from the folder list, with everything in it.
        import("Music", "Recordings")
        assertEquals(listOf("Memo", "Memo 2", "Tide"), titles())
    }

    @Test
    fun songsOnARemovedMemoryCardStayInPlaylists() = runBlocking {
        phone = listOf(found(1, "Tide"), found(2, "Card song", folder = "CardMusic"))
        import("Music", "CardMusic")
        val mix = playlists.create("Mix", songs().map { it.id })

        phone = listOf(found(1, "Tide"))
        import("Music")
        assertEquals(listOf("Card song", "Tide"), titlesIn(mix))
        assertEquals(listOf("Card song"), library.checkForChanges(true).missing.map { it.title })

        library.removeTracks(library.checkForChanges(true).missing.map { it.id })
        assertEquals(listOf("Tide"), titlesIn(mix))
    }

    @Test
    fun playlistsAddReorderAndRemove() = runBlocking {
        phone = listOf(found(1, "A"), found(2, "B"), found(3, "C"))
        import("Music")
        val (a, b, c) = songs().map { it.id }
        val mix = playlists.create(" Mix ", listOf(a))
        assertEquals(2, playlists.add(mix, listOf(a, b, c)))
        assertEquals(listOf("A", "B", "C"), titlesIn(mix))

        val entries = playlists.tracksIn(mix).first().map { it.entryId }
        playlists.reorder(listOf(entries[2], entries[0], entries[1]))
        assertEquals(listOf("C", "A", "B"), titlesIn(mix))
        playlists.removeEntry(entries[0])
        assertEquals(listOf("C", "B"), titlesIn(mix))

        val summary = playlists.all.first().single()
        assertEquals("Mix" to 2, summary.name to summary.songCount)
        playlists.delete(mix)
        assertTrue(playlists.all.first().isEmpty())
        assertEquals(3, songs().size)
    }

    @Test
    fun exportsAndImportsM3u() = runBlocking {
        phone = listOf(found(1, "A"), found(2, "B"))
        import("Music")
        val file = File(context.cacheDir, "mix.m3u8")
        playlists.exportM3u("Mix", songs(), Uri.fromFile(file))
        file.appendText("#EXTINF:100,Nobody - Nothing\nnothing.mp3\n")

        playlists.create("Mix")
        val imported = playlists.importM3u(Uri.fromFile(file))
        assertEquals("Mix (2)", imported.name)
        assertEquals(2, imported.matched)
        assertEquals(listOf("Nobody - Nothing"), imported.notFound)
        assertEquals(listOf("A", "B"), titlesIn(assertNotNullId(imported.playlistId)))

        file.writeText("nothing.mp3\n")
        assertNull(playlists.importM3u(Uri.fromFile(file)).playlistId)
        assertEquals(2, playlists.all.first().size)
    }

    private fun assertNotNullId(id: Long?): Long {
        assertNotNull(id)
        return id!!
    }
}
