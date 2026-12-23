package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.ui.theme.EarshotTheme
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Goes through the first run of the app. */
@RunWith(AndroidJUnit4::class)
class SetupFlowTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun openForTheFirstTime() {
        // Robolectric can't run the playback service, so these tests go without a player.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking { app.settings.setSetupDone(false) }
        val vm = MainViewModel(app)
        compose.setContent { EarshotTheme { EarshotRoot(vm) } }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test
    @Config(qualifiers = "w384dp-h800dp")
    fun showsWhatEarshotCanDoFirstAndAgainFromSettings() {
        waitFor("Welcome to Earshot")
        compose.onNodeWithText("Continue").performClick()
        waitFor("Scan your phone for music?")

        // Back goes a step back instead of leaving the app.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor("Welcome to Earshot")
        compose.onNodeWithText("Continue").performClick()
        waitFor("No, I'll add music myself")
        compose.onNodeWithText("No, I'll add music myself").performClick()

        waitFor("Settings")
        compose.onNodeWithText("Settings").performClick()
        waitFor("What Earshot can do")
        compose.onNodeWithText("What Earshot can do").performScrollTo().performClick()
        waitFor("Stage mode")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Practise a song")).fetchSemanticsNodes().isEmpty() }
    }
}
