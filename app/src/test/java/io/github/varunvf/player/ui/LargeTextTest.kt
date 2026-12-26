package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.chords.ChordLine
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.ui.theme.EarshotTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Screens on a small phone with Android's biggest text, or on its side. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h640dp", fontScale = 2f)
class LargeTextTest {
    private val app = ApplicationProvider.getApplicationContext<EarshotApp>()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(screen: @Composable (MainViewModel) -> Unit) {
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val vm = MainViewModel(app)
        compose.setContent { EarshotTheme { screen(vm) } }
    }

    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun assertCanGivePermission() {
        show { PermissionDenied(AudioPermissionState(denied = true) {}) }
        for (button in listOf("Ask again", "Open app settings")) {
            compose.onNodeWithText(button).performScrollTo().assertHeightIsAtLeast(40.dp)
        }
    }

    @Test
    fun `permission can still be given`() = assertCanGivePermission()

    @Test
    @Config(qualifiers = "w640dp-h360dp-land", fontScale = 1.3f)
    fun `permission can still be given with the phone on its side`() = assertCanGivePermission()

    @Test
    fun `shuffle stays in one piece`() {
        runBlocking { app.database.trackDao().insertAll(listOf(track(1, "Tide", favourite = true))) }
        show { FavouritesScreen(it) {} }
        waitFor("Shuffle")
        assertEquals(1, laidOut("Shuffle").lineCount)
    }

    private fun assertShowsTimeLeft() {
        show { StageControls(it, PlayerUiState(durationMs = 3_825_000), position = 0, next = null) }
        val time = laidOut("-1:03:45")
        assertEquals(1, time.lineCount)
        assertFalse(time.hasVisualOverflow)
    }

    @Test
    fun `the time left on stage fits`() = assertShowsTimeLeft()

    // Half of a small phone on its side, beside the lyrics.
    @Test
    @Config(qualifiers = "w280dp-h360dp", fontScale = 1f)
    fun `the time left on stage fits beside lyrics`() = assertShowsTimeLeft()

    private fun laidOut(text: String): TextLayoutResult {
        val found = ArrayList<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(found)
        return found.single()
    }

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun `everything but Arabic words goes from left to right on a phone set to Arabic`() {
        var direction: LayoutDirection? = null
        show {
            direction = LocalLayoutDirection.current
            Text("مرحبا!")
        }
        compose.waitForIdle()
        assertEquals(LayoutDirection.Ltr, direction)
        assertEquals(ResolvedTextDirection.Rtl, laidOut("مرحبا!").getParagraphDirection(0))
    }

    @Test
    fun `the words of a song go the way its language does`() {
        show {
            Column {
                ChordWords(ChordLine(null, "Fold sail"), 18, Color.Black) {}
                ChordWords(ChordLine(null, "مرحبا يا"), 18, Color.Black) {}
            }
        }
        fun left(word: String) = compose.onNodeWithText("$word ").fetchSemanticsNode().positionInRoot.x
        assertTrue(left("Fold") < left("sail"))
        assertTrue(left("مرحبا") > left("يا"))
    }
}
