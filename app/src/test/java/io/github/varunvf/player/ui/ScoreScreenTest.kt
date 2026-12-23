package io.github.varunvf.player.ui

import android.content.ComponentName
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.playback.toMediaItem
import io.github.varunvf.player.score.BarMark
import io.github.varunvf.player.ui.theme.EarshotTheme
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Practises a song with a Guitar Pro file: 29 bars at 116 bpm, starting three seconds in. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w393dp-h851dp")
class ScoreScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private val song = track(1, "Harbour Steps", "Earshot", durationMs = 64_000)
    private lateinit var player: ExoPlayer
    private lateinit var scores: ScoreViewModel
    private var left = false

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun openScore() {
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val file = File(app.cacheDir, "Harbour Steps.gp")
        file.writeBytes(checkNotNull(javaClass.getResourceAsStream("/scores/Harbour Steps.gp")).use { it.readBytes() })
        runBlocking {
            app.database.trackDao().insertAll(listOf(song))
            app.scores.add(song, Uri.fromFile(file))
            app.scores.saveMarks(song.id, listOf(BarMark(0, 3000.0)))
        }
        player = ExoPlayer.Builder(app).build()
        player.setMediaItem(song.toMediaItem())
        app.practice.attach(player)
        app.practice.start()
        player.seekTo(6_000)
        app.livePlayer = player
        val vm = MainViewModel(app)
        // Nothing's connected to the service, so say what it would.
        val state = vm.player.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (state.get(vm.player) as MutableStateFlow<PlayerUiState>).value = PlayerUiState(mediaId = "1", title = song.title, durationMs = song.durationMs)
        scores = ScoreViewModel(app)
        compose.setContent { EarshotTheme { ScoreScreen(vm, { left = true }, scores) } }
        until { scores.layout != null }
    }

    @After
    fun release() {
        app.livePlayer = null
        app.practice.detach()
        player.release()
    }

    /** Drawing and playing scores happen on other threads. */
    private fun until(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue("Took too long", System.currentTimeMillis() < end)
            Thread.sleep(20)
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(100)
        }
    }

    private val loop get() = checkNotNull(app.practice.state.value).practice.let { it.loopStartMs to it.loopEndMs }
    private val playing get() = player.currentMediaItem?.localConfiguration?.uri

    @Test
    fun `swaps the recording for one part, and back when leaving`() {
        compose.onNodeWithContentDescription("Score").assertIsDisplayed()
        compose.onNodeWithText("Hear: the recording").performClick()
        compose.onNodeWithText("Just Guitar").performClick()
        until { scores.making == null && playing?.scheme == "file" }
        val part = File(checkNotNull(playing?.path))
        // As long as the score, from the start of the recording. A synthesizer lets the last note ring.
        val seconds = (part.length() - 44) / 2 / 44_100.0
        assertTrue("$seconds s", seconds in 62.5..70.0)
        assertEquals(6_000, player.currentPosition)
        compose.onNodeWithText("Hear: just Guitar").assertIsDisplayed()

        compose.onNodeWithContentDescription("Back").performClick()
        assertTrue(left)
        assertEquals(Uri.parse(song.uri), playing)
    }

    @Test
    fun `loops whole bars`() {
        // Bars are 2069 ms, so 6 seconds in is the second one.
        compose.onNodeWithText("Loop this bar").performClick()
        compose.onNodeWithText("1 bar").assertIsDisplayed()
        assertEquals(5_068L to 7_137L, loop)
        compose.onNodeWithContentDescription("Bars in the loop: more").performClick()
        compose.onNodeWithText("2 bars").assertIsDisplayed()
        assertEquals(5_068L to 9_206L, loop)
        compose.onNodeWithContentDescription("Stop looping").performClick()
        compose.onNodeWithText("Loop this bar").assertIsDisplayed()
    }
}
