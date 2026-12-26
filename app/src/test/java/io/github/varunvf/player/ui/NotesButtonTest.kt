package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.ui.theme.EarshotTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** The button beside the song's title that adds the first note, then counts them. */
@RunWith(AndroidJUnit4::class)
class NotesButtonTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var opened = 0

    private fun show(vararg notes: Note) {
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val song = track(1, "Tide")
        runBlocking {
            app.database.trackDao().insertAll(listOf(song))
            notes.forEach { app.notes.save(it) }
        }
        val vm = MainViewModel(app)
        compose.setContent {
            EarshotTheme {
                val all by remember { vm.notesFor(1) }.collectAsStateWithLifecycle(null)
                NotesButton(vm, song, all?.size, position = { 26_000L }, onOpen = { opened++ })
                NoteEditor(vm)
            }
        }
    }

    @Test
    fun theFirstNoteIsWrittenStraightAwayThenCounted() {
        show()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Add note")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Add note").performClick()
        compose.onNodeWithText("At 0:26").assertIsSelected()
        assertEquals(0, opened)
        compose.onNode(hasSetTextAction()).performTextInput("Bass comes in")
        compose.onNodeWithText("Save").performClick()

        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("1 note")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Add note").assertDoesNotExist()
        compose.onNodeWithContentDescription("1 note").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun countsNotesAboutTheWholeSongToo() {
        show(
            Note(trackId = 1, positionMs = 50_500, text = "Bridge", createdAt = 0),
            Note(trackId = 1, positionMs = null, text = "Capo on the second fret", createdAt = 0),
        )
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("2 notes")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("2 notes").performClick()
        assertEquals(1, opened)
    }
}
