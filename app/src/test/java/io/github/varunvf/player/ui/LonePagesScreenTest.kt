package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.playback.toMediaItem
import io.github.varunvf.player.score.Clicks
import io.github.varunvf.player.score.FakePictures
import io.github.varunvf.player.ui.theme.EarshotTheme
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

/** Pictures that have no song, with a metronome in its place. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w393dp-h851dp")
class LonePagesScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private lateinit var player: ExoPlayer
    private lateinit var vm: MainViewModel
    private lateinit var scores: ScoreViewModel
    private lateinit var score: Track
    private var recordingFor: Long? = null

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun open() {
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        score = runBlocking { app.loneScores.add(List(4) { FakePictures.file(app, "line $it", 1000, 250) }, "Rooftop study").track }
        player = ExoPlayer.Builder(app).setMediaSourceFactory(app.scoreSounds.sources(app)).build()
        player.setMediaItem(score.toMediaItem())
        app.practice.attach(player)
        app.livePlayer = player
        vm = MainViewModel(app)
        // Nothing's connected to the service, so say what it would.
        val state = vm.player.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (state.get(vm.player) as MutableStateFlow<PlayerUiState>).value = PlayerUiState(mediaId = "${score.id}", title = score.title, durationMs = score.durationMs)
        vm.settingClicksOf = score.id
        scores = ScoreViewModel(app)
        compose.setContent { EarshotTheme { ScoreScreen(vm, score.id, {}, scores, onAddRecording = { recordingFor = it.id }) } }
        until { scores.clicks != null && app.practice.state.value != null }
    }

    @After
    fun release() {
        app.livePlayer = null
        app.practice.detach()
        player.release()
    }

    private fun until(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue("Took too long", System.currentTimeMillis() < end)
            Thread.sleep(20)
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(100)
        }
    }

    private fun find(text: String) = compose.onNode(hasScrollToNodeAction() and hasAnyAncestor(isDialog())).performScrollToNode(hasText(text))

    @Test
    fun `asks for the tempo and bars, then plays a metronome with them`() {
        assertEquals(Clicks(100, 4, List(4) { 4 }), scores.clicks)
        val first = player.currentMediaItem?.localConfiguration?.uri
        compose.onNodeWithContentDescription("Tempo: more").performClick()
        compose.onNodeWithContentDescription("Beats in a bar: less").performClick()
        compose.onNodeWithContentDescription("Bars on each picture: less").performClick()
        compose.onNodeWithText("Done").performClick()
        assertEquals(Clicks(101, 3, List(4) { 3 }), scores.clicks)
        until { player.currentMediaItem?.localConfiguration?.uri != first }
        compose.onNodeWithText("3 bars each").assertIsDisplayed()
        compose.onNodeWithContentDescription("Speed, 101 bpm").assertExists()
        compose.onNodeWithContentDescription("3 beats in a bar").assertExists()
        // The count-in goes by it too.
        assertEquals(101, app.practice.state.value?.practice?.bpm)
        val saved = runBlocking { app.database.scoreDao().get(score.id)!! to app.database.trackDao().get(score.id)!! }
        assertEquals("101 3 3,3,3,3", saved.first.clicks)
        assertEquals(scores.clicks!!.lengthMs, saved.second.durationMs)
    }

    @Test
    fun `some pictures can have more bars`() {
        find("Some have more bars than others")
        compose.onNodeWithText("Some have more bars than others").performClick()
        find("Bars on picture 2")
        compose.onNodeWithContentDescription("Bars on picture 2: more").performClick()
        compose.onNodeWithText("Done").performClick()
        assertEquals(listOf(4, 5, 4, 4), scores.clicks?.bars)
        compose.onNodeWithText("About 4 bars each").assertIsDisplayed()
    }

    @Test
    fun `a looped picture stays looped at another tempo`() {
        compose.onNodeWithText("Cancel").performClick()
        val picture = scores.turns.turns[1].songMs
        player.seekTo(picture + 600)
        compose.onNodeWithText("Loop picture").performClick()
        assertEquals(9_600L to 19_200L, app.practice.state.value?.practice?.run { loopStartMs to loopEndMs })
        compose.runOnIdle { scores.changeClicks(scores.clicks!!.copy(bpm = 50)) }
        until { app.practice.state.value?.practice?.loopEndMs == 38_400L }
        assertEquals(19_200L, app.practice.state.value?.practice?.loopStartMs)
        until { player.currentPosition == 20_400L }
    }

    @Test
    fun `taps set the tempo`() {
        compose.onNodeWithText("Cancel").performClick()
        app.practice.change { it.copy(speed = 70) }
        repeat(3) {
            android.os.SystemClock.setCurrentTimeMillis(android.os.SystemClock.uptimeMillis() + 500)
            compose.onNode(hasText("Tap tempo") or hasText("bpm", substring = true) and !androidx.compose.ui.test.hasContentDescription("Speed", substring = true)).performClick()
        }
        until { scores.clicks?.bpm != 100 }
        assertEquals(100, app.practice.state.value?.practice?.speed)
    }

    @Test
    fun `can get a recording, and keeps at least one picture`() {
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Page turns").assertDoesNotExist()
        compose.onNodeWithText("Pictures").performClick()
        for (i in 4 downTo 1) compose.onNodeWithContentDescription("Remove page $i").performClick()
        compose.onNodeWithText("Done").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Add its recording").performClick()
        assertEquals(score.id, recordingFor)
    }
}
