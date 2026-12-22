package io.github.varunvf.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySyncTest {
    private fun compare(
        library: List<Track>,
        files: List<FoundAudio>,
        folders: Map<String, Boolean> = mapOf("Music" to true),
        ignored: Set<String> = emptySet(),
        skipShort: Boolean = true,
    ) = LibrarySync.compare(library, files, folders, ignored, skipShort)

    /** The library row a file would have after being imported. */
    private fun FoundAudio.imported(id: Long) = toTrack().copy(id = id)

    @Test
    fun nothingToDoWhenNothingChanged() {
        val files = listOf(found(1), found(2))
        val result = compare(listOf(files[0].imported(10), files[1].imported(11)), files)
        assertEquals(LibrarySync.Result(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()), result)
    }

    @Test
    fun offersOnlyUnseenFilesFromFoldersNotTurnedDown() {
        val files = listOf(
            found(1),
            found(2),
            found(3, folder = "Recordings"),
            found(4, folder = "Bandcamp"),
            found(5, durationMs = 5_000),
            found(6),
        )
        val result = compare(
            library = listOf(files[0].imported(10)),
            files = files,
            folders = mapOf("Music" to true, "Recordings" to false),
            ignored = setOf(files[5].path!!),
        )
        assertEquals(listOf(2L, 4L), result.newFiles.map { it.mediaId })
        assertEquals(listOf(6L), result.leftOut.map { it.mediaId })
    }

    @Test
    fun shortClipsAreOfferedWhenNotSkipped() {
        val result = compare(emptyList(), listOf(found(5, durationMs = 5_000)), skipShort = false)
        assertEquals(1, result.newFiles.size)
    }

    @Test
    fun fillsInDetailsForSongsFromTheFirstVersion() {
        val old = track(id = 10, title = "Song 1", uri = "content://media/1", path = null)
        val result = compare(listOf(old), listOf(found(1, trackNumber = 7)))
        assertEquals(7, result.updates.single().trackNumber)
        assertEquals("/storage/emulated/0/Music/Song 1.mp3", result.updates.single().path)
        assertTrue(result.newFiles.isEmpty())
    }

    @Test
    fun movedSongIsUpdatedInsteadOfOfferedAsNew() {
        val before = found(1, title = "Tide")
        val after = before.copy(mediaId = 9, uri = "content://media/9", folder = "Music/New", path = "/storage/emulated/0/Music/New/Tide.mp3")
        val result = compare(listOf(before.imported(10)), listOf(after))
        assertEquals("Music/New", result.updates.single().folder)
        assertEquals(10L, result.updates.single().id)
        assertTrue(result.newFiles.isEmpty())
        assertTrue(result.missing.isEmpty())
    }

    @Test
    fun ambiguousCopiesAreNotGuessedAt() {
        val lost = found(1, title = "Tide", sizeBytes = 5, durationMs = 60_000)
        val copies = listOf("A", "B").mapIndexed { i, dir ->
            found(20L + i, title = "Tide", folder = "Music/$dir", sizeBytes = 5, durationMs = 60_000)
        }
        val result = compare(listOf(lost.imported(10)), copies)
        assertEquals(1, result.missing.size)
        assertEquals(2, result.newFiles.size)
    }

    @Test
    fun rebuiltMediaIndexDoesNotMixUpSongs() {
        // Android gave the two files each other's old numbers.
        val a = found(1, title = "A")
        val b = found(2, title = "B")
        val library = listOf(a.imported(10), b.imported(11))
        val result = compare(library, listOf(a.copy(uri = b.uri, mediaId = 2), b.copy(uri = a.uri, mediaId = 1)))
        assertEquals(mapOf(10L to b.uri, 11L to a.uri), result.updates.associate { it.id to it.uri })
        assertEquals(listOf("A", "B"), result.updates.sortedBy { it.id }.map { it.title })
        assertTrue(result.newFiles.isEmpty())
    }

    @Test
    fun deletedSongWhoseNumberWasReusedIsMissing() {
        val gone = found(1, title = "Gone")
        val other = found(1, title = "Other", sizeBytes = 77)
        val result = compare(listOf(gone.imported(10)), listOf(other))
        assertEquals(listOf(10L), result.missing.map { it.id })
        assertEquals(listOf(10L), result.staleUris)
        assertEquals(listOf("Other"), result.newFiles.map { it.title })
    }

    @Test
    fun choosingFoldersKeepsSongsFromFoldersThatWereNotListed() {
        val library = listOf(
            track(1, folder = "Music/A"),
            track(2, folder = "Podcasts"),
            track(3, folder = "SD card music"),
            track(4, folder = "Music", durationMs = 5_000),
        )
        val removed = LibrarySync.removedByChoice(library, setOf("Music"), setOf("Music", "Podcasts"), skipShortClips = true)
        assertEquals(listOf(2L, 4L), removed.map { it.id })
    }
}
