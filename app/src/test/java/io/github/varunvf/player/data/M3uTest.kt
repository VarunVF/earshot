package io.github.varunvf.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class M3uTest {
    private fun matchOne(text: String, library: List<Track>): Track? =
        M3u.match(M3u.parse(text.toByteArray()).entries, library).single()

    @Test
    fun readsExtendedPlaylist() {
        val text = "\uFEFF#EXTM3U\r\n#PLAYLIST:Running\r\n#EXTINF:185,Kavi - Tide\r\nKavi/Tide.mp3\r\n\r\n# a comment\r\nplain.mp3\r\n"
        val parsed = M3u.parse(text.toByteArray())
        assertEquals("Running", parsed.name)
        assertEquals(
            listOf(M3uEntry("Kavi/Tide.mp3", "Kavi - Tide", 185), M3uEntry("plain.mp3", null, null)),
            parsed.entries,
        )
    }

    @Test
    fun readsOldWindowsEncoding() {
        val bytes = "Café.mp3\n".toByteArray(charset("windows-1252"))
        assertEquals("Café.mp3", M3u.parse(bytes).entries.single().location)
    }

    @Test
    fun unknownLengthIsIgnored() {
        assertNull(M3u.parse("#EXTINF:-1,Kavi - Tide\na.mp3".toByteArray()).entries.single().durationSec)
    }

    @Test
    fun whatItWritesItCanReadBack() {
        val songs = listOf(
            track(1, title = "Tide, Pt. 1", artist = "Kavi", folder = "Music/Kavi"),
            track(2, title = "#1 Fan", path = "#1 Fan.mp3", source = SOURCE_PICKED),
            track(3, title = "Old picked file", path = null, source = SOURCE_PICKED),
            track(4, title = "100% Café", artist = "Mira - Lune", folder = "Music/Mira"),
        )
        val parsed = M3u.parse(M3u.write("My\nmix", songs).toByteArray())
        assertEquals("My mix", parsed.name)
        assertEquals(songs, M3u.match(parsed.entries, songs.shuffled()))
    }

    @Test
    fun matchesPathsFromOtherDevices() {
        val tide = track(1, title = "Tide", folder = "Music/Kavi", path = "/storage/emulated/0/Music/Kavi/01 Tide.mp3")
        assertEquals(tide, matchOne("C:\\Users\\me\\Music\\Kavi\\01 Tide.mp3", listOf(tide)))
        assertEquals(tide, matchOne("../Kavi/01 tide.MP3", listOf(tide)))
        assertEquals(tide, matchOne("file:///sdcard/Music/Kavi/01%20Tide.mp3", listOf(tide)))
        assertNull(matchOne("https://example.com/stream", listOf(tide)))
    }

    @Test
    fun accentsMatchHoweverTheyAreStored() {
        val cafe = track(1, title = "Caf\u00e9")
        assertEquals(cafe, matchOne("Cafe\u0301.mp3", listOf(cafe)))
    }

    @Test
    fun prefersTheSongWhoseFoldersAgree() {
        val a = track(1, title = "Intro", folder = "Music/A")
        val b = track(2, title = "Intro", folder = "Music/B")
        assertEquals(b, matchOne("/old/phone/Music/B/Intro.mp3", listOf(a, b)))
    }

    @Test
    fun sharedFileNameAloneIsNotEnoughWhenThePlaylistDescribesAnotherSong() {
        val other = track(1, title = "Intro", folder = "Music/A", durationMs = 60_000)
        assertNull(matchOne("#EXTINF:200,Mira - Lune\nMusic/B/Intro.mp3", listOf(other)))
    }

    @Test
    fun fallsBackToArtistAndTitle() {
        val lune = track(1, title = "Lune", artist = "Mira", path = "/x/renamed.flac", durationMs = 200_000)
        assertEquals(lune, matchOne("#EXTINF:201,Mira - Lune\ngone.mp3", listOf(lune)))
        assertNull(matchOne("#EXTINF:90,Mira - Lune\ngone.mp3", listOf(lune)))
        assertNull(matchOne("#EXTINF:201,Kavi - Lune\ngone.mp3", listOf(lune)))
    }

    @Test
    fun importedNamesDoNotClash() {
        assertEquals("Run", PlaylistRepository.uniqueName("Run", listOf("Walk")))
        assertEquals("Run (3)", PlaylistRepository.uniqueName("Run", listOf("run", "Run (2)")))
    }
}
