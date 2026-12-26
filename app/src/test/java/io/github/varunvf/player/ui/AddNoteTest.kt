package io.github.varunvf.player.ui

import android.content.ComponentName
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
import org.robolectric.shadows.ShadowDialog

/** Adding a note while its song plays. */
@RunWith(AndroidJUnit4::class)
class AddNoteTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var shown by mutableStateOf(track(1, "Tide"))
    private lateinit var vm: MainViewModel
    private val turned = StateRestorationTester(compose)

    @Before
    fun openNotes() {
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking { app.database.trackDao().insertAll(listOf(shown, track(2, "Lune"))) }
        vm = MainViewModel(app)
        turned.setContent {
            EarshotTheme {
                AddNote(vm, shown, position = { 26_000L })
                NoteEditor(vm)
            }
        }
    }

    private fun save(text: String): Note {
        compose.onNode(hasSetTextAction()).performTextInput(text)
        compose.onNodeWithText("Save").performClick()
        var saved = emptyList<Note>()
        compose.waitUntil(5_000) {
            saved = runBlocking { app.database.noteDao().getAll() }
            saved.isNotEmpty()
        }
        return saved.single()
    }

    @Test
    fun startsAtTheTimeShown() {
        compose.onNodeWithText("Add a note at 0:26").performClick()
        compose.onNodeWithText("At 0:26").assertIsSelected()
        assertEquals(26_000L, save("Bass comes in").positionMs)
    }

    @Test
    fun canBeAboutTheWholeSongInstead() {
        compose.onNodeWithText("Add a note at 0:26").performClick()
        compose.onNodeWithText("Whole song").performClick()
        compose.onNodeWithText("Whole song").assertIsSelected()
        assertEquals(null, save("Capo on the second fret").positionMs)
    }

    @Test
    fun keepsWhatIsBeingWrittenWhenTheNextSongStarts() {
        compose.onNodeWithText("Add a note at 0:26").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Bass comes in")
        shown = track(2, "Lune")
        compose.waitForIdle()
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { runBlocking { app.database.noteDao().getAll() }.isNotEmpty() }
        val note = runBlocking { app.database.noteDao().getAll() }.single()
        assertEquals(Triple(1L, 26_000L, "Bass comes in"), Triple(note.trackId, note.positionMs, note.text))
    }

    @Test
    fun keepsAChangeToANoteWhenThePhoneIsTurned() {
        val note = Note(trackId = 1, positionMs = null, text = "Capo 2", createdAt = 1)
        runBlocking { app.database.noteDao().save(note) }
        vm.openingNote = runBlocking { app.database.noteDao().getAll() }.single()
        compose.onNode(hasSetTextAction()).performTextReplacement("Capo 3")
        turned.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { runBlocking { app.database.noteDao().getAll() }.single().text == "Capo 3" }
    }

    @Test
    fun keepsANewNoteWhenThePhoneIsTurned() {
        compose.onNodeWithText("Add a note at 0:26").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Bass comes in")
        turned.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("At 0:26").assertIsSelected()
        compose.onNodeWithText("Bass comes in").assertExists()
        val note = save("")
        assertEquals(Triple(1L, 26_000L, "Bass comes in"), Triple(note.trackId, note.positionMs, note.text))
    }

    @Test
    fun anotherNoteDoesNotReplaceTheOneBeingWritten() {
        val dao = app.database.noteDao()
        runBlocking { for (text in listOf("Capo 2", "Slow down")) dao.save(Note(trackId = 1, positionMs = null, text = text, createdAt = 1)) }
        val (first, second) = runBlocking { dao.getAll() }
        vm.openingNote = first
        compose.onNode(hasSetTextAction()).performTextReplacement("Capo 3")
        vm.openingNote = second
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { runBlocking { dao.getAll() } != listOf(first, second) }
        assertEquals(listOf("Capo 3", "Slow down"), runBlocking { dao.getAll() }.map { it.text })
    }

    @Test
    fun aTapBesideKeepsAChangeToWhatTheNoteIsAbout() {
        compose.onNodeWithText("Add a note at 0:26").performClick()
        compose.onNodeWithText("Whole song").performClick()
        tapOutside()
        compose.onNodeWithText("Whole song").assertIsSelected()
    }

    @Test
    fun onlyATapBesideAnUnchangedNoteClosesIt() {
        compose.onNodeWithText("Add a note at 0:26").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Bass comes in")
        tapOutside()
        compose.onNodeWithText("Bass comes in").assertExists()

        compose.onNode(hasSetTextAction()).performTextReplacement("")
        tapOutside()
        compose.onNodeWithText("Save").assertDoesNotExist()
    }

    private fun tapOutside() {
        compose.waitForIdle()
        compose.runOnUiThread {
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(0, 0, action, -50f, -50f, 0)
                ShadowDialog.getLatestDialog().onTouchEvent(event)
                event.recycle()
            }
        }
        compose.waitForIdle()
    }
}
