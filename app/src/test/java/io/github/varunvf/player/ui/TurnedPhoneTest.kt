package io.github.varunvf.player.ui

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.Section
import io.github.varunvf.player.data.allowManyTagReads
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.ui.theme.EarshotTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

/**
 * Turning the phone opens each screen again, and mustn't undo what the user has chosen on it.
 *
 * The screen is small, because dialogs with a text field never settle on a bigger one.
 */
@RunWith(AndroidJUnit4::class)
class TurnedPhoneTest {
    private val app = ApplicationProvider.getApplicationContext<EarshotApp>()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val files = TemporaryFolder()

    private var open by mutableStateOf(true)
    private lateinit var vm: MainViewModel

    @Before
    fun prepare() {
        allowManyTagReads()
        shadowOf(app).grantPermissions(AudioPermission.name)
        ShadowContentResolver.registerProviderInternal("media", TwoSongs())
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        vm = MainViewModel(app)
    }

    private fun show(screen: @Composable () -> Unit) = compose.setContent {
        val kept = rememberSaveableStateHolder()
        EarshotTheme { if (open) kept.SaveableStateProvider("screen", screen) }
    }

    /** Closes the screen and opens it again with what it saved, as Android does. */
    private fun turn() {
        open = false
        compose.waitForIdle()
        open = true
        // Screens here are only drawn, and start their work, once something looks at them.
        compose.waitForIdle()
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntil(done: () -> Boolean) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }

    @Test
    fun `new songs that were unticked stay unticked`() {
        show { ReviewScreen(vm, {}, {}, {}) }
        waitFor("Add 2 songs")
        compose.onNodeWithText("Song 1").performClick()
        waitFor("Add 1 song")
        turn()
        waitFor("Add 1 song")
    }

    @Test
    fun `folders that were turned off stay off`() {
        show { FolderPickerScreen(vm, {}, {}) }
        waitFor("Import 2 songs")
        compose.onNodeWithText("Music").performClick()
        waitFor("Import 0 songs")
        turn()
        waitFor("Import 0 songs")
    }

    @Test
    fun `a new song that was left out stays out if the phone is turned while the others are added`() {
        show { ReviewScreen(vm, {}, {}, {}) }
        waitFor("Add 2 songs")
        compose.onNodeWithText("Song 1").performClick()
        waitFor("Add 1 song")
        compose.onNodeWithText("Add 1 song").performClick()
        waitUntil { vm.review == null }
        turn()
        waitFor("1 file you left out before")
        compose.onNodeWithText("Add 1 song").assertDoesNotExist()
    }

    @Test
    fun `a folder that was turned on stays on if the phone is turned while it's imported`() {
        runBlocking { app.library.importFolders(emptySet(), setOf("Music"), skipShortClips = true) }
        show { FolderPickerScreen(vm, {}, {}) }
        waitFor("Use these folders, 0 songs")
        compose.onNodeWithText("Music").performClick()
        waitFor("Use these folders, 2 songs")
        compose.onNodeWithText("Use these folders, 2 songs").performClick()
        waitUntil { !vm.importing && runBlocking { app.database.trackDao().countScanned() } == 2 }
        turn()
        waitUntil { vm.folders?.single()?.included == true }
        waitFor("Use these folders, 2 songs")
    }

    @Test
    fun `the name of a new playlist stays`() {
        val song = track(1, "Tide")
        runBlocking {
            app.database.trackDao().insertAll(listOf(song))
            app.playlists.create("Gigs")
        }
        show { AddToPlaylistDialog(vm) }
        compose.runOnIdle { vm.addingToPlaylist = listOf(song) }
        waitFor("New playlist")
        compose.onNodeWithText("New playlist").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Encores")
        turn()
        compose.onNode(hasSetTextAction() and hasText("Encores")).assertExists()

        // It starts from the list of playlists the next time.
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { vm.addingToPlaylist = listOf(song) }
        waitFor("Gigs")
    }

    @Test
    fun `a playlist is exported even if its screen has just opened`() {
        val file = files.newFile()
        val id = runBlocking {
            app.database.trackDao().insertAll(listOf(track(1, "Tide")))
            app.playlists.create("Gigs", listOf(1))
        }
        vm.exportPlaylist(id, Uri.fromFile(file))
        waitUntil { vm.message != null }
        assertEquals("Saved Gigs", vm.message)
        assertTrue(file.readText().contains("Tide"))
    }

    @Test
    fun `the new name of a section stays`() {
        val song = track(1, "Tide", durationMs = 100_000)
        runBlocking {
            app.database.trackDao().insertAll(listOf(song))
            app.database.practiceDao().saveSection(Section(0, 1, "Verse", 10_000, 20_000))
        }
        val player = ExoPlayer.Builder(app).build()
        player.setMediaItem(MediaItem.Builder().setMediaId("1").setUri("asset:///none").build())
        app.practice.attach(player)
        app.livePlayer = player
        show { PracticePane(vm, song) { 0 } }
        waitFor("Verse")
        compose.onNodeWithContentDescription("Options for Verse").performScrollTo().performClick()
        compose.onNodeWithText("Rename").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Bridge")
        turn()
        compose.onNodeWithText("Save").performClick()
        waitFor("Bridge")
        app.livePlayer = null
        app.practice.detach()
        player.release()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a song of unknown length can have sections`() {
        val song = track(1, "Tide", durationMs = 0)
        runBlocking {
            app.database.trackDao().insertAll(listOf(song))
            app.database.practiceDao().saveSection(Section(0, 1, "Verse", 10_000, 20_000))
        }
        val player = ExoPlayer.Builder(app).build()
        player.setMediaItem(MediaItem.Builder().setMediaId("1").setUri("asset:///none").build())
        app.practice.attach(player)
        app.livePlayer = player
        show { PracticePane(vm, song) { 0 } }
        waitFor("Verse")
        // The song's shape only works out where the names go when it's drawn, which tests don't do by themselves.
        compose.runOnUiThread {
            val window = compose.activity.window.decorView
            window.draw(Canvas(Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)))
        }
        app.livePlayer = null
        app.practice.detach()
        player.release()
    }
}
