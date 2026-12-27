package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.LyricLine
import io.github.varunvf.player.data.Lyrics
import io.github.varunvf.player.data.allowManyTagReads
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.playback.toMediaItem
import io.github.varunvf.player.ui.theme.EarshotTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Types the lyrics of a two-minute song, and times them. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w393dp-h851dp")
class LyricsScreensTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private val song = track(1, "Harbour Steps", "Earshot", durationMs = 120_000)
    private lateinit var player: ExoPlayer
    private var left = false

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() {
        allowManyTagReads()
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking { app.database.trackDao().insertAll(listOf(song)) }
        player = ExoPlayer.Builder(app).build()
        player.setMediaItem(song.toMediaItem())
        app.practice.attach(player)
        app.livePlayer = player
    }

    @After
    fun release() {
        app.livePlayer = null
        app.practice.detach()
        player.release()
    }

    private fun lyrics(vararg lines: Pair<Long?, String>) = Lyrics(lines.map { (time, text) -> LyricLine(time, text) })

    private fun saved(): Lyrics? = runBlocking { app.notes.savedLyrics(song.id).first() }

    private fun show(before: Lyrics?, screen: @Composable (MainViewModel) -> Unit) {
        if (before != null) runBlocking { app.notes.saveTypedLyrics(song.id, before) }
        val vm = MainViewModel(app)
        // Nothing's connected to the service, so say what it would.
        val state = vm.player.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (state.get(vm.player) as MutableStateFlow<PlayerUiState>).value = PlayerUiState(mediaId = "1", title = song.title, durationMs = song.durationMs)
        app.practice.start()
        // Time only passes for Robolectric once there's something on the screen.
        var ready by mutableStateOf(false)
        compose.setContent { EarshotTheme { if (ready && !left) screen(vm) } }
        until { app.practice.state.value != null }
        ready = true
    }

    private fun sync(before: Lyrics, tapAlong: Boolean = true) {
        show(before) { EditLyricsScreen(it, song.id, tapAlong) { left = true } }
        until { exists("This line starts now") }
    }

    private fun type(before: Lyrics?) {
        show(before) { TypeLyricsScreen(it, song.id) { left = true } }
        until { exists("Save") }
    }

    private fun exists(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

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

    private fun tapAt(ms: Long) {
        goTo(ms)
        compose.onNodeWithText("This line starts now").performClick()
        compose.waitForIdle()
    }

    private fun assertNext(line: String) = compose.onNode(hasStateDescription("Next to tap") and (hasText(line) or hasAnyDescendant(hasText(line)))).assertIsDisplayed()

    private val words = lyrics(null to "[Verse]", null to "One", null to "Two", null to "", null to "Three")

    @Test
    fun `times lines by tapping along`() {
        sync(words)
        assertNext("One")
        tapAt(10_000)
        assertNext("Two")
        tapAt(20_000)
        assertNext("Three")
        // Too soon. Going back and tapping again puts it right.
        compose.onNodeWithContentDescription("Back a line").performClick()
        compose.onNode(hasStateDescription("Picked") and hasAnyDescendant(hasText("Two")) or (hasStateDescription("Picked") and hasText("Two"))).assertIsDisplayed()
        tapAt(21_000)
        tapAt(30_000)
        compose.onNodeWithText("This line starts now").assertIsNotEnabled()
        val timed = lyrics(null to "[Verse]", 10_000L to "One", 21_000L to "Two", null to "", 30_000L to "Three")
        until { saved() == timed }
        compose.onNodeWithText("Undo").performClick()
        assertNext("Three")
        until { saved()?.lines?.last()?.timeMs == null }
        compose.onNodeWithText("Done").performClick()
        assertTrue(left)
    }

    @Test
    fun `nudges a line, but not past the ones around it`() {
        sync(lyrics(10_000L to "One", 10_150L to "Two", 30_000L to "Three"))
        compose.onNodeWithText("Tap a line to change its words or time, or to add or remove lines.").assertIsDisplayed()
        compose.onNodeWithText("Two").performClick()
        val earlier = compose.onNodeWithContentDescription("When this line starts: less")
        repeat(2) { earlier.performClick() }
        earlier.assertIsNotEnabled()
        until { saved()?.lines?.get(1)?.timeMs == 10_000L }
        repeat(3) { compose.onNodeWithContentDescription("When this line starts: more").performClick() }
        until { saved()?.lines?.get(1)?.timeMs == 10_300L }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("All lines 0.1 s earlier").performClick()
        until { saved() == lyrics(9_900L to "One", 10_200L to "Two", 29_900L to "Three") }
    }

    @Test
    fun `carries on from the first line without a time, and goes past ones that have one`() {
        sync(lyrics(10_000L to "One", null to "Two", 30_000L to "Three", null to "Four"))
        assertNext("Two")
        tapAt(20_000)
        assertNext("Three")
        goTo(31_000)
        assertNext("Three")
        goTo(32_500)
        assertNext("Four")
        goTo(60_000)
        assertNext("Four")
        tapAt(61_000)
        until { saved() == lyrics(10_000L to "One", 20_000L to "Two", 30_000L to "Three", 61_000L to "Four") }
    }

    @Test
    fun `catches up when the song has skipped past many lines`() {
        val timed = (2L..20L).map { it * 5_000 to "Line $it" }.toTypedArray<Pair<Long?, String>>()
        sync(lyrics(null to "One", *timed, null to "Last"))
        tapAt(5_000)
        assertNext("Line 2")
        goTo(110_000)
        compose.mainClock.advanceTimeBy(2_500)
        assertNext("Last")
    }

    @Test
    @Config(qualifiers = "w320dp-h851dp") // The box for typing words never settles on wider screens in Robolectric.
    fun `changes words, and adds and removes lines, without moving the others`() {
        sync(lyrics(10_000L to "One", 20_000L to "Too", 25_000L to "", 30_000L to "Three"), tapAlong = false)
        compose.onNodeWithText("This line starts now").assertIsNotEnabled()
        compose.onNodeWithText("Too").performClick()
        compose.onNodeWithText("Words").performClick()
        compose.onNodeWithText("It still starts at 0:20.0.").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("Two")
        compose.onNodeWithText("Save").performClick()
        until { saved() == lyrics(10_000L to "One", 20_000L to "Two", 25_000L to "", 30_000L to "Three") }

        compose.onNodeWithText("Add line").performClick()
        compose.onNodeWithText("Above this line").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("And a half")
        compose.onNodeWithText("Add").performClick()
        until { saved() == lyrics(10_000L to "One", null to "And a half", 20_000L to "Two", 25_000L to "", 30_000L to "Three") }
        compose.onNodeWithText("No time yet").assertIsDisplayed()
        // The song has to be between the lines around it.
        goTo(21_000)
        compose.onNodeWithText("This line starts now").assertIsNotEnabled()
        tapAt(15_000)
        until { saved()?.lines?.get(1)?.timeMs == 15_000L }

        // The gap can go too.
        compose.onNodeWithText("Gap").performClick()
        compose.onNodeWithText("Remove").performClick()
        until { saved() == lyrics(10_000L to "One", 15_000L to "And a half", 20_000L to "Two", 30_000L to "Three") }
        compose.onNodeWithText("Undo").performClick()
        until { saved()?.lines?.size == 5 }
    }

    @Test
    fun `clears times to do the rest again`() {
        sync(lyrics(10_000L to "One", 20_000L to "Two", 30_000L to "Three"), tapAlong = false)
        compose.onNodeWithText("Two").performClick()
        compose.onNodeWithContentDescription("Options for this line's time").performClick()
        compose.onNodeWithText("Clear times from here on").performClick()
        until { saved() == lyrics(10_000L to "One", null to "Two", null to "Three") }
        tapAt(40_000)
        assertNext("Three")
        tapAt(50_000)
        until { saved() == lyrics(10_000L to "One", 40_000L to "Two", 50_000L to "Three") }
    }

    @Test
    fun `says how many lines have no time, and lets the user leave them so`() {
        val some = lyrics(null to "[Verse]", 10_000L to "One", null to "Two", 30_000L to "Three", null to "Four")
        sync(some, tapAlong = false)
        compose.onNodeWithText("2 lines have no time yet", substring = true).assertIsDisplayed()
        // The line before stays lit until the next one with a time.
        goTo(25_000)
        compose.onNode(hasStateDescription("Being sung") and hasText("One")).assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        assertTrue(left)
        assertEquals(some, saved())
    }

    @Test
    fun `the player offers to time the lines that have no time`() {
        val some = lyrics(10_000L to "One", null to "Two", 30_000L to "Three")
        var timing = false
        show(some) { LyricsTools(it, song, SongLyrics(some, addedByUser = true), LyricsActions({}, {}, { timing = true })) }
        until { exists("Time 1 line") }
        compose.onNodeWithText("Time 1 line").performClick()
        assertTrue(timing)
    }

    @Test
    fun `shows long gaps, and goes to one that's tapped`() {
        val gaps = lyrics(10_000L to "One", 20_000L to "", 40_000L to "Two", 50_000L to "", 52_000L to "Three")
        var now = -1L
        compose.setContent { EarshotTheme { LyricLines(gaps, song.durationMs, playing = true, { 25_000 }) { now = it } } }
        val notes = compose.onAllNodes(hasContentDescription("Instrumental"))
        notes.assertCountEquals(2)
        notes[1].performClick()
        assertEquals(20_000, now)
        notes[0].performClick()
        assertEquals(0, now)
    }

    @Test
    fun `sets a time without the song`() {
        sync(lyrics(10_000L to "One", null to "Two", 12_000L to "Three"), tapAlong = false)
        compose.onNodeWithText("Two").performClick()
        goTo(60_000)
        compose.onNodeWithText("Set a time").performClick()
        until { saved()?.lines?.get(1)?.timeMs == 11_000L }
    }

    @Test
    fun `saves what's typed`() {
        type(null)
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("One\nTwo\n")
        compose.onNodeWithText("Save").performClick()
        until { saved() == lyrics(null to "One", null to "Two") }
        assertTrue(left)
    }

    @Test
    fun `says that new lyrics take the place of others, and asks before losing them`() {
        val before = lyrics(10_000L to "One")
        type(before)
        until { compose.onAllNodes(hasText("These take the place", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextReplacement("Another song")
        compose.onNodeWithContentDescription("Leave without saving").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(before, saved())
        compose.onNodeWithText("Save").performClick()
        until { saved() == lyrics(null to "Another song") }
    }

    @Test
    fun `leaves without asking if nothing was typed`() {
        type(null)
        compose.onNodeWithContentDescription("Leave without saving").performClick()
        compose.waitForIdle()
        assertTrue(left)
        assertNull(saved())
    }
}
