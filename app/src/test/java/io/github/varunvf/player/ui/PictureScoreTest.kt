package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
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
import io.github.varunvf.player.score.FakePictures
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

/** Practises a two-minute song with screenshots of a tab, a line in each. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w393dp-h851dp")
class PictureScoreTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private val song = track(1, "Harbour Steps", "Earshot", durationMs = 120_000)
    private lateinit var player: ExoPlayer
    private lateinit var scores: ScoreViewModel

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() {
        allowManyTagReads()
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking {
            app.database.trackDao().insertAll(listOf(song))
            app.scores.add(song, List(COUNT) { FakePictures.file(app, "line $it", 1000, 400) })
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

    private fun page(number: Int, playing: Boolean = false) = compose.onNodeWithContentDescription("Page $number of the score" + if (playing) ", playing" else "")

    private fun top(number: Int, playing: Boolean = false) = page(number, playing).fetchSemanticsNode().boundsInRoot.top

    private val set = PageTurns(List(COUNT) { PageTurn(it, it * 15_000L) })

    @Test
    fun `shows several lines at once, and moves only when it has to`() {
        open(set)
        page(1, playing = true).assertIsDisplayed()
        page(3).assertIsDisplayed()
        val first = top(1, playing = true)
        val second = top(2)
        goTo(16_000)
        assertEquals(second, top(2, playing = true))
        goTo(90_000)
        settle()
        // The seventh of eight, and the last.
        page(7, playing = true).assertIsDisplayed()
        page(8).assertIsDisplayed()
        goTo(1_000)
        settle()
        assertEquals(first, top(1, playing = true))
    }

    @Test
    fun `tapping a line goes there in the song`() {
        open(PageTurns(listOf(PageTurn(0, 0), PageTurn(1, 15_000))))
        // Nothing's connected to the player here, so the song stays where it is.
        page(2).performClick()
        compose.onNodeWithText("1 of 8").assertIsDisplayed()
        // The third has no time yet, so it's only looked at.
        page(3).performClick()
        compose.onNodeWithText("3 of 8").assertIsDisplayed()
        compose.onNodeWithText("Back to the song").performClick()
        compose.onNodeWithText("1 of 8").assertIsDisplayed()
    }

    @Test
    fun `sets turns by tapping along`() {
        open()
        compose.onNodeWithText("Set page turns").performClick()
        goTo(20_000)
        compose.onNodeWithText("Page 2 starts now").performClick()
        page(2, playing = true).assertIsDisplayed()
        assertEquals(PageTurns(listOf(PageTurn(0, 0), PageTurn(1, 20_000))), scores.turns)
        // Looking at another line doesn't move the song.
        page(3).performClick()
        assertEquals(20_000L, player.currentPosition)
    }

    @Test
    fun `moves through the song while setting turns`() {
        open()
        compose.onNodeWithText("Set page turns").performClick()
        for (control in listOf("Go to the start", "Back 5 seconds", "Position in the song", "Forward 5 seconds")) compose.onNodeWithContentDescription(control).assertIsDisplayed()
        goTo(20_000)
        compose.onNodeWithText("0:20").assertIsDisplayed()
    }

    @Test
    fun `changes the order and takes pictures out, and turns stay with theirs`() {
        open(set)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Pictures").performClick()
        compose.onNodeWithContentDescription("Remove page 1").performClick()
        val move = compose.onNode(hasContentDescription("Page 2") and hasAnySibling(hasContentDescription("Drag to reorder"))).onParent()
        val up = move.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "Move up" }
        compose.runOnUiThread { up.action() }
        compose.onNodeWithText("Done").performClick()
        until { scores.pages?.sizes?.size == COUNT - 1 }
        val expected = PageTurns(listOf(PageTurn(1, 15_000), PageTurn(0, 30_000)) + (3 until COUNT).map { PageTurn(it - 1, it * 15_000L) })
        assertEquals(expected, scores.turns)
        assertEquals(expected.toString(), runBlocking { app.database.scoreDao().get(song.id)?.marks })
    }

    @Test
    fun `adds more after the others, and removing all leaves no score`() {
        open(set)
        scores.changePictures(List(COUNT) { it }, listOf(FakePictures.file(app, "more", 1000, 300)))
        until { scores.pages?.sizes?.size == COUNT + 1 }
        assertEquals(set, scores.turns)
        scores.changePictures(emptyList())
        until { scores.pages == null && !scores.adding }
        compose.onNodeWithText("Choose pictures").assertIsDisplayed()
        assertEquals(null, runBlocking { app.database.scoreDao().get(song.id) })
    }

    private fun settle() {
        repeat(20) { compose.mainClock.advanceTimeBy(100) }
        compose.waitForIdle()
    }

    private companion object {
        const val COUNT = 8
    }
}
