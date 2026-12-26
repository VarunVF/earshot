package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.ui.theme.EarshotTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** The notes of the song that's playing. */
@RunWith(AndroidJUnit4::class)
class NotesListTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var position by mutableLongStateOf(0L)
    private val seeks = mutableListOf<Long>()

    @Before
    fun openNotes() {
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val song = track(1, "Tide")
        runBlocking {
            app.database.trackDao().insertAll(listOf(song))
            app.notes.save(Note(trackId = 1, positionMs = null, text = "Capo on the second fret", createdAt = 0))
            app.notes.save(Note(trackId = 1, positionMs = 5_000, text = "Intro", createdAt = 0))
            app.notes.save(Note(trackId = 1, positionMs = 17_000, text = "Line\n".repeat(9) + "Last line", createdAt = 0))
        }
        val vm = MainViewModel(app)
        compose.setContent {
            EarshotTheme {
                Column {
                    AddNoteButton(vm, song, position = { position })
                    NotesList(vm, song, position = { position }, onSeek = { seeks += it })
                }
                NoteEditor(vm)
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Intro")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun tappingATimeGoesThere() {
        compose.onNodeWithText("0:05").performClick()
        assertEquals(listOf(5_000L), seeks)
    }

    @Test
    fun marksTheNoteTheSongHasReached() {
        val marked = hasStateDescription("Playing now")
        compose.onNode(marked).assertDoesNotExist()
        position = 6_000
        compose.onNode(marked and hasText("Intro")).assertExists()
        position = 60_000
        compose.onNode(marked and hasText("0:17")).assertExists()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // Lays text out for real, so that long notes are cut short.
    fun longNotesOpenAndCloseWithoutSeeking() {
        compose.onNodeWithText("Read more").performClick()
        compose.onNodeWithText("Show less").performClick()
        compose.onNodeWithText("Read more").assertExists()
        assertEquals(emptyList<Long>(), seeks)
    }

    @Test
    fun theButtonAddsANoteAtThisMoment() {
        position = 26_000
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Add note at 0:26")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Add note at 0:26").performClick()
        compose.onNodeWithText("At 0:26").assertIsSelected()
    }

    @Test
    fun aNoteCanBeChangedFromItsMenu() {
        // The second note is the intro. General notes come first.
        compose.onAllNodesWithContentDescription("Options for this note")[1].performClick()
        compose.onNodeWithText("Edit").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Guitar only")
        compose.onNodeWithText("Save").performClick()
        val intro = { runBlocking { app.database.noteDao().getAll() }.single { it.positionMs == 5_000L } }
        compose.waitUntil(5_000) { intro().text == "Guitar only" }
        assertEquals(3, runBlocking { app.database.noteDao().getAll() }.size)
    }
}
