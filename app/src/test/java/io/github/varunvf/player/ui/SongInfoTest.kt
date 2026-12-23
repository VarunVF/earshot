package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.SongDetails
import io.github.varunvf.player.data.details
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

@RunWith(AndroidJUnit4::class)
class SongInfoTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun openInfo() {
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking { app.database.trackDao().insertAll(listOf(track(1, "gemini_01", album = "Music", trackNumber = 2003))) }
        val vm = MainViewModel(app)
        compose.setContent { EarshotTheme { SongInfoScreen(vm, 1, onBack = {}, onOpenPlayer = {}) } }
        waitFor(hasText("gemini_01"))
    }

    private fun waitFor(what: SemanticsMatcher) =
        compose.waitUntil(5_000) { compose.onAllNodes(what).fetchSemanticsNodes().isNotEmpty() }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))
    private fun edit() = compose.onNodeWithContentDescription("Edit details").performClick()
    private fun details() = runBlocking { app.database.trackDao().get(1)!!.details }

    @Test
    fun editsInPlaceAndGoesBackToTheFile() {
        edit()
        field("Title").performTextReplacement(" Tide ")
        field("Artist").performTextReplacement("Kavi")
        field("Track").performTextReplacement("7th")
        compose.onNodeWithText("Save").performClick()
        waitFor(hasText("Tide"))
        assertEquals(SongDetails("Tide", "Kavi", "Music", trackNumber = 2007), details())

        // An empty field goes back to what the file says.
        edit()
        field("Title").performTextClearance()
        compose.onNodeWithText("Save").performClick()
        waitFor(hasText("gemini_01"))
        assertEquals(SongDetails("gemini_01", "Kavi", "Music", trackNumber = 2007), details())

        edit()
        val goBack = hasText("Go back to the file's details")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(goBack)
        compose.onNode(goBack).performClick()
        compose.onNodeWithText("Save").performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToIndex(0)
        waitFor(hasText("Unknown artist"))
        assertEquals(SongDetails("gemini_01", album = "Music", trackNumber = 2003), details())
    }

    @Test
    fun asksBeforeDroppingChanges() {
        edit()
        compose.onNodeWithContentDescription("Stop editing").performClick()
        edit()
        field("Title").performTextReplacement("Tide")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Keep editing").performClick()
        compose.onNodeWithContentDescription("Stop editing").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.onNodeWithContentDescription("Edit details").assertExists()
        assertEquals("gemini_01", details().title)
    }
}
