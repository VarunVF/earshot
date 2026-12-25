package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
import io.github.varunvf.player.data.LyricLine
import io.github.varunvf.player.data.Lyrics
import io.github.varunvf.player.data.Section
import io.github.varunvf.player.data.SongTuning
import io.github.varunvf.player.data.allowManyTagReads
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.playback.PracticeState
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

    /** Whether restoring the screen is after Android closed the whole app, which ends practice mode too. */
    private var appCloses = false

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
        restoring.setContent {
            DisposableEffect(Unit) { onDispose { if (appCloses) app.practice.close() } }
            EarshotTheme { EarshotRoot(vm) }
        }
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

    private fun pressBack() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun tapArrow() {
        compose.onNodeWithContentDescription("Back").performClick()
    }

    private fun openScore() {
        compose.onNodeWithText("Score").performClick()
        waitFor(hasText("Choose pictures"))
        waitForPractice(1)
    }

    /** The player says so at its top, whether it shows the cover or its practice tools. */
    private fun assertInPlayer() {
        compose.waitForIdle()
        compose.onNodeWithText("Now playing").assertExists()
    }

    @Test
    fun scoreGoesBackToTheCover() {
        compose.onNodeWithContentDescription("Show the cover").performClick()
        for (goBack in listOf(::pressBack, ::tapArrow)) {
            openScore()
            goBack()
            assertInPlayer()
            compose.onNodeWithContentDescription("Shuffle").assertExists()
            assertOff()
        }

        openScore()
        appCloses = true
        restoring.emulateSavedInstanceStateRestore()
        waitFor(hasText("Choose pictures"))
        waitForPractice(1)
        pressBack()
        assertInPlayer()
        assertOff()
    }

    @Test
    fun scoreGoesBackToThePracticeTools() {
        loopAndSlowDown()
        for (goBack in listOf(::pressBack, ::tapArrow)) {
            openScore()
            goBack()
            assertInPlayer()
            compose.onNodeWithText("Looping your part").assertExists()
        }

        openScore()
        appCloses = true
        restoring.emulateSavedInstanceStateRestore()
        waitFor(hasText("Choose pictures"))
        waitForPractice(1)
        pressBack()
        assertInPlayer()
        waitForPractice(1)
        compose.onNodeWithText("Looping your part").assertExists()
    }

    @Test
    fun editingLyricsGoesBackToThePlayer() {
        runBlocking { app.notes.saveTypedLyrics(1, Lyrics(listOf(LyricLine(null, "Out on the tide")))) }
        compose.onNodeWithContentDescription("Show the cover").performClick()
        compose.onNodeWithText("Lyrics").performClick()
        for (goBack in listOf(::pressBack, ::tapArrow)) {
            waitFor(hasText("Sync", substring = true))
            compose.onNodeWithText("Sync", substring = true).performClick()
            waitFor(hasText("This line starts now"))
            waitForPractice(1)
            goBack()
            assertInPlayer()
        }
    }

    @Test
    fun tunerGoesBackToThePlayer() {
        for (goBack in listOf(::pressBack, ::tapArrow)) {
            compose.onNodeWithText("Tune").performClick()
            waitFor(hasText("Tuner"))
            goBack()
            assertInPlayer()
        }
    }

    @Test
    fun tunerOpensFromTheCoverAndTheScore() {
        loopAndSlowDown()
        openScore()
        val before = app.practice.state.value!!.practice
        compose.onNodeWithContentDescription("Tuner").performClick()
        waitFor(hasText("Tuner"))
        tapArrow()
        // The score again, with the loop and speed as they were.
        waitFor(hasText("Choose pictures"))
        assertEquals(before, app.practice.state.value?.practice)
        tapArrow()
        compose.onNodeWithContentDescription("Show the cover").performClick()
        compose.onNodeWithContentDescription("Tuner").performClick()
        waitFor(hasText("Tuner"))
        tapArrow()
        assertInPlayer()
        compose.onNodeWithContentDescription("Shuffle").assertExists()
    }

    @Test
    fun marksTheToolsThatHaveSomething() {
        compose.onNodeWithContentDescription("Show the cover").performClick()
        fun added(tool: String) = hasText(tool) and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Added")
        for (tool in listOf("Lyrics", "Practice", "Chords", "Score")) compose.onNode(added(tool)).assertDoesNotExist()
        runBlocking {
            app.notes.saveTypedLyrics(1, Lyrics(listOf(LyricLine(null, "Out on the tide"))))
            app.database.practiceDao().saveSection(Section(0, 1, "Solo", 50_000, 60_000))
            app.database.tuningDao().save(SongTuning(1, "38 45 50 55 59 64", capo = 2))
        }
        for (tool in listOf("Lyrics", "Practice")) waitFor(added(tool))
        for (tool in listOf("Chords", "Score")) compose.onNode(added(tool)).assertDoesNotExist()
        // The song's tuning is under its name, and opens the tuner.
        waitFor(hasText("Drop D, capo 2"))
        compose.onNodeWithText("Drop D, capo 2").performClick()
        waitFor(hasText("Tuner"))
    }

    @Test
    @Config(qualifiers = "w393dp-h2000dp")
    fun `keeps its buttons in place as the speed trainer goes up`() {
        compose.runOnIdle { app.practice.change { it.copy(speed = 70, trainer = true) } }
        fun top() = compose.onNodeWithContentDescription("Key: less").fetchSemanticsNode().positionInRoot.y
        waitFor(hasText("Go back to 70%"))
        compose.onNodeWithText("Go back to 70%").assertIsNotEnabled()
        val before = top()
        @Suppress("UNCHECKED_CAST")
        val state = app.practice.javaClass.getDeclaredField("_state").apply { isAccessible = true }.get(app.practice) as MutableStateFlow<PracticeState?>
        state.value = state.value?.copy(speed = 80)
        compose.onNodeWithText("Go back to 70%").assertIsEnabled()
        assertEquals(before, top())
    }
}
