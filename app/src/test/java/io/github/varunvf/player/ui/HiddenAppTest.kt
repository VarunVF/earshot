package io.github.varunvf.player.ui

import android.content.ComponentName
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.ForwardingPlayer
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.chords.ChordSheet
import io.github.varunvf.player.chords.ChordText
import io.github.varunvf.player.data.LyricLine
import io.github.varunvf.player.data.Lyrics
import io.github.varunvf.player.data.Playlist
import io.github.varunvf.player.data.SavedChords
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.allowManyTagReads
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.PlayerConnection
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.playback.SleepTimer
import io.github.varunvf.player.playback.toMediaItem
import io.github.varunvf.player.ui.theme.EarshotTheme
import java.time.Duration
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** Counts how often the screens ask where the song is. */
private var asked = 0

@Implements(PlayerConnection::class)
class CountingConnection {
    @Implementation
    fun position(): Long = 26_000L.also { asked++ }
}

/** With the phone locked or another app in front, music plays on, and Earshot's screens mustn't use the battery. */
@RunWith(AndroidJUnit4::class)
@Config(shadows = [CountingConnection::class], qualifiers = "w393dp-h851dp")
class HiddenAppTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private val song = track(1, "Tide", durationMs = 120_000)
    private lateinit var vm: MainViewModel
    private var player: ExoPlayer? = null

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun play() {
        allowManyTagReads()
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking { app.database.trackDao().insertAll(listOf(song)) }
        vm = MainViewModel(app)
        says(song.id)
    }

    /** Nothing's connected to the service, so this says what it would. */
    private fun says(playing: Long) {
        val state = vm.player.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (state.get(vm.player) as MutableStateFlow<PlayerUiState>).value =
            PlayerUiState(mediaId = "$playing", title = song.title, durationMs = song.durationMs, isPlaying = true)
    }

    /** A player with these songs in it, which counts how often it's asked where it is or what's on. */
    private fun load(vararg songs: Track): ExoPlayer {
        val real = ExoPlayer.Builder(app).build().also { player = it }
        real.setMediaItems(songs.map { it.toMediaItem() })
        app.practice.attach(real)
        app.livePlayer = object : ForwardingPlayer(real) {
            override fun getCurrentPosition() = super.getCurrentPosition().also { asked++ }
            override fun getCurrentMediaItem() = super.getCurrentMediaItem().also { asked++ }
        }
        return real
    }

    @After
    fun release() {
        app.livePlayer = null
        app.practice.detach()
        player?.release()
    }

    private fun show(screen: @Composable () -> Unit) {
        // Time only passes for Robolectric once there's something on the screen.
        var ready by mutableStateOf(false)
        compose.setContent { EarshotTheme { if (ready) screen() } }
        ready = true
    }

    private fun assertRestsWhileHidden(screen: @Composable () -> Unit) {
        show(screen)
        assertRestsWhileHidden()
    }

    private fun assertRestsWhileHidden() {
        assertAsks()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.mainClock.advanceTimeBy(1_000)
        val before = asked
        compose.mainClock.advanceTimeBy(10_000)
        assertEquals("times asked while hidden", 0, asked - before)

        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertAsks()
    }

    private fun assertAsks() {
        val before = asked
        until { asked - before > 20 }
    }

    /** Some of the work happens on other threads, which take longer on a busy computer. */
    private fun until(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue("Took too long", System.currentTimeMillis() < end)
            Thread.sleep(5)
            compose.waitForIdle()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) // Compose only sees to this while the app is shown.
            compose.mainClock.advanceTimeBy(100)
        }
    }

    @Test
    fun miniPlayerRests() = assertRestsWhileHidden { MiniPlayer(vm, {}) }

    @Test
    fun playerRests() = assertRestsWhileHidden { NowPlayingScreen(vm, {}, {}, {}, {}, {}, LyricsActions({}, {}, {})) }

    @Test
    fun addingANoteRests() = assertRestsWhileHidden { AddNote(vm, song, vm.player::position) }

    @Test
    fun stageRests() {
        val id = runBlocking { app.database.playlistDao().create(Playlist(name = "Evening", createdAt = 1), listOf(1)) }
        assertRestsWhileHidden { StageScreen(vm, id, {}, {}) }
    }

    @Test
    fun stageExplanationGoesAwayEvenIfThatCannotBeSaved() {
        until { vm.stageExplained.value == false }
        ViewModelStore().apply { put("vm", vm) }.clear() // Nothing it's asked to save is saved from now on.
        show { StageScreen(vm, 1, {}, {}) }
        until { compose.onAllNodesWithText("Got it").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Got it").performClick()
        until { compose.onAllNodesWithText("Got it").fetchSemanticsNodes().isEmpty() }
        assertEquals(false, vm.stageExplained.value)
    }

    @Test
    fun chordsRest() {
        val sheet = ChordSheet(ChordText.read("G    D\nFold the sail").sheet.lines.map { it.copy(timeMs = 10_000) })
        runBlocking { app.database.chordsDao().save(SavedChords(song.id, sheet.write())) }
        load(song)
        val chords = ChordsViewModel(app)
        assertRestsWhileHidden { ChordsScreen(vm, song.id, ChordsActions({}, {}, {}), {}, chords) }
    }

    private fun timeLines(): ExoPlayer {
        val lyrics = Lyrics(listOf(LyricLine(null, "Fold the sail"), LyricLine(10_000, "Turn for home"), LyricLine(60_000, "Night is near")))
        runBlocking { app.notes.saveTypedLyrics(song.id, lyrics) }
        val real = load(song)
        real.seekTo(5_000)
        show { EditLyricsScreen(vm, song.id, tapAlong = true) {} }
        until { compose.onAllNodesWithText("This line starts now").fetchSemanticsNodes().isNotEmpty() }
        // Goes on to the second line, which has a time, so it waits for the song to pass it.
        compose.onNodeWithText("This line starts now").performClick()
        return real
    }

    @Test
    fun timingLinesRests() {
        timeLines()
        assertRestsWhileHidden()
    }

    @Test
    fun timingLinesRestsWithTheSongFurtherOn() {
        timeLines().seekTo(100_000)
        assertRestsWhileHidden()
    }

    @Test
    fun sleepTimerRests() {
        val timer = SleepTimer { 0L.also { asked++ } }
        timer.startMinutes(5)
        assertRestsWhileHidden { SleepTimerDialog(timer) {} }
    }

    @Test
    fun practiceRestsUntilItsSongIsBack() {
        val real = load(song, track(2, "Ebb", durationMs = 120_000))
        show { PracticePane(vm, song) { 0 } }
        until { app.practice.state.value != null }

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        // Next, on a headset. The player knows a moment before the app does.
        real.seekTo(1, 0)
        until { app.practice.state.value == null }
        compose.mainClock.advanceTimeBy(100)
        says(playing = 2)
        compose.mainClock.advanceTimeBy(1_000)
        val before = asked
        compose.mainClock.advanceTimeBy(10_000)
        assertEquals("times asked while hidden", 0, asked - before)

        // Previous turns practice mode back on, though the app is still hidden.
        real.seekTo(0, 0)
        says(playing = 1)
        until { app.practice.state.value?.practice?.trackId == song.id }
    }
}
