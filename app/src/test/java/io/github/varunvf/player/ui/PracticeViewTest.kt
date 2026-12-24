package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.allowManyTagReads
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.playback.toMediaItem
import io.github.varunvf.player.ui.theme.EarshotTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Goes in and out of the practice tools, which are what turns practice mode on and off. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h900dp")
class PracticeViewTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private val songs = listOf(track(1, "Tide", "Kavi", durationMs = 100_000), track(2, "Lune", "Mira", durationMs = 100_000))
    private lateinit var player: ExoPlayer
    private lateinit var shown: MutableStateFlow<PlayerUiState>

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()
    private val restoring by lazy { StateRestorationTester(compose) }

    @Before
    fun openApp() {
        allowManyTagReads()
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking {
            app.settings.setSetupDone(true)
            app.database.trackDao().insertAll(songs)
        }
        player = ExoPlayer.Builder(app).build()
        player.setMediaItems(songs.map { it.toMediaItem() })
        player.seekTo(30_000)
        app.practice.attach(player)
        app.livePlayer = player
        val vm = MainViewModel(app)
        // Nothing's connected to the service, so say what it would.
        @Suppress("UNCHECKED_CAST")
        shown = vm.player.javaClass.getDeclaredField("_state").apply { isAccessible = true }.get(vm.player) as MutableStateFlow<PlayerUiState>
        show(0)
        restoring.setContent { EarshotTheme { EarshotRoot(vm) } }
        openPractice()
    }

    @After
    fun release() {
        app.livePlayer = null
        app.practice.detach()
        player.release()
    }

    private fun show(index: Int) {
        shown.value = PlayerUiState(mediaId = songs[index].id.toString(), title = songs[index].title, durationMs = 100_000)
    }

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(5_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    /** From the list of songs. */
    private fun openPractice() {
        waitFor(hasContentDescription("Options for Tide"))
        compose.onNodeWithContentDescription("Options for Tide").performClick()
        compose.onNodeWithText("Practice").performClick()
        waitForPractice(1)
    }

    private fun waitForPractice(songId: Long) = compose.waitUntil(5_000) {
        compose.waitForIdle() // Lets the app's own work on the main thread run.
        app.practice.state.value?.practice?.trackId == songId
    }

    private fun loopAndSlowDown() = compose.runOnIdle {
        app.practice.change { it.copy(speed = 70).withParts(listOf(50_000L..60_000L)) }
    }

    private fun assertOff() = compose.runOnIdle {
        assertNull(app.practice.state.value)
        assertEquals(1f, player.playbackParameters.speed)
        assertEquals(30_000L, player.currentPosition)
    }

    @Test
    fun isOnOnlyWhileItsToolsAreOpen() {
        loopAndSlowDown()
        compose.onNodeWithContentDescription("Show the cover").performClick()
        assertOff()

        // It's all there again, and the song hasn't moved or started.
        compose.onNodeWithText("Practice").performClick()
        waitForPractice(1)
        compose.runOnIdle {
            assertEquals(70 to 50_000L, app.practice.state.value!!.practice.let { it.speed to it.loopStartMs })
            assertEquals(30_000L to false, player.currentPosition to player.playWhenReady)
        }

        // Back closes the tools first, and the arrow closes the player with them.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertOff()
        compose.onNodeWithText("Practice").performClick()
        waitForPractice(1)
        compose.onNodeWithContentDescription("Back").performClick()
        assertOff()
    }

    @Test
    fun staysOnUnderTheTunerAndWhenThePhoneTurns() {
        loopAndSlowDown()
        val before = app.practice.state.value!!.practice
        compose.onNodeWithText("Tune").performClick()
        waitFor(hasText("Tuner"))
        compose.runOnIdle { assertEquals(before, app.practice.state.value?.practice) }
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor(hasText("Looping your part"))

        restoring.emulateSavedInstanceStateRestore()
        waitFor(hasText("Looping your part"))
        assertEquals(before, app.practice.state.value?.practice)
    }

    @Test
    fun followsTheSongThatsPlaying() {
        loopAndSlowDown()
        compose.runOnIdle {
            player.seekTo(1, 0)
            show(1)
        }
        waitForPractice(2)
        compose.runOnIdle { assertEquals(100, app.practice.state.value!!.speed) }
        compose.onNodeWithText("Repeating the whole song").assertExists()
    }
}
