package io.github.varunvf.player.playback

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.AppDatabase
import io.github.varunvf.player.data.MISSING_PREFIX
import io.github.varunvf.player.data.Playlist
import io.github.varunvf.player.data.SCORE_PREFIX
import io.github.varunvf.player.data.SOURCE_SCORE
import io.github.varunvf.player.data.SmartField
import io.github.varunvf.player.data.SmartOp
import io.github.varunvf.player.data.SmartPlaylistRepository
import io.github.varunvf.player.data.SmartRule
import io.github.varunvf.player.data.SmartRules
import io.github.varunvf.player.data.track
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryBrowserTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val browser = LibraryBrowser(db)

    @Before
    fun fill() = runBlocking {
        db.trackDao().insertAll(
            listOf(
                track(1, "Tide", "Kavi", "Low Pressure", trackNumber = 2, favourite = true),
                track(2, "Harbour", "Kavi", "Low Pressure", trackNumber = 1, lastPlayedAt = 5),
                track(3, "Lune: part 2", "Mira", "Night Bus"),
                track(4, "Gone", "Kavi", uri = MISSING_PREFIX + 4),
            ),
        )
        db.playlistDao().create(Playlist(name = "Evening", createdAt = 1), listOf(3, 1))
        SmartPlaylistRepository(db).save(0, "Loved", SmartRules(listOf(SmartRule(SmartField.Favourite, SmartOp.Yes))))
        Unit
    }

    @After
    fun close() = db.close()

    private suspend fun open(vararg titles: String) = titles.fold(browser.root) { folder, title ->
        browser.children(folder.mediaId)!!.single { it.mediaMetadata.title == title }
    }

    private suspend fun titles(vararg path: String) =
        browser.children(open(*path).mediaId)!!.map { it.mediaMetadata.title.toString() }

    @Test
    fun everyFolderOpens() = runBlocking {
        assertEquals(listOf("Harbour", "Lune: part 2", "Tide"), titles("Songs"))
        assertEquals(listOf("Harbour", "Tide"), titles("Albums", "Low Pressure"))
        assertEquals(listOf("Lune: part 2"), titles("Artists", "Mira"))
        assertEquals(listOf("Lune: part 2", "Tide"), titles("Playlists", "Evening"))
        assertEquals(listOf("Tide"), titles("Playlists", "Loved"))
        assertEquals(listOf("Tide"), titles("Favourites"))
        assertEquals(listOf("Harbour"), titles("Recently played"))
        assertNull(browser.children("nonsense"))
    }

    @Test
    fun scoresWithoutARecordingAreOnlyWhereTheUserPutThem() = runBlocking {
        db.trackDao().insert(track(9, "Etude", "Kavi", favourite = true, lastPlayedAt = 9, path = null, uri = SCORE_PREFIX + 9, source = SOURCE_SCORE))
        db.playlistDao().create(Playlist(name = "Studies", createdAt = 2), listOf(9))
        assertFalse("Etude" in titles("Songs") + titles("Artists", "Kavi") + titles("Recently played") + titles("Playlists", "Loved"))
        assertEquals(listOf("Etude", "Tide"), titles("Favourites"))
        assertEquals(listOf("Etude"), titles("Playlists", "Studies"))
        assertTrue(browser.search("etude").isEmpty())
    }

    @Test
    fun pickingASongPlaysTheListItIsIn() = runBlocking {
        val picked = open("Playlists", "Evening", "Tide")
        val selection = browser.select(picked.mediaId)!!
        assertEquals(Triple("Evening", listOf(3L, 1L), 1), Triple(selection.name, selection.tracks.map { it.id }, selection.index))
        assertEquals("Tide", browser.item(picked.mediaId)?.mediaMetadata?.title)
        assertNull("the file's address stays private", picked.localConfiguration)

        assertEquals(listOf(2L, 1L), browser.select(open("Albums", "Low Pressure").mediaId)!!.tracks.map { it.id })
        assertNull(browser.select("song:99:songs"))
        assertNull(browser.select("7"))
    }

    @Test
    fun searchFindsAllTheWords() = runBlocking {
        assertEquals(listOf("Tide"), browser.search("tide kavi").map { it.mediaMetadata.title })
        assertTrue(browser.search("nothing like this").isEmpty())
        val fromSearch = browser.select(browser.search("lune: part").single().mediaId)!!
        assertEquals(listOf(3L), fromSearch.tracks.map { it.id })
        assertEquals(3, browser.selectBySearch("")!!.tracks.size)
        assertNull(browser.selectBySearch("nothing like this"))
    }
}
