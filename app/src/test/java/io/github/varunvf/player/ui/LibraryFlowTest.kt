package io.github.varunvf.player.ui

import android.content.ComponentName
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.AppDatabase
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.SongSort
import io.github.varunvf.player.data.SortOrder
import io.github.varunvf.player.data.FolderProvider
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.score.CHORD_TAB
import io.github.varunvf.player.ui.theme.EarshotTheme
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Drives the app's screens, down to a real database, with a few songs in it. */
@RunWith(AndroidJUnit4::class)
class LibraryFlowTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var vm: MainViewModel

    @Before
    fun openLibrary() {
        // Robolectric can't run the playback service, so these tests go without a player.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking {
            app.settings.setSetupDone(true)
            app.settings.setSongSort(SortOrder(SongSort.Title))
            app.database.trackDao().insertAll(
                listOf(
                    track(1, "Tide", "Kavi", "Low Pressure", "Music/Kavi", trackNumber = 2, year = 2021),
                    track(2, "Harbour", "Kavi", "Low Pressure", "Music/Kavi", trackNumber = 1, year = 2021),
                    track(3, "Lune", "Mira", "Night Bus", "Music/Mira", trackNumber = 1),
                ),
            )
        }
        // Made here because AndroidX would reuse the first test's application for every test.
        vm = MainViewModel(app)
        compose.setContent { EarshotTheme { EarshotRoot(vm) } }
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performClick()

    private fun waitFor(text: String) = waitFor(hasText(text))

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(5_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    /** The screen is small in tests that type, because dialogs with a text field never settle on a bigger one. */
    private fun scrollTo(text: String) {
        waitFor(hasScrollToNodeAction())
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))
    }

    @Test
    fun `lists scores with and without a song, apart from the music`() {
        tap("Scores")
        waitFor("No scores yet")
        val tab = CHORD_TAB
        runBlocking {
            app.scores.add(checkNotNull(app.database.trackDao().get(3)), tab)
            app.loneScores.add(tab, "C chord")
        }
        waitFor("2 scores")
        compose.onNodeWithText("No song · Text tab").assertIsDisplayed()
        compose.onNodeWithText("Mira · Text tab").assertIsDisplayed()
        // The one that was just added comes first.
        assertEquals(listOf("C chord", "Lune"), order("Lune", "C chord"))
        compose.onNodeWithContentDescription("Options for C chord").performClick()
        compose.onNodeWithText("Add its recording").performClick()
        waitFor(hasText("Choose the song that “C chord” is for", substring = true))
        tap("Harbour")
        waitFor(hasText("couldn't match this", substring = true))
        assertEquals(true, runBlocking { app.database.scoreDao().get(2) } != null)
        assertEquals(false, runBlocking { app.database.trackDao().getLibrary() }.any { it.isScoreOnly })
    }

    @Test
    fun `leaving stops the adding of a recording`() {
        val score = runBlocking { app.loneScores.add(CHORD_TAB, "C chord").track }
        val song = runBlocking { checkNotNull(app.database.trackDao().get(2)) }
        compose.runOnIdle { vm.openingRecordings = score.id }
        waitFor("Add its recording")
        compose.runOnIdle {
            vm.addRecording(score.id, song)
            assertEquals(true, vm.addingRecording)
        }
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("3 songs")
        assertEquals(false, vm.addingRecording)
        // Another try waits for the one that was stopped, so nothing of that can still be on its way.
        compose.runOnIdle { vm.addRecording(score.id, runBlocking { checkNotNull(app.database.trackDao().get(3)) }) }
        waitFor(hasText("couldn't match this", substring = true))
        assertEquals(listOf(false, true), runBlocking { listOf(2L, 3L).map { app.database.scoreDao().get(it) != null } })
    }

    @Test
    fun `finds a song that comes back when its file is picked`() {
        val score = runBlocking { app.loneScores.add(CHORD_TAB, "C chord").track }
        val file = File(app.cacheDir, "Drift.mp3").apply { writeText("a song") }
        runBlocking {
            app.database.trackDao().insert(track(40, "Drift", path = "Music/Drift.mp3", sizeBytes = file.length()))
            app.database.trackDao().setRemoved(listOf(40), 5)
        }
        compose.runOnIdle { vm.addRecording(score.id, Uri.fromFile(file)) }
        waitFor(hasText("couldn't match this", substring = true))
        assertEquals(true, runBlocking { app.database.scoreDao().get(40) } != null)
    }

    @Test
    fun `a score without a song stays out of the songs`() {
        runBlocking { app.loneScores.add(CHORD_TAB, "C chord") }
        waitFor("3 songs")
        compose.onNodeWithText("C chord").assertDoesNotExist()
    }

    /** Titles from top to bottom. */
    private fun order(vararg titles: String): List<String> =
        titles.sortedBy { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }

    private fun savedOrder(): List<String> = runBlocking {
        val playlist = app.playlists.all.first().single()
        app.playlists.tracksIn(playlist.id).first().map { it.track.title }
    }

    private fun waitForSavedOrder(vararg titles: String) {
        var saved = emptyList<String>()
        repeat(100) {
            compose.waitForIdle() // Lets the app's own work on the main thread run.
            saved = savedOrder()
            if (saved == titles.toList()) return
            Thread.sleep(50)
        }
        assertEquals(titles.toList(), saved)
    }

    /** The library has come from another phone, so Earshot asks to look for its songs, but only once. */
    @Test
    fun asksOnceToFindSongsOnANewPhone() {
        val asked = AppDatabase.songsToFind(app).apply { createNewFile() }
        app.isOnNewPhone.value = true
        waitFor("New music")
        assertFalse(app.isOnNewPhone.value || asked.exists())
    }

    @Test
    fun makesAPlaylist() {
        waitFor("Playlists")
        tap("Playlists")
        waitFor("Built automatically")
        scrollTo("New playlist")
        tap("New playlist")
        waitFor("Create")
        compose.onNodeWithText("Create").assertIsNotEnabled()
        compose.onNodeWithText("Name").performTextInput("Evening")
        tap("Create")

        waitFor("Add songs")
        tap("Add songs")
        waitFor("Lune")
        listOf("Tide", "Lune", "Harbour").forEach(::tap)
        tap("Add 3 songs")
        waitForSavedOrder("Tide", "Lune", "Harbour")

        // Songs already in the playlist can't be added twice.
        tap("Add songs")
        waitFor(hasText("Already added", substring = true))
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun reordersAPlaylist() {
        runBlocking { app.playlists.create("Evening", listOf(1, 3, 2)) }
        waitFor("Playlists")
        tap("Playlists")
        waitFor("Evening")
        tap("Evening")
        waitFor(hasContentDescription("Drag to reorder"))
        assertEquals(listOf("Tide", "Lune", "Harbour"), order("Tide", "Lune", "Harbour"))

        // Drag the first song to the end.
        val rowHeight = compose.onNodeWithText("Lune").fetchSemanticsNode().positionInRoot.y -
            compose.onNodeWithText("Tide").fetchSemanticsNode().positionInRoot.y
        compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true)[0].performTouchInput {
            swipe(center, center.copy(y = center.y + rowHeight * 2), durationMillis = 800)
        }
        waitForSavedOrder("Lune", "Harbour", "Tide")

        // Screen readers can move songs without dragging.
        waitFor(hasText("Tide"))
        val moveUp = compose.onNodeWithText("Tide").fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].first { it.label == "Move up" }
        compose.runOnUiThread { moveUp.action() }
        waitForSavedOrder("Lune", "Tide", "Harbour")

        compose.onNodeWithContentDescription("Options for Tide").performClick()
        tap("Remove from playlist")
        waitForSavedOrder("Lune", "Harbour")
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun opensAnAlbumInTrackOrderAndComesBackToTheSameTab() {
        waitFor("Albums")
        tap("Albums")
        waitFor("Low Pressure")
        tap("Low Pressure")
        waitFor("Harbour")
        assertEquals(listOf("Harbour", "Tide"), order("Tide", "Harbour"))
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Night Bus")
        compose.onNodeWithText("Night Bus").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun sortsSongsAndRemembersIt() {
        waitFor("Lune")
        assertEquals(listOf("Harbour", "Lune", "Tide"), order("Harbour", "Lune", "Tide"))
        tap("Sort: Title")
        tap("Length")
        waitFor("Sort: Length")
        assertEquals(listOf("Tide", "Harbour", "Lune"), order("Harbour", "Lune", "Tide"))
        assertEquals(SortOrder(SongSort.Duration), runBlocking { app.settings.songSort.first() })
    }

    @Test
    fun writesANoteFromTheSongInfoScreen() {
        waitFor("Tide")
        compose.onNodeWithContentDescription("Options for Tide").performClick()
        tap("Song info")
        waitFor("Album")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Add a note"))
        tap("Add a note")
        waitFor("Save")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("Capo on the second fret")
        tap("Save")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Whole song", substring = true))
        val saved = runBlocking { app.database.noteDao().getAll().single() }
        assertEquals(1L to "Capo on the second fret", saved.trackId to saved.text)
    }

    @Test
    fun makesASmartPlaylistThatFillsItself() {
        waitFor("Playlists")
        tap("Playlists")
        waitFor("Built automatically")
        compose.onNodeWithContentDescription("Add a playlist").performClick()
        tap("New smart playlist")
        waitFor("Name")
        compose.onNodeWithText("Name").performTextInput("Loved")
        tap("Save")
        waitFor("Built automatically")
        scrollTo("Loved")
        waitFor(hasText("0 songs · Favourite: yes"))
        runBlocking { app.library.setFavourite(3, true) }
        waitFor(hasText("1 song · Favourite: yes"))
        tap("Loved")
        waitFor("Lune")
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun hasReadyMadePlaylists() {
        runBlocking { app.library.setFavourite(3, true) }
        waitFor("Playlists")
        tap("Playlists")
        waitFor("Not heard in a while")
        waitFor("No plays in 90 days")
        tap("Has notes")
        waitFor("No songs yet")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Built automatically")
        // The first of these is the playlist. The other is the tab.
        compose.onAllNodesWithText("Favourites")[0].performClick()
        waitFor("Lune")
        compose.onNodeWithText("Tide").assertDoesNotExist()
    }

    @Test
    fun keepsStageOptionsWithTheSong() {
        runBlocking { app.playlists.create("Gig", listOf(1, 3)) }
        waitFor("Playlists")
        tap("Playlists")
        waitFor("Built automatically")
        scrollTo("Gig")
        tap("Gig")
        waitFor("Lune")
        compose.onNodeWithContentDescription("Options for Lune").performClick()
        tap("On stage")
        waitFor("Save")
        val start = compose.onNode(hasSetTextAction() and hasText("Start at"))
        start.performTextReplacement("soon")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        start.performTextReplacement("0:12")
        compose.onNodeWithContentDescription("Quieter").performScrollTo().performClick().performClick()
        compose.onNodeWithText("Go straight on").performScrollTo().performClick()
        tap("Save")
        val lune = runBlocking {
            app.playlists.tracksIn(app.playlists.all.first().single().id).first { songs -> songs.any { it.stageStartMs > 0 } }
        }.last()
        assertEquals(listOf<Any?>(12_000L, -2, true), listOf(lune.stageStartMs, lune.stageTrimDb, lune.stagePlaysOn))
    }

    @Test
    fun explainsStageModeTheFirstTime() {
        runBlocking { app.playlists.create("Gig", listOf(1, 3)) }
        waitFor("Playlists")
        tap("Playlists")
        waitFor("Built automatically")
        scrollTo("Gig")
        tap("Gig")
        waitFor("Stage mode")
        tap("Stage mode")
        waitFor("Got it")
        tap("Got it")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Got it").fetchSemanticsNodes().isEmpty() }

        compose.onNodeWithContentDescription("Leave stage mode").performClick()
        waitFor("Stage mode")
        tap("Stage mode")
        waitFor(hasContentDescription("Leave stage mode"))
        compose.onNodeWithText("Got it").assertDoesNotExist()
    }

    @Test
    fun setsTheEqualiser() {
        tap("Settings")
        waitFor("Equaliser")
        compose.onNodeWithText("Equaliser").performScrollTo().performClick()
        waitFor("More bass")
        tap("More bass")
        waitFor("+6 dB")
        assertEquals(true, runBlocking { app.settings.equaliser.first { it.on } }.on)
    }

    @Test
    fun opensPracticeFromASongsMenu() {
        waitFor("Tide")
        compose.onNodeWithContentDescription("Options for Tide").performClick()
        compose.onNodeWithText("Score").assertIsDisplayed()
        tap("Practice")
        waitFor("Now playing")
    }

    @Test
    fun ticksSeveralSongsAtOnce() {
        waitFor("Tide")
        compose.onNodeWithText("Tide").performTouchInput { longClick() }
        waitFor("1 selected")
        tap("Lune")
        waitFor("2 selected")
        compose.onNodeWithContentDescription("Options for selected songs").performClick()
        tap("Add to favourites")
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Remove from favourites").fetchSemanticsNodes().size == 2 }
        val favourites = runBlocking { app.library.allTracks.first() }.filter { it.favourite }
        assertEquals(setOf("Tide", "Lune"), favourites.map { it.title }.toSet())
        compose.onNodeWithText("2 selected").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun removesSeveralSongsFromAPlaylist() {
        runBlocking { app.playlists.create("Gig", listOf(1, 3, 2)) }
        tap("Playlists")
        waitFor("Gig")
        tap("Gig")
        waitFor("Lune")
        compose.onNodeWithText("Lune").performTouchInput { longClick() }
        compose.onNodeWithText("Harbour").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Options for selected songs").performClick()
        compose.onNodeWithText("Remove from playlist").performScrollTo().performClick()
        waitForSavedOrder("Tide")
    }

    @Test
    fun removesSongsAndBringsThemBack() {
        waitFor("Tide")
        compose.onNodeWithContentDescription("Options for Tide").performClick()
        compose.onNodeWithText("Remove from library").performScrollTo().performClick()
        waitFor("Undo")
        compose.onNodeWithText("Tide").assertDoesNotExist()
        tap("Undo")
        waitFor("Tide")

        compose.onNodeWithText("Tide").performTouchInput { longClick() }
        tap("Lune")
        compose.onNodeWithContentDescription("Options for selected songs").performClick()
        compose.onNodeWithText("Remove from library").performScrollTo().performClick()
        waitFor(hasText("Removed 2 songs", substring = true))
        compose.onNodeWithText("Harbour").assertIsDisplayed()
        compose.onNodeWithText("Lune").assertDoesNotExist()

        tap("Settings")
        waitFor("Removed songs")
        // The message would be in the way of the tap.
        compose.mainClock.advanceTimeBy(11_000)
        compose.onNodeWithText("Undo").assertDoesNotExist()
        compose.onNodeWithText("Removed songs").performScrollTo().performClick()
        waitFor(hasContentDescription("Bring back Lune"))
        compose.onNodeWithContentDescription("Bring back Lune").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Lune").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Tide").assertIsDisplayed()
        val songs = runBlocking { app.library.allTracks.first() }
        assertEquals(listOf("Harbour", "Lune"), songs.map { it.title })
    }

    /** Removing two copies of a song says the same thing twice, and the message stays up. */
    @Test
    fun undoesTheLatestOfTwoRemovalsThatReadTheSame() {
        runBlocking { app.database.trackDao().insertAll(listOf(track(4, "Tide", path = "Music/Tide.mp3"))) }
        val copies = runBlocking { app.database.trackDao().getAll() }.filter { it.title == "Tide" }.sortedBy { it.id }
        waitFor("Harbour")
        for (copy in copies) {
            vm.removeFromLibrary(listOf(copy))
            compose.waitUntil(5_000) { runBlocking { app.database.trackDao().getLibrary() }.none { it.id == copy.id } }
            waitFor("Undo")
        }
        tap("Undo")
        compose.waitUntil(5_000) { runBlocking { app.database.trackDao().getLibrary() }.any { it.title == "Tide" } }
        assertEquals(4L, runBlocking { app.database.trackDao().getLibrary() }.single { it.title == "Tide" }.id)
    }

    @Test
    fun offersRemovedSongsWhenTheirFolderIsAdded() {
        val storage = FolderProvider(File(app.filesDir, "Earshot")).apply { register(app) }
        storage.type = "audio/mpeg"
        File(storage.folder, "Tide.mp3").writeBytes(ByteArray(1_000_001))
        runBlocking { app.library.removeTracks(listOf(1)) }
        vm.addFolder(FolderProvider.TREE)
        waitFor("No new songs in that folder. 1 you removed was left out")
        tap("Bring back")
        waitFor("Brought back 1 song")
        waitFor("Tide")
    }

    @Test
    fun leavesTheInfoScreenOfASongItRemoves() {
        waitFor("Tide")
        compose.onNodeWithContentDescription("Options for Tide").performClick()
        tap("Song info")
        waitFor(hasContentDescription("More options"))
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Remove from library").performScrollTo().performClick()
        waitFor("Harbour")
        compose.onNodeWithText("Tide").assertDoesNotExist()
    }

    @Test
    fun browsesGenres() {
        runBlocking { app.database.trackDao().setGenre(1, "Rock; Blues") }
        waitFor("Genres")
        compose.onNodeWithText("Genres").performScrollTo().performClick()
        waitFor("Blues")
        tap("Rock")
        waitFor("Tide")
        compose.onNodeWithText("Lune").assertDoesNotExist()
    }

    @Test
    fun findsASongByItsNote() {
        runBlocking { app.database.noteDao().save(Note(trackId = 3, positionMs = 65_000, text = "Capo on the second fret", createdAt = 1)) }
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("second")
        waitFor("1:05 Capo on the second fret")
        compose.onNodeWithText("Lune").assertExists()
        compose.onNodeWithText("Tide").assertDoesNotExist()
    }

    @Test
    fun shortensALongNoteToTheMatch() {
        val note = Note(trackId = 1, positionMs = null, text = "The verse is easy but take care over the bridge", createdAt = 1)
        assertEquals("…easy but take care over the bridge", listOf(note).snippet("bridge"))
        assertEquals(null, listOf(note).snippet("chorus"))
    }

    @Test
    fun looksBackOnTheYear() {
        val now = System.currentTimeMillis()
        runBlocking { app.database.listenDao().save(3, startedAt = now, heardMs = 7_200_000, counted = true) }
        tap("Settings")
        waitFor("Listening stats")
        tap("Listening stats")
        waitFor("Your year in music")
        tap("Your year in music")
        waitFor(hasText("1 song by 1 artist, on 1 day"))
        compose.onNodeWithText("Top songs").performScrollTo().assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // To read an image.
    fun choosesAndRemovesACover() {
        fun cover() = runBlocking { app.database.trackDao().get(3)!!.cover }
        waitFor("Lune")
        compose.onNodeWithContentDescription("Options for Lune").performClick()
        tap("Change cover")
        compose.waitUntil(5_000) { shadowOf(app).nextStartedActivity?.type == "image/*" }

        val image = File(app.cacheDir, "image.png").apply {
            outputStream().use { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        runBlocking { app.customCovers.set(3, Uri.fromFile(image)) }
        waitFor("Lune")
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Options for Lune").performClick()
        tap("Song info")
        waitFor(hasContentDescription("Change cover"))
        compose.onNodeWithContentDescription("Change cover").performClick()
        waitFor("Remove")
        tap("Remove")
        compose.waitUntil(5_000) { cover() == null }
        compose.onNodeWithText("Remove").assertDoesNotExist()
    }
}
