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
import org.junit.Assert.assertFalse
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

        val card = songs().single { it.title == "Card song" }.id
        db.noteDao().save(Note(trackId = card, positionMs = null, text = "Capo 2", createdAt = 1))
        library.removeMissing(library.checkForChanges(true).missing.map { it.id })
        assertEquals(listOf("Tide"), titlesIn(mix))
        assertTrue(library.checkForChanges(true).missing.isEmpty())
        assertTrue(library.removedTracks.first().isEmpty())

        // The card is back, with another address for the song. It's offered, not added by itself.
        phone = listOf(found(1, "Tide"), found(2, "Card song", folder = "CardMusic").copy(uri = "content://media/60"))
        val review = library.checkForChanges(true)
        assertEquals(listOf("Card song"), review.newFiles.map { it.title })
        assertEquals(listOf("Tide"), titles())
        library.applyReview(review, setOf("content://media/60"))
        assertEquals(listOf("Card song", "Tide"), titlesIn(mix))
        assertEquals("Capo 2", db.noteDao().observe(card).first().single().text)
        assertTrue(library.checkForChanges(true).newFiles.isEmpty())
    }

    @Test
    fun turningAFolderOffAndOnAgainKeepsEverythingInIt() = runBlocking {
        phone = listOf(found(1, "A"), found(2, "B"), found(3, "C", folder = "Lessons"))
        import("Music", "Lessons")
        val (a, b, c) = songs().map { it.id }
        val mix = playlists.create("Mix", listOf(c, a))
        library.setFavourite(c, true)
        db.noteDao().save(Note(trackId = c, positionMs = 5_000, text = "Slide", createdAt = 1))
        db.lyricsDao().saveAll(listOf(SavedLyrics(c, "La")))
        db.practiceDao().saveSection(Section(0, c, "Solo", 0, 9_000))
        library.removeTracks(listOf(b))

        import("Music")
        assertEquals(listOf("A"), titles())
        assertEquals(listOf("A"), titlesIn(mix))
        // The folder is still listed to turn on, and nothing in it is offered until then.
        assertEquals(mapOf("Music" to 1, "Lessons" to 1), library.scanDevice().associate { it.path to it.count })
        assertTrue(library.checkForChanges(true).newFiles.isEmpty())
        assertEquals(listOf("B"), library.removedTracks.first().map { it.title })

        import("Music", "Lessons")
        // Turning folders on doesn't bring back a song that was removed by itself.
        assertEquals(listOf("A", "C"), titles())
        assertEquals(listOf("C", "A"), titlesIn(mix))
        assertTrue(songs().single { it.id == c }.favourite)
        assertEquals("Slide", db.noteDao().observe(c).first().single().text)
        assertEquals(listOf(c), db.lyricsDao().getAll().map { it.trackId })
        assertEquals("Solo", db.practiceDao().getAllSections().single().name)
    }

    @Test
    fun skipsInTheSavedQueueWithoutAPlayer() = runBlocking {
        phone = listOf(found(1, "A"), found(2, "B"), found(3, "C"))
        import("Music")
        val queues = QueueRepository(db.queueDao())
        queues.skip(forward = true) // Nothing to do yet.
        val id = db.queueDao().insert(SavedQueue(name = "All", currentIndex = 1, positionMs = 900, lastUsedAt = 1))
        db.queueDao().replaceTracks(id, songs().map { it.id })
        suspend fun place() = db.queueDao().get(id)!!.let { it.currentIndex to it.positionMs }

        queues.skip(forward = true)
        assertEquals(2 to 0L, place())
        queues.skip(forward = true) // The last song.
        assertEquals(2 to 0L, place())
        queues.skip(forward = false)
        queues.skip(forward = false)
        queues.skip(forward = false)
        assertEquals(0 to 0L, place())
        db.queueDao().savePlace(id, 0, 0, false, 2) // Repeating all.
        queues.skip(forward = false)
        assertEquals(2 to 0L, place())
        db.queueDao().savePlace(id, 1, 0, true, 0)
        queues.skip(forward = true)
        assertTrue(place().first != 1)
    }

    @Test
    fun movesInTheSavedSongWithoutAPlayer() = runBlocking {
        phone = listOf(found(1, "A"), found(2, "B"))
        import("Music")
        val queues = QueueRepository(db.queueDao())
        queues.moveTo(0.5f) // Nothing to do yet.
        val id = db.queueDao().insert(SavedQueue(name = "All", currentIndex = 1, positionMs = 900, shuffle = true, lastUsedAt = 1))
        db.queueDao().replaceTracks(id, songs().map { it.id })
        queues.moveTo(0.25f)
        val queue = db.queueDao().get(id)!!
        assertEquals(1, queue.currentIndex)
        assertEquals(songs()[1].durationMs / 4, queue.positionMs)
        assertTrue(queue.shuffle)
    }

    @Test
    fun movingToTheStartOfALongSongIsntUndoneByItsOwnPlace() = runBlocking {
        phone = listOf(found(1, "A"))
        import("Music")
        val queues = QueueRepository(db.queueDao())
        val song = songs().single()
        val id = db.queueDao().insert(SavedQueue(name = "All", positionMs = 900_000, lastUsedAt = 1))
        db.queueDao().replaceTracks(id, listOf(song.id))
        db.queueDao().saveResumePoint(song.id, 900_000)
        queues.moveTo(0f)
        assertEquals(0L, db.queueDao().get(id)!!.positionMs)
        assertNull(queues.resumePoint(song.id))
    }

    @Test
    fun removedSongKeepsEverythingUntilItIsBroughtBack() = runBlocking {
        phone = listOf(found(1, "A"), found(2, "B"), found(3, "C"))
        import("Music")
        val (a, b, c) = songs().map { it.id }
        library.setFavourite(b, true)
        val mix = playlists.create("Mix", listOf(b, a, c))
        db.noteDao().save(Note(trackId = b, positionMs = null, text = "Capo 2", createdAt = 1))
        db.listenDao().save(b, 5, 90_000, true)

        library.removeTracks(listOf(b))
        assertEquals(listOf("A", "C"), titles())
        assertEquals(listOf("A", "C"), titlesIn(mix))
        assertEquals(listOf<Any?>(2, a), playlists.all.first().single().let { listOf(it.songCount, it.firstTrackId) })
        assertEquals(listOf("B"), library.removedTracks.first().map { it.title })
        assertTrue(db.listenDao().observeSince(0).first().isEmpty())

        // A scan doesn't offer it, even when its file has moved, or call it missing when the file is gone.
        phone = listOf(found(1, "A"), found(2, "B").copy(uri = "content://media/50", path = "/x/B.mp3"), found(3, "C"))
        library.checkForChanges(true).let { assertTrue(it.newFiles.isEmpty() && it.leftOut.isEmpty() && it.missing.isEmpty()) }
        assertEquals(2, library.scanDevice().single().count)
        phone = listOf(found(1, "A"), found(3, "C"))
        assertTrue(library.checkForChanges(true).missing.isEmpty())
        // Nor does going through the folders, or turning its folder off and on.
        phone = listOf(found(1, "A"), found(2, "B"), found(3, "C"))
        import("Music")
        assertEquals(listOf("A", "C"), titles())
        assertEquals(2, library.countRemovedBy(emptySet(), setOf("Music"), skipShortClips = true))

        library.bringBack(listOf(b))
        assertEquals(listOf("A", "B", "C"), titles())
        assertEquals(listOf("B", "A", "C"), titlesIn(mix))
        assertTrue(songs().single { it.id == b }.favourite)
        assertEquals("Capo 2", db.noteDao().observe(b).first().single().text)
        assertTrue(library.removedTracks.first().isEmpty())
    }

    @Test
    fun turningOffAFolderKeepsTheSongsRemovedFromIt() = runBlocking {
        phone = listOf(found(1, "A"), found(2, "B"))
        import("Music")
        library.removeTracks(songs().filter { it.title == "B" }.map { it.id })
        import()
        assertTrue(titles().isEmpty())
        assertEquals(listOf("B"), library.removedTracks.first().map { it.title })
    }

    @Test
    fun removingSongsKeepsEachQueueAtItsSong() = runBlocking {
        phone = listOf(found(1, "A"), found(2, "B"), found(3, "C"))
        import("Music")
        val (a, b, c) = songs().map { it.id }
        val queues = db.queueDao()
        val only = queues.insert(SavedQueue(name = "Only B", lastUsedAt = 1))
        queues.replaceTracks(only, listOf(b))
        val other = queues.insert(SavedQueue(name = "Other", currentIndex = 2, positionMs = 900, lastUsedAt = 2))
        queues.replaceTracks(other, listOf(b, a, c))
        val last = queues.insert(SavedQueue(name = "Last", currentIndex = 1, positionMs = 900, lastUsedAt = 3))
        queues.replaceTracks(last, listOf(a, b, c))

        library.removeTracks(listOf(b))
        assertNull(queues.get(only))
        assertEquals(listOf("A", "C"), queues.tracks(other).map { it.title })
        assertEquals(1 to 900L, queues.get(other)!!.let { it.currentIndex to it.positionMs })
        // The song it had got to is gone, so it's at the start of the next one.
        assertEquals(1 to 0L, queues.get(last)!!.let { it.currentIndex to it.positionMs })
        // The player can still have the song for a moment.
        queues.replaceTracks(last, listOf(a, b, c))
        assertEquals(listOf("A", "C"), queues.tracks(last).map { it.title })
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
        val score = track(9, "Etude", path = null, uri = SCORE_PREFIX + "a", source = SOURCE_SCORE)
        assertEquals("scores have no file", 1, playlists.exportM3u("Mix", songs() + score, Uri.fromFile(file)))
        assertFalse("Etude" in file.readText())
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
