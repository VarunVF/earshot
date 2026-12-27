package io.github.varunvf.player.ui

import android.content.ComponentName
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.allowManyTagReads
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.playback.toMediaItem
import io.github.varunvf.player.score.CHORD_TAB
import io.github.varunvf.player.ui.theme.EarshotTheme
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The score's screen for one that has no recording. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w393dp-h851dp")
class LoneScoreScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private lateinit var player: ExoPlayer
    private lateinit var vm: MainViewModel
    private lateinit var scores: ScoreViewModel
    private lateinit var score: Track
    private var left = false
    private var recordingFor: Long? = null

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun file(name: String): Uri = File(app.cacheDir, name).let {
        it.writeBytes(checkNotNull(javaClass.getResourceAsStream("/scores/$name")).use { from -> from.readBytes() })
        Uri.fromFile(it)
    }

    private fun open(name: String) {
        allowManyTagReads()
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        score = runBlocking { app.loneScores.add(file(name)).track }
        player = ExoPlayer.Builder(app).setMediaSourceFactory(app.scoreSounds.sources(app)).build()
        player.setMediaItem(score.toMediaItem())
        app.practice.attach(player)
        app.livePlayer = player
        vm = MainViewModel(app)
        // Nothing's connected to the service, so say what it would.
        val state = vm.player.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (state.get(vm.player) as MutableStateFlow<PlayerUiState>).value = PlayerUiState(mediaId = "${score.id}", title = score.title, durationMs = score.durationMs)
        scores = ScoreViewModel(app)
        compose.setContent { EarshotTheme { ScoreScreen(vm, score.id, { left = true }, scores, onAddRecording = { recordingFor = it.id }) } }
        until { scores.layout != null && app.practice.state.value != null }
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

    private val playing get() = player.currentMediaItem?.localConfiguration?.uri

    @Test
    fun `hears every instrument, or some, and then goes back to all`() {
        open("Harbour Steps.gp")
        assertEquals(score.uri, playing.toString())
        // The beat comes from the score itself.
        assertEquals(scores.sheet!!.bpm.toInt(), app.practice.state.value?.practice?.bpm)
        compose.onNodeWithText("Hear: all instruments").performClick()
        compose.onNodeWithText("The recording").assertDoesNotExist()
        compose.onNodeWithText("Drums").performClick()
        compose.onNodeWithText("Hear: all but Drums").assertExists()
        until { scores.making == null && playing?.scheme == "file" }
        compose.onNodeWithText("Drums").performClick()
        until { playing?.scheme == "score" }
        compose.onNodeWithText("Hear: all instruments").assertExists()
    }

    /** The song that gets the score is one, once its recording has been added. */
    @Test
    fun `another song starts with its own sound`() {
        open("Harbour Steps.gp")
        scores.toggleHearing(0)
        assertEquals(setOf(1, 2), scores.hearing)
        val other = runBlocking { app.loneScores.add(file("Paper Boats.musicxml")).track }
        compose.runOnIdle { scores.open(other) }
        assertEquals(null to null, scores.hearing to scores.making)
    }

    @Test
    fun `drops a loop that starts after a shorter tab's end`() {
        open("Harbour Steps.txt")
        app.practice.change { it.copy(loopStartMs = scores.sheet!!.lengthMs - 1_000) }
        scores.add(CHORD_TAB)
        until { !scores.adding && scores.sheet!!.bars.size == 1 && app.practice.state.value?.practice?.loopStartMs == null }
    }

    @Test
    fun `says what it can do without a recording`() {
        open("Harbour Steps.txt")
        // One instrument is all there is to hear.
        compose.onNodeWithText("Hear: all instruments").assertDoesNotExist()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Line up with the song").assertDoesNotExist()
        compose.onNodeWithText("Use pictures").assertDoesNotExist()
        compose.onNodeWithText("Edit this tab").assertIsDisplayed()
        compose.onNodeWithText("Add its recording").performClick()
        assertEquals(score.id, recordingFor)
    }

    @Test
    fun `plays a tab as it is once it's been changed`() {
        open("Harbour Steps.txt")
        val before = playing
        val bars = scores.sheet!!.bars.size
        app.practice.change { it.withParts(listOf(scores.timing!!.songRange(bars - 2..bars - 1))) }
        scores.add(CHORD_TAB)
        until { playing != before }
        assertEquals("score", playing?.scheme)
        assertNotEquals(score.durationMs, runBlocking { app.database.trackDao().get(score.id) }?.durationMs)
        assertEquals("the looped bars have gone", null, app.practice.state.value?.practice?.loopEndMs)
        // Pictures have no notes to play.
        val picture = File(app.cacheDir, "a.pdf").apply { writeText("%PDF-1.4") }
        scores.add(listOf(Uri.fromFile(picture)), inOrder = true)
        compose.waitForIdle()
        until { !scores.adding }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("need a song", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, scores.sheet!!.bars.size)
    }
}
