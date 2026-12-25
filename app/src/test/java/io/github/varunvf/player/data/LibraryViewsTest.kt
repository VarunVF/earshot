package io.github.varunvf.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryViewsTest {
    private fun titles(tracks: List<Track>, by: SongSort, descending: Boolean = false) =
        LibraryViews.sortSongs(tracks, SortOrder(by, descending)).map { it.title }

    @Test
    fun sortsTitlesIgnoringCaseAndPlacingAccentsByLetter() {
        val songs = listOf("banana", "Zebra", "Élan", "apple", "Fig").map { track(title = it) }
        assertEquals(listOf("apple", "banana", "Élan", "Fig", "Zebra"), titles(songs, SongSort.Title))
        assertEquals(listOf("Zebra", "Fig", "Élan", "banana", "apple"), titles(songs, SongSort.Title, descending = true))
    }

    @Test
    fun songsWithoutAValueStayLastBothWays() {
        val songs = listOf(
            track(title = "None"),
            track(title = "Late", artist = "Z", lastPlayedAt = 9),
            track(title = "Early", artist = "A", lastPlayedAt = 1),
        )
        assertEquals(listOf("Early", "Late", "None"), titles(songs, SongSort.Artist))
        assertEquals(listOf("Late", "Early", "None"), titles(songs, SongSort.Artist, descending = true))
        assertEquals(listOf("Late", "Early", "None"), titles(songs, SongSort.LastPlayed, descending = true))
    }

    @Test
    fun reversedAlbumOrderKeepsTracksInPlayingOrder() {
        val songs = listOf(
            track(title = "a2", album = "A", trackNumber = 2),
            track(title = "b1", album = "B", trackNumber = 1),
            track(title = "a1", album = "A", trackNumber = 1),
        )
        assertEquals(listOf("b1", "a1", "a2"), titles(songs, SongSort.Album, descending = true))
    }

    @Test
    fun albumSongsFollowDiscAndTrackNumbers() {
        val songs = listOf(
            track(title = "d2t1", album = "Live", trackNumber = 2001),
            track(title = "d1t10", album = "Live", trackNumber = 1010),
            track(title = "d1t2", album = "Live", trackNumber = 1002),
        )
        assertEquals(listOf("d1t2", "d1t10", "d2t1"), LibraryViews.albums(songs).single().tracks.map { it.title })
    }

    @Test
    fun discFoldersAreOneAlbum() {
        val songs = listOf(
            track(title = "2-1", album = "Box", folder = "Music/Box/CD 2", trackNumber = 1),
            track(title = "1-1", album = "Box", folder = "Music/Box/CD 1", trackNumber = 1),
            track(title = "1-2", album = "Box", folder = "Music/Box/CD 1", trackNumber = 2),
        )
        assertEquals(listOf("1-1", "1-2", "2-1"), LibraryViews.albums(songs).single().tracks.map { it.title })
    }

    @Test
    fun sameAlbumNameByDifferentArtistsStaysApart() {
        val songs = listOf(
            track(1, artist = "Kavi", album = "Greatest Hits", folder = "Music/Kavi"),
            track(2, artist = "Mira", album = "Greatest Hits", folder = "Music/Mira"),
        )
        assertEquals(listOf("Kavi", "Mira"), LibraryViews.albums(songs).map { it.subtitle })
    }

    @Test
    fun compilationIsOneAlbum() {
        val tagged = listOf(
            track(1, artist = "Kavi", album = "Summer", albumArtist = "Various", folder = "Music/a"),
            track(2, artist = "Mira", album = "Summer", albumArtist = "Various", folder = "Music/b"),
        )
        assertEquals("Various", LibraryViews.albums(tagged).single().subtitle)
        val untagged = tagged.map { it.copy(albumArtist = null, folder = "Music/Summer") }
        assertEquals(LibraryViews.VARIOUS_ARTISTS, LibraryViews.albums(untagged).single().subtitle)
    }

    @Test
    fun songsWithoutTagsGetAGroupOfTheirOwnAtTheEnd() {
        val songs = listOf(track(1), track(2, artist = "Zed", album = "Zoo", year = 2001))
        for (descending in listOf(false, true)) {
            val order = SortOrder(GroupSort.Name, descending)
            assertEquals(listOf("Zoo", "Unknown album"), LibraryViews.sortGroups(LibraryViews.albums(songs), order).map { it.title })
            assertEquals(listOf("Zed", "Unknown artist"), LibraryViews.sortGroups(LibraryViews.artists(songs), order).map { it.title })
        }
    }

    @Test
    fun letterFollowsTheOrder() {
        val song = track(title = "élan", artist = "50 Cent", album = null)
        assertEquals("E", LibraryViews.letterOf(song, SongSort.Title))
        assertEquals("#", LibraryViews.letterOf(song, SongSort.Artist))
        assertNull(LibraryViews.letterOf(song, SongSort.Album))
        assertNull(LibraryViews.letterOf(song, SongSort.Duration))
        val albums = LibraryViews.albums(listOf(track(1, artist = "Kavi", album = "zoo"), track(2))).associateBy { it.title }
        assertEquals("Z", LibraryViews.letterOf(albums.getValue("zoo"), GroupSort.Name))
        assertEquals("K", LibraryViews.letterOf(albums.getValue("zoo"), GroupSort.Artist))
        assertNull(LibraryViews.letterOf(albums.getValue("Unknown album"), GroupSort.Name))
    }

    @Test
    fun foldersShowWhereTheyAre() {
        val groups = LibraryViews.folders(listOf(track(1, folder = "Music/Kavi/Tides"), track(2, folder = "Download")))
        assertEquals(listOf("Tides" to "Music › Kavi", "Download" to null), groups.map { it.title to it.subtitle })
    }

    @Test
    fun sortOrderSurvivesBeingSaved() {
        val order = SortOrder(SongSort.MostPlayed, descending = true)
        assertEquals(order, SortOrder.parse<SongSort>(order.toString()))
        assertNull(SortOrder.parse<SongSort>("Nonsense:asc"))
        assertNull(SortOrder.parse<SongSort>(null))
    }
}
