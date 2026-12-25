package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.chords.ChordShape
import io.github.varunvf.player.chords.ChordSheet
import io.github.varunvf.player.chords.ChordText
import io.github.varunvf.player.data.LyricLine
import io.github.varunvf.player.data.Lyrics
import io.github.varunvf.player.data.SavedChords
import io.github.varunvf.player.data.SongTuning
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Adds a chord sheet to a two-minute song, times it and plays along. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w393dp-h851dp")
class ChordsScreensTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private val song = track(1, "Harbour Steps", "Earshot", durationMs = 120_000)
    private lateinit var player: ExoPlayer
    private var left = false

    /** The usual way to get one gives every test the first test's app. */
    private val chords by lazy { ChordsViewModel(app) }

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

    private fun sheet(text: String, vararg times: Long?) =
        ChordText.read(text).sheet.let { sheet -> ChordSheet(sheet.lines.mapIndexed { i, line -> line.copy(timeMs = times.getOrNull(i)) }) }

    private fun saved(): SavedChords? = runBlocking { app.database.chordsDao().get(song.id) }

    private fun savedText() = saved()?.let { ChordText.write(ChordSheet.read(it.sheet)!!) }

    private fun show(before: ChordSheet?, screen: @Composable (MainViewModel) -> Unit) {
        if (before != null) runBlocking { app.database.chordsDao().save(SavedChords(song.id, before.write())) }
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

    private fun play(before: ChordSheet?) = show(before) { ChordsScreen(it, song.id, ChordsActions({}, {}, {}), { left = true }, chords) }

    private fun enter(before: ChordSheet?, start: ChordsStart) = show(before) { EnterChordsScreen(it, song.id, start, { left = true }, chords) }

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

    private fun assertCard(label: String, chord: String) = compose.onNode(hasText(label) and hasText(chord)).assertIsDisplayed()

    private val timed = sheet("G    D\nFold the sail\nEm\nRow\nEm  C\nHome again", 10_000, 20_000, 30_000)

    @Test
    fun `shows the chord to play and the next two`() {
        play(timed)
        until { exists("Now") }
        assertCard("Next", "G")
        goTo(10_100)
        assertCard("Now", "G")
        assertCard("Next", "D")
        assertCard("Then", "Em")
        goTo(20_000)
        // The next line has the same chord again, so that isn't something to get ready for.
        assertCard("Now", "Em")
        assertCard("Next", "C")
        assertCard("Then", "–")
    }

    @Test
    fun `hides the shapes, but still says what's next`() {
        play(timed)
        val g = hasContentDescription("Strings from the lowest: fret 3, fret 2, open, open, open, fret 3")
        until { compose.onAllNodes(g, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Hide shapes").performClick()
        until { exists("Show shapes") }
        assertTrue(compose.onAllNodes(g, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertCard("Next", "G")
        assertEquals(true, saved()?.hidesShapes)
    }

    @Test
    fun `remembers a shape for the song`() {
        play(timed)
        val open = "Strings from the lowest: fret 3, fret 2, open, open, open, fret 3"
        val barre = "Strings from the lowest: fret 3, fret 5, fret 5, fret 4, fret 3, fret 3"
        until { compose.onAllNodes(hasContentDescription(open), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Next") and hasText("G")).performClick()
        compose.onNodeWithText("Shapes for G").assertIsDisplayed()
        compose.onNode(hasContentDescription(barre) and hasAnyAncestor(isDialog()), useUnmergedTree = true).performClick()
        until { saved()?.pickedShapes == mapOf("G" to ChordShape(listOf(3, 5, 5, 4, 3, 3))) }
        until { compose.onAllNodes(hasContentDescription(barre), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        // It isn't the same chord in another tuning.
        runBlocking { app.database.tuningDao().save(SongTuning(song.id, "38 45 50 55 59 64")) }
        until { compose.onAllNodes(hasContentDescription(barre), useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Drop D").assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // Words are as wide as on a phone, so that there's somewhere to drag to.
    fun `pastes a sheet and moves a chord by dragging it`() {
        enter(null, ChordsStart.New)
        until { exists("Next") }
        compose.onNodeWithText("Next").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("G        D\nFold the sail\nEm\nRow home\ne|--0--0--0--|")
        compose.onNodeWithText("Next").performClick()
        compose.onNodeWithText("1 line of tab left out", substring = true).assertIsDisplayed()
        val from = compose.onNodeWithText("D").fetchSemanticsNode().boundsInRoot
        val to = compose.onNodeWithText("Fold ").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("D").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset((to.left - from.left) / 10, 0f)) }
            up()
        }
        compose.waitForIdle()
        // To another line, too.
        val em = compose.onNodeWithText("Em").fetchSemanticsNode().boundsInRoot
        val sail = compose.onNodeWithText("sail ").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("Em").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset((sail.left - em.left) / 10, (sail.top - em.height / 2 - em.center.y) / 10)) }
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithText("Save").performClick()
        until { saved() != null }
        assertEquals("G D      Em\nFold the sail\nRow home", savedText())
        assertTrue(left)
    }

    @Test
    @Config(qualifiers = "w320dp-h851dp") // A box for typing never settles on wider screens in Robolectric.
    fun `changes, adds and removes chords without losing times`() {
        enter(timed, ChordsStart.Move)
        until { exists("Save") }
        compose.onNodeWithText("D").performClick()
        compose.onNodeWithText("Move to the word after").performClick()
        compose.onNodeWithText("C").performClick()
        compose.onNodeWithText("Remove this chord").performClick()
        compose.onNodeWithText("again ").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("H7")
        compose.onNodeWithText("Add").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("Bbmaj7")
        compose.onNodeWithText("Add").performClick()
        compose.onNodeWithText("Save").performClick()
        until { savedText() == "G        D\nFold the sail\nEm\nRow\nEm   Bbmaj7\nHome again" }
        assertEquals(listOf<Long?>(10_000, 20_000, 30_000), ChordSheet.read(saved()!!.sheet)!!.lines.map { it.timeMs })
    }

    @Test
    fun `asks before losing changes`() {
        enter(timed, ChordsStart.Text)
        until { exists("Next") }
        compose.onNode(hasSetTextAction()).performTextReplacement("Am\nSomething else")
        compose.onNodeWithContentDescription("Leave without saving").performClick()
        compose.onNodeWithText("Leave").performClick()
        compose.waitForIdle()
        assertTrue(left)
        assertEquals("G    D\nFold the sail", savedText()?.lines()?.take(2)?.joinToString("\n"))
    }

    @Test
    fun `new chords follow the song if its lyrics do`() {
        runBlocking { app.notes.saveTypedLyrics(song.id, Lyrics(listOf(LyricLine(5_000, "Fold the sail!"), LyricLine(9_000, "Row")))) }
        enter(null, ChordsStart.New)
        until { exists("Next") }
        compose.onNode(hasSetTextAction()).performTextReplacement("[G]Fold the [D]sail\n[Em]Row\n[C]Home")
        compose.onNodeWithText("Next").performClick()
        compose.onNodeWithText("Save").performClick()
        until { saved() != null }
        assertEquals(listOf(5_000L, 9_000L, null), ChordSheet.read(saved()!!.sheet)!!.lines.map { it.timeMs })
    }

    @Test
    fun `times lines by tapping along, and nudges a chord`() {
        play(sheet("[Verse]\nG    D\nFold the sail\nEm\nRow"))
        until { exists("Sync with song") }
        compose.onNodeWithText("Sync with song").performClick()
        until { exists("This line starts now") }
        for (at in listOf(10_000L, 20_000L)) {
            goTo(at)
            compose.onNodeWithText("This line starts now").performClick()
            compose.waitForIdle()
        }
        fun lines() = ChordSheet.read(saved()!!.sheet)!!.lines
        until { lines().map { it.timeMs } == listOf(null, 10_000L, 20_000L) }
        compose.onNodeWithText("Fold ").performClick()
        compose.onNodeWithText("Chord times are estimated", substring = true).assertIsDisplayed()
        compose.onNodeWithText("D  0:13.8").performClick()
        compose.onNodeWithContentDescription("When D comes: more").performClick()
        until { lines()[1].chords[1].afterMs == 3_946L }
        compose.onNodeWithText("Estimate it").performClick()
        until { lines()[1].chords[1].afterMs == null }
        compose.onNodeWithText("Done").performClick()
        until { exists("Now") }
    }

    @Test
    fun `says how to start, and removes a sheet`() {
        play(null)
        until { exists("Paste a chord sheet") }
        runBlocking { app.database.chordsDao().save(SavedChords(song.id, timed.write())) }
        until { exists("Now") }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Remove this chord sheet").performClick()
        compose.onNodeWithText("Remove").performClick()
        until { exists("Paste a chord sheet") }
        assertNull(saved())
    }
}
