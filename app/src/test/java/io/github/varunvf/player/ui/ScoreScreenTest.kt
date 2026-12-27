package io.github.varunvf.player.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.Section
import io.github.varunvf.player.data.SongTuning
import io.github.varunvf.player.data.allowManyTagReads
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.PlayerConnection
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.playback.toMediaItem
import io.github.varunvf.player.score.BarMark
import io.github.varunvf.player.ui.theme.EarshotTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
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
    private lateinit var vm: MainViewModel
    private lateinit var scores: ScoreViewModel
    private lateinit var connection: PlayerConnection
    private var left = false
    private var timesLeft = 0
    private var tuning: Long? = null
    private var opened by mutableIntStateOf(0)
    private var textSize by mutableFloatStateOf(1f)

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun openScore() {
        allowManyTagReads()
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val file = File(app.cacheDir, "Harbour Steps.gp")
        file.writeBytes(checkNotNull(javaClass.getResourceAsStream("/scores/Harbour Steps.gp")).use { it.readBytes() })
        runBlocking {
            app.database.trackDao().insertAll(listOf(song))
            app.scores.add(song, listOf(Uri.fromFile(file)))
            app.scores.saveMarks(song.id, listOf(BarMark(0, 3000.0)))
        }
        player = ExoPlayer.Builder(app).build()
        player.setMediaItem(song.toMediaItem())
        app.practice.attach(player)
        app.practice.start()
        player.seekTo(6_000)
        app.livePlayer = player
        vm = MainViewModel(app)
        connection = vm.player
        // Nothing's connected to the service, so say what it would.
        val state = vm.player.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (state.get(vm.player) as MutableStateFlow<PlayerUiState>).value = PlayerUiState(mediaId = "1", title = song.title, durationMs = song.durationMs)
        scores = ScoreViewModel(app)
        compose.setContent { EarshotTheme { WithTextSize(textSize) { key(opened) { if (opened > 0) ScoreScreen(vm, song.id, { left = true; timesLeft++ }, scores) { tuning = it.id } } } } }
        until { app.practice.state.value != null }
        opened++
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

    @Composable
    private fun WithTextSize(size: Float, content: @Composable () -> Unit) =
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, size), content)

    private val loop get() = checkNotNull(app.practice.state.value).practice.let { it.loopStartMs to it.loopEndMs }
    private val playing get() = player.currentMediaItem?.localConfiguration?.uri

    @Test
    fun `swaps the recording for one part, and back when leaving`() {
        compose.onNodeWithContentDescription("Score").assertIsDisplayed()
        compose.onNodeWithText("Hear: the recording").performClick()
        compose.onNode(hasText("Guitar") and hasAnyAncestor(isPopup())).performClick()
        until { scores.making == null && playing?.scheme == "file" }
        val part = File(checkNotNull(playing?.path))
        // As long as the score, from the start of the recording. A synthesizer lets the last note ring.
        val seconds = (part.length() - 44) / 2 / 44_100.0
        assertTrue("$seconds s", seconds in 62.5..70.0)
        assertEquals(6_000, player.currentPosition)
        compose.onNodeWithText("Hear: just Guitar").assertExists()
        // The menu is still open, for picking more.
        compose.onNodeWithText("Bass").performClick()
        compose.onNodeWithText("Hear: all but Drums").assertExists()
        until { scores.making == null && playing?.scheme == "file" && playing?.path != part.path }
        compose.onNodeWithText("All instruments").performClick()
        compose.onNodeWithText("Hear: all instruments").assertExists()
        compose.onNode(hasText("Guitar") and hasAnyAncestor(isPopup())).performClick()
        compose.onNodeWithText("Hear: all but Guitar").assertExists()

        compose.onNodeWithContentDescription("Back").performClick()
        assertTrue(left)
        assertEquals(Uri.parse(song.uri), playing)
    }

    @Test
    fun `practises only while it's open`() {
        app.practice.stop()
        until { left }
        opened++
        until { app.practice.state.value != null }
        compose.onNodeWithText("Loop this bar").performClick()
        compose.onNodeWithText("1 bar").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(null, app.practice.state.value)
        // The loop is there again next time.
        opened++
        until { app.practice.state.value != null }
        assertEquals(5_068L to 7_137L, loop)
    }

    @Test
    fun `stays in practice mode if it was on before`() {
        compose.onNodeWithContentDescription("Back").performClick()
        assertTrue(left && app.practice.state.value != null)
    }

    private fun assertButtonsFit(rows: Int) {
        val buttons = listOf("Play", "Speed, 100%", "Bars in the loop: less", "Bars in the loop: more", "Stop looping")
            .map { compose.onNodeWithContentDescription(it).assertWidthIsAtLeast(40.dp).fetchSemanticsNode().boundsInRoot }
        assertEquals(rows, buttons.map { it.center.y.roundToInt() }.distinct().size)
        assertEquals("$buttons", buttons, buttons.sortedWith(compareBy({ it.center.y }, { it.left })))
        for ((left, right) in buttons.zipWithNext()) assertTrue("$left $right", left.right <= right.left || left.bottom <= right.top)
        assertTrue("$buttons", buttons.last().right <= compose.onRoot().fetchSemanticsNode().size.width)
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun `keeps its buttons in one row on a phone`() {
        app.practice.change { it.withParts(listOf(3_000L..3_000L + 2069 * 12)).copy(speed = 100) }
        compose.onNodeWithContentDescription("Looping 12 bars").assertTextEquals("12 bars")
        assertButtonsFit(rows = 1)
        textSize = 1.15f
        assertButtonsFit(rows = 1)
        textSize = 2f
        compose.onNodeWithContentDescription("Looping 12 bars").assertTextEquals("12 bars")
        assertButtonsFit(rows = 2)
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
        // It has to keep its size beside everything else.
        compose.onNodeWithContentDescription("Stop looping").assertWidthIsAtLeast(40.dp).performClick()
        compose.onNodeWithText("Loop this bar").assertIsDisplayed()
    }

    /** The middle of a bar, while the top of the score is in view. */
    private fun middleOf(bar: Int) = checkNotNull(scores.layout?.boxes?.get(bar)).run { Offset(((left + right) / 2).toFloat(), ((top + bottom) / 2).toFloat()) }

    private fun goToTop() {
        player.seekTo(0)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    /** When some bars start and end in the song. They're 2069 ms long, from three seconds in. */
    private fun bars(from: Int, to: Int) = checkNotNull(scores.timing).songRange(from..to).let { it.first to it.last }

    @Test
    fun `loops the bars that are held and dragged across`() {
        goToTop()
        val score = compose.onNodeWithContentDescription("Score")
        score.performTouchInput {
            down(middleOf(1))
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(middleOf(2))
        }
        // Not until the finger is lifted.
        assertEquals(null to null, loop)
        score.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(bars(1, 2), loop)
        assertEquals("From the start of the loop", bars(1, 2).first, player.currentPosition)

        // Backwards works too, and a hold by itself is one bar.
        goToTop()
        score.performTouchInput {
            down(middleOf(2))
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(middleOf(1))
            moveTo(middleOf(0))
            up()
        }
        compose.waitForIdle()
        assertEquals(bars(0, 2), loop)
        goToTop()
        score.performTouchInput { longClick(middleOf(1)) }
        compose.waitForIdle()
        assertEquals(bars(1, 1), loop)
    }

    @Test
    fun `still goes to a bar that's tapped, and scrolls`() {
        // The song has no sound here, so the player would say that it can't be moved through.
        val seekable = object : ForwardingPlayer(player) {
            override fun getAvailableCommands() = Player.Commands.Builder().addAllCommands().build()
            override fun isCommandAvailable(command: Int) = true
        }
        val session = MediaSession.Builder(app, seekable).build()
        val connecting = MediaController.Builder(app, session.token).buildAsync()
        until { shadowOf(Looper.getMainLooper()).idle(); connecting.isDone }
        connection.javaClass.getDeclaredField("controller").apply { isAccessible = true }.set(connection, connecting.get())
        goToTop()
        val score = compose.onNodeWithContentDescription("Score")
        score.performTouchInput { click(middleOf(2)) }
        until { shadowOf(Looper.getMainLooper()).idle(); player.currentPosition > 0 }
        assertEquals(bars(2, 2).first, player.currentPosition)
        score.performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertEquals(bars(2, 2).first, player.currentPosition)
        assertEquals(null to null, loop)
        connecting.get().release()
        session.release()
    }

    @Test
    fun `loops a section when its name is tapped`() {
        runBlocking { app.database.practiceDao().saveSection(Section(0, song.id, "Tricky bit", bars(2, 4).first, bars(2, 4).second)) }
        until { compose.onAllNodesWithContentDescription("Loop Tricky bit").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Loop Tricky bit").performClick()
        compose.waitForIdle()
        assertEquals(bars(2, 4), loop)
        assertEquals(bars(2, 4).first, player.currentPosition)
        compose.onNodeWithContentDescription("Stop looping Tricky bit").performClick()
        compose.waitForIdle()
        assertEquals(null to null, loop)
    }

    @Test
    fun `keeps the same bars looped when the score is lined up again`() {
        compose.onNodeWithText("Loop this bar").performClick()
        compose.runOnUiThread { scores.shift(200.0) }
        compose.waitForIdle()
        assertEquals(5_268L to 7_337L, loop)
        compose.onNodeWithText("1 bar").assertIsDisplayed()
    }

    /** Typing one is in [NumberEntryTest]. */
    @Test
    fun `picks or nudges the speed`() {
        val speed = { app.practice.state.value?.practice?.speed }
        compose.onNodeWithContentDescription("Speed, 100%").performClick()
        compose.onNodeWithText("70%").performClick()
        assertEquals(70, speed())
        compose.onNodeWithText("80%").assertDoesNotExist()
        compose.onNodeWithContentDescription("Speed, 70%").performClick()
        compose.onNodeWithContentDescription("Speed: more").performClick()
        assertEquals(75, speed())
    }

    @Test
    fun `opens the tuner for the song`() {
        compose.onNodeWithContentDescription("Tuner").performClick()
        assertEquals(song.id, tuning)
    }

    @Test
    fun `pastes a tab, then corrects it`() {
        val tab = listOf("e", "B", "G", "D", "A", "E").joinToString("\n") { "$it|----------------|" + if (it == "E") "0---0---3---2---|" else "----------------|" }
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", tab))
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Paste a tab").performClick()
        until { compose.onAllNodesWithText("0---0---3---2---", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Add").performClick()
        until { scores.sheet?.bars?.size == 2 }
        runBlocking { app.scores.saveMarks(song.id, listOf(BarMark(0, 1500.0))) }

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Edit this tab").performClick()
        compose.onNodeWithContentDescription("Tab").performTextReplacement(tab.replace("0---0---3---2---", "0---0---3---5---"))
        compose.onNodeWithText("Save").performClick()
        until { scores.text?.contains("3---5") == true }
        // It's still lined up as it was.
        assertEquals(listOf(BarMark(0, 1500.0)), scores.timing?.marks)
    }

    @Test
    fun `correcting a very long tab doesn't cut its end off`() {
        val tab = listOf("e", "B", "G", "D", "A", "E").joinToString("\n") { "$it|----------------|0---0---3---2---|" } + "\n" + "Slowly\n".repeat(15_000) + "The end"
        scores.add(tab)
        until { scores.text == tab }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Edit this tab").performClick()
        compose.onNodeWithContentDescription("Tab").performTextReplacement(tab.replaceFirst("2---", "5---"))
        compose.onNodeWithText("Save").performClick()
        until { scores.text?.contains("5---") == true }
        assertEquals(tab.replaceFirst("2---", "5---"), scores.text)
    }

    @Test
    fun `says when a tab is too long to paste`() {
        val tab = listOf("e", "B", "G", "D", "A", "E").joinToString("\n") { "$it|----------------|0---0---3---2---|" }
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", tab + "\nSlowly".repeat(15_000)))
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Paste a tab").performClick()
        until { compose.onAllNodesWithText("That's too long", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Add").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Tab").performTextReplacement(tab)
        compose.onAllNodesWithText("That's too long", substring = true).assertCountEquals(0)
        compose.onNodeWithText("Add").assertIsEnabled()
    }

    @Test
    fun `says which lines of a tab were left out`() {
        val good = listOf("e", "B", "G", "D", "A", "E").joinToString("\n") { "$it|----------------|" + if (it == "E") "0---0---3---2---|" else "----------------|" }
        val typo = good.replace("D|---", "D|-l-")
        // From a file, it says so above the score.
        val file = File(app.cacheDir, "tab.txt").apply { writeText("$good\n\n$typo") }
        scores.add(listOf(Uri.fromFile(file)), inOrder = false)
        until { scores.skipped.isNotEmpty() }
        compose.onNodeWithText("Left out lines 8 to 13. Check line 11", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Fix").performClick()
        // While typing, it doesn't stop the rest from being saved, unless there's nothing else.
        compose.onNodeWithText("Save").assertIsEnabled()
        compose.onNodeWithContentDescription("Tab").performTextReplacement(typo)
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Left out lines 1 to 6. Check line 4", substring = true).assertExists()
        compose.onNodeWithContentDescription("Tab").performTextReplacement("Dear diary")
        compose.onNodeWithText("There's no tab here yet", substring = true).assertExists()
        compose.onNodeWithContentDescription("Tab").performTextReplacement("$good\n\n$good")
        // Only the one behind is left.
        compose.onAllNodesWithText("Left out", substring = true).assertCountEquals(1)
        compose.onNodeWithText("Save").performClick()
        until { scores.sheet?.bars?.size == 4 }
        assertEquals(emptyList<Any>(), scores.skipped)
    }

    @Test
    fun `says when a tab isn't in the song's tuning, and can change either`() {
        val tab = listOf("e", "B", "G", "D", "A", "D").joinToString("\n") { "$it|0---0---3---2---|" }
        fun lowest() = scores.sheet?.notes?.minOf { it.key ?: 99 }
        fun keep(tuning: SongTuning) = runBlocking { app.database.tuningDao().save(tuning) }
        scores.add(tab)
        until { lowest() == 38 }
        compose.onNodeWithText("Song uses", substring = true).assertDoesNotExist()
        keep(SongTuning(song.id, "40 45 50 55 59 64", capo = 2))
        // It hears about the capo, but plays what the letters say.
        until { lowest() == 40 }
        until { compose.onAllNodesWithText("Song uses Standard. This tab is in Drop D.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Use Standard").performClick()
        until { lowest() == 42 }
        compose.onNodeWithText("Song uses", substring = true).assertDoesNotExist()
        // Still so after its words change.
        scores.add("Intro\n$tab")
        until { scores.text?.startsWith("Intro") == true }
        assertEquals(42, lowest())
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Use the tab's Drop D").performClick()
        until { lowest() == 40 }
        until { compose.onAllNodesWithText("Save Drop D").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Save Drop D").performClick()
        until { runBlocking { app.database.tuningDao().get(song.id) } == SongTuning(song.id, "38 45 50 55 59 64", capo = 2) }
        until { compose.onAllNodesWithText("Save Drop D").fetchSemanticsNodes().isEmpty() }
        assertEquals(40, lowest())
    }

    @Test
    fun `a full phone's message doesn't cover the score's own`() {
        scores.message = "Lined up with the song"
        vm.message = "Couldn't save that"
        fun bounds(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        until { listOf(scores.message, vm.message).all { compose.onAllNodesWithText(checkNotNull(it)).fetchSemanticsNodes().isNotEmpty() } }
        assertTrue(!bounds("Lined up with the song").overlaps(bounds("Couldn't save that")))
    }

    @Test
    fun `rests while the app is hidden`() {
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

    @Test
    fun `shows a score that came with a backup since`() {
        val saved = runBlocking { app.database.scoreDao().getAll().single() }
        scores.remove()
        until { scores.sheet == null && runBlocking { app.database.scoreDao().getAll().isEmpty() } }
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(File(app.cacheDir, "Harbour Steps.gp").readBytes()) } }.toByteArray()
        // Together, as when a backup is restored, or the removal may still be clearing out files that no song uses.
        runBlocking {
            app.scores.change {
                app.database.scoreDao().save(saved)
                app.scores.unpack(packed)
            }
        }
        opened++
        until { scores.sheet != null }
    }

    @Test
    fun `adds what was picked before the score was open again`() {
        val again = ScoreViewModel(app)
        again.add("e|--0--1--3--|\nB|-----------|\nG|-----------|\nD|-----------|\nA|-----------|\nE|-----------|")
        again.open(song)
        until { again.text != null }
    }

    @Test
    fun `what was picked for one song never goes to another`() {
        val other = track(2, "Other")
        runBlocking { app.database.trackDao().insertAll(listOf(other)) }
        val again = ScoreViewModel(app)
        again.add("e|--0--1--3--|\nB|-----------|\nG|-----------|\nD|-----------|\nA|-----------|\nE|-----------|")
        compose.runOnUiThread {
            again.open(song)
            again.open(other)
        }
        until { again.opened }
        repeat(20) { until { !again.adding } }
        assertEquals(null, again.text)
        assertEquals(null, runBlocking { app.scores.open(other) })
    }

    @Test
    fun `going back while practice mode is starting only goes back once`() {
        compose.runOnUiThread { app.practice.close() }
        until { left }
        timesLeft = 0
        compose.mainClock.autoAdvance = false
        opened++
        val starting = app.practice.javaClass.getDeclaredField("starting").apply { isAccessible = true }
        compose.runOnUiThread {
            // All in one go, so that it can't have finished starting.
            var frames = 0
            while ((starting.get(app.practice) as? Job)?.isActive != true && frames++ < 20) compose.mainClock.advanceTimeByFrame()
            assertTrue((starting.get(app.practice) as Job).isActive)
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        assertEquals(1, timesLeft)
        compose.mainClock.autoAdvance = true
        repeat(20) {
            Thread.sleep(20)
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(100)
        }
        assertEquals(1, timesLeft)
    }

    @Test
    fun `the same file again keeps its bars where they are`() {
        val marks = listOf(BarMark(0, 4000.0))
        runBlocking {
            app.scores.saveMarks(song.id, marks)
            app.scores.add(song, listOf(Uri.fromFile(File(app.cacheDir, "Harbour Steps.gp"))))
            assertEquals(marks, app.scores.open(song)?.saved?.marks?.let(BarMark::read))
        }
    }
}
