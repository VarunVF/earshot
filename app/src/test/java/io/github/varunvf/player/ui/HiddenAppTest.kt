package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.media3.common.ForwardingPlayer
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.chords.ChordSheet
import io.github.varunvf.player.chords.ChordText
import io.github.varunvf.player.data.Playlist
import io.github.varunvf.player.data.SavedChords
import io.github.varunvf.player.data.allowManyTagReads
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.PlayerConnection
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.playback.toMediaItem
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
        // Nothing's connected to the service, so say what it would.
        val state = vm.player.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (state.get(vm.player) as MutableStateFlow<PlayerUiState>).value =
            PlayerUiState(mediaId = "1", title = song.title, durationMs = song.durationMs, isPlaying = true)
    }

    @After
    fun release() {
        app.livePlayer = null
        app.practice.detach()
        player?.release()
    }

    private fun assertRestsWhileHidden(screen: @Composable () -> Unit) {
        // Time only passes for Robolectric once there's something on the screen.
        var ready by mutableStateOf(false)
        compose.setContent { EarshotTheme { if (ready) screen() } }
        ready = true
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
        repeat(200) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(100)
            if (asked - before > 20) return
            Thread.sleep(5)
        }
        assertTrue("Only asked ${asked - before} times", false)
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
    fun chordsRest() {
        val sheet = ChordSheet(ChordText.read("G    D\nFold the sail").sheet.lines.map { it.copy(timeMs = 10_000) })
        runBlocking { app.database.chordsDao().save(SavedChords(song.id, sheet.write())) }
        val real = ExoPlayer.Builder(app).build().also { player = it }
        real.setMediaItem(song.toMediaItem())
        app.practice.attach(real)
        app.livePlayer = object : ForwardingPlayer(real) {
            override fun getCurrentPosition() = super.getCurrentPosition().also { asked++ }
        }
        val chords = ChordsViewModel(app)
        assertRestsWhileHidden { ChordsScreen(vm, song.id, ChordsActions({}, {}, {}), {}, chords) }
    }
}
