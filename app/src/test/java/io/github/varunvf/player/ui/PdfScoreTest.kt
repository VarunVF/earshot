package io.github.varunvf.player.ui

import android.content.ComponentName
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeLeft
import androidx.lifecycle.Lifecycle
import androidx.media3.common.ForwardingPlayer
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.allowManyTagReads
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.playback.toMediaItem
import io.github.varunvf.player.score.FakePdf
import io.github.varunvf.player.score.PageTurn
import io.github.varunvf.player.score.PageTurns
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

/** Practises a two-minute song with a PDF of four pages. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w393dp-h851dp")
class PdfScoreTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private val song = track(1, "Harbour Steps", "Earshot", durationMs = 120_000)
    private lateinit var player: ExoPlayer
    private lateinit var scores: ScoreViewModel

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() {
        allowManyTagReads()
        FakePdf.use()
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking {
            app.database.trackDao().insertAll(listOf(song))
            app.scores.add(song, listOf(Uri.fromFile(FakePdf.file(app, "Harbour Steps", pages = 4))))
        }
        player = ExoPlayer.Builder(app).build()
        player.setMediaItem(song.toMediaItem())
        app.practice.attach(player)
        app.practice.start()
        app.livePlayer = player
    }

    private fun open(turns: PageTurns = PageTurns()) {
        runBlocking { app.scores.saveTurns(song.id, turns) }
        val vm = MainViewModel(app)
        // Nothing's connected to the service, so say what it would.
        val state = vm.player.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (state.get(vm.player) as MutableStateFlow<PlayerUiState>).value = PlayerUiState(mediaId = "1", title = song.title, durationMs = song.durationMs)
        scores = ScoreViewModel(app)
        // Time only passes for Robolectric once there's something on the screen.
        var ready by mutableStateOf(false)
        compose.setContent { EarshotTheme { if (ready) ScoreScreen(vm, song.id, {}, scores) } }
        until { app.practice.state.value != null }
        ready = true
        until { scores.pages != null }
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

    private fun goTo(ms: Long) {
        player.seekTo(ms)
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
    }

    private fun assertPage(number: Int) {
        compose.waitForIdle()
        compose.onNodeWithText("$number of 4").assertIsDisplayed()
        compose.onNodeWithContentDescription("Page $number of the score").assertIsDisplayed()
    }

    private val set = PageTurns(listOf(PageTurn(0, 0), PageTurn(1, 30_000), PageTurn(0, 60_000), PageTurn(2, 90_000)))

    @Test
    fun `turns pages by hand until they're set`() {
        open()
        assertPage(1)
        goTo(50_000)
        assertPage(1)
        compose.onNodeWithContentDescription("Next page").performClick()
        assertPage(2)
        compose.onNodeWithContentDescription("Page 2 of the score").performTouchInput { swipeLeft() }
        assertPage(3)
        compose.onNodeWithContentDescription("Page 3 of the score").performTouchInput { click(Offset(5f, height / 2f)) }
        assertPage(2)
    }

    @Test
    fun `sets turns by tapping along`() {
        open()
        compose.onNodeWithText("Set page turns").performClick()
        goTo(30_000)
        compose.onNodeWithText("Page 2 starts now").performClick()
        assertPage(2)
        goTo(60_000)
        // A repeat: back to the first page.
        compose.onNodeWithText("Page 3 starts now").assertIsDisplayed()
        repeat(2) { compose.onNodeWithContentDescription("Page to turn to: less").performClick() }
        compose.onNodeWithText("Page 1 starts now").performClick()
        assertPage(1)
        goTo(75_000)
        compose.onNodeWithText("Page 2 starts now").performClick()
        compose.onNodeWithText("Page 2 starts at 1:15.0").assertIsDisplayed()
        compose.onNodeWithText("Undo").performClick()
        val taps = PageTurns(listOf(PageTurn(0, 0), PageTurn(1, 30_000), PageTurn(0, 60_000)))
        assertEquals(taps, scores.turns)
        until { runBlocking { app.database.scoreDao().get(song.id)?.marks } == taps.toString() }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp") // The box for typing a time never settles on wider screens in Robolectric.
    fun `sets turns by typing`() {
        open()
        compose.onNodeWithText("Set page turns").performClick()
        compose.onNodeWithText("Times").performClick()
        compose.onNodeWithText("Add a page turn").performClick()
        compose.onNodeWithText("Seconds").performTextReplacement("65.5")
        compose.onNodeWithText("Set").performClick()
        compose.onNodeWithText("1:05.5").assertIsDisplayed()
        assertEquals(PageTurns(listOf(PageTurn(0, 0), PageTurn(1, 65_500))), scores.turns)
        compose.onNodeWithContentDescription("Remove page 2 at 1:05.5").performClick()
        assertEquals(PageTurns(listOf(PageTurn(0, 0))), scores.turns)
    }

    @Test
    fun `follows the song as it jumps, a little early`() {
        open(set)
        assertPage(1)
        goTo(28_500)
        assertPage(1)
        goTo(29_100)
        assertPage(2)
        goTo(100_000)
        assertPage(3)
        goTo(59_500)
        assertPage(1)
        // At half speed, a second is only half as much of the song.
        app.practice.change { it.copy(speed = 50) }
        goTo(29_100)
        assertPage(1)
        goTo(29_600)
        assertPage(2)
    }

    @Test
    fun `looks at another page until the song turns`() {
        open(set)
        compose.onNodeWithContentDescription("Next page").performClick()
        compose.onNodeWithContentDescription("Next page").performClick()
        assertPage(3)
        goTo(10_000)
        assertPage(3)
        compose.onNodeWithText("Back to the song").performClick()
        assertPage(1)
        compose.onNodeWithContentDescription("Next page").performClick()
        compose.onNodeWithContentDescription("Next page").performClick()
        goTo(31_000)
        assertPage(2)
    }

    @Test
    fun `loops the page`() {
        open(set)
        goTo(40_000)
        compose.onNodeWithText("Loop this page").performClick()
        val practice = checkNotNull(app.practice.state.value).practice
        assertEquals(30_000L to 60_000L, practice.loopStartMs to practice.loopEndMs)
        goTo(59_500)
        assertPage(2)
        compose.onNodeWithText("Stop looping").performClick()
        goTo(59_600)
        assertPage(1)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun `shows two pages on a tablet, and keeps the one being played still`() {
        open(set)
        compose.onNodeWithContentDescription("Page 1 of the score, playing").assertIsDisplayed()
        compose.onNodeWithContentDescription("Page 2 of the score").assertIsDisplayed()
        val before = compose.onNodeWithContentDescription("Page 2 of the score").fetchSemanticsNode().boundsInRoot
        goTo(30_000)
        assertEquals(before, compose.onNodeWithContentDescription("Page 2 of the score, playing").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithContentDescription("Page 1 of the score").assertIsDisplayed()
        goTo(60_000)
        compose.onNodeWithContentDescription("Page 1 of the score, playing").assertIsDisplayed()
        compose.onNodeWithContentDescription("Page 3 of the score").assertIsDisplayed()
    }

    @Test
    fun `rests while the app is hidden`() {
        open()
        var asked = 0
        app.livePlayer = object : ForwardingPlayer(player) {
            override fun getCurrentPosition() = super.getCurrentPosition().also { asked++ }
        }
        until { asked > 20 }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.mainClock.advanceTimeBy(1_000)
        val before = asked
        compose.mainClock.advanceTimeBy(10_000)
        assertEquals("times asked while hidden", 0, asked - before)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        until { asked - before > 20 }
    }
}
