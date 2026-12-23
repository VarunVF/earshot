package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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

/** Adding a note while its song plays. */
@RunWith(AndroidJUnit4::class)
class AddNoteTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun openNotes() {
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val song = track(1, "Tide")
        runBlocking { app.database.trackDao().insertAll(listOf(song)) }
        val vm = MainViewModel(app)
        compose.setContent { EarshotTheme { AddNote(vm, song, position = { 26_000L }) } }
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
}
