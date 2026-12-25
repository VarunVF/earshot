package io.github.varunvf.player.ui

import android.content.ComponentName
import android.media.AudioManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.playback.CountIn
import io.github.varunvf.player.playback.Metronome
import io.github.varunvf.player.playback.MetronomeSettings
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.Speaker
import io.github.varunvf.player.playback.Stress
import io.github.varunvf.player.ui.theme.EarshotTheme
import java.time.Duration
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h900dp")
class MetronomeScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private val audio get() = shadowOf(app.getSystemService(AudioManager::class.java))
    private val speaker = FakeSpeaker()
    private val metronome by lazy { Metronome(app) { speaker } }
    private var shown by mutableStateOf(true)

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun prepare() {
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking { app.settings.setMetronome(MetronomeSettings()) } // Settings outlive a test.
    }

    @After
    fun finish() = compose.runOnUiThread { metronome.stop() }

    private fun open() {
        val vm = MainViewModel(app)
        compose.setContent { EarshotTheme { if (shown) MetronomeScreen(vm, onBack = {}, metronome) } }
        waitFor(hasText("Start"))
    }

    private fun waitFor(what: SemanticsMatcher) =
        compose.waitUntil(5_000) { compose.onAllNodes(what).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun startsAndStops() {
        open()
        compose.onNodeWithText("Start").performClick()
        waitFor(hasText("Stop"))
        compose.waitUntil(5_000) { metronome.sounding()?.beat == 1 }
        compose.onNodeWithText("Stop").performClick()
        waitFor(hasText("Start"))
        compose.waitUntil(5_000) { speaker.released }
        assertEquals(null, metronome.sounding())
    }

    @Test
    fun stopsWhenTheScreenIsLeft() {
        open()
        compose.onNodeWithText("Start").performClick()
        waitFor(hasText("Stop"))
        shown = false
        compose.waitForIdle()
        assertFalse(metronome.running.value)
    }

    @Test
    fun stopsForACallAndSaysWhenItCantStart() {
        open()
        compose.onNodeWithText("Start").performClick()
        waitFor(hasText("Stop"))
        compose.runOnUiThread { audio.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) }
        waitFor(hasText("Start"))

        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        compose.onNodeWithText("Start").performClick()
        waitFor(hasText("Can't play right now", substring = true))
        assertFalse(metronome.running.value)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp") // The box for typing a number never settles on wider screens in Robolectric.
    fun changesAndRemembersHowItsSet() {
        open()
        compose.onNodeWithText("100").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("72")
        compose.onNodeWithText("Set").performClick()
        compose.onNode(hasContentDescription("Tempo: more")).performClick()
        waitFor(hasText("73"))
        compose.onNodeWithContentDescription("Beat 1").assert(hasStateDescription("Loud"))
        compose.onNodeWithContentDescription("Beat 2").performClick().assert(hasStateDescription("Loud"))
        compose.onNodeWithContentDescription("Beat 3").performClick().performClick().assert(hasStateDescription("Silent"))
        compose.onNodeWithContentDescription("Beats in a bar: less").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Beat 4").assertDoesNotExist()
        compose.onNodeWithText("Triplets").performScrollTo().performClick()

        val wanted = MetronomeSettings(73, listOf(Stress.Loud, Stress.Loud, Stress.Silent), 3)
        assertEquals(wanted, metronome.settings)
        compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) // It waits a moment before saving.
            runBlocking { app.settings.metronome.first() } == wanted
        }

        // And in a backup.
        val backup = runBlocking { app.settings.export() }
        // Not 100 again, as the screen may only hear of the latest, and that would be no change since it opened.
        runBlocking { app.settings.setMetronome(MetronomeSettings(90)) }
        waitFor(hasText("90"))
        runBlocking { app.settings.import(backup) }
        waitFor(hasText("73"))
    }

    @Test
    fun tellsTheTempoFromTaps() {
        open()
        repeat(3) {
            compose.onNodeWithText("Tap the beat").performClick()
            ShadowSystemClock.advanceBy(Duration.ofMillis(400))
        }
        compose.waitForIdle()
        assertTrue("${metronome.settings.bpm}", metronome.settings.bpm in 130..150)
    }

    /** Plays at the speed a phone would, without a sound. */
    private class FakeSpeaker : Speaker {
        private var startedAt = System.nanoTime()
        private var written = 0L
        @Volatile private var quiet = false
        @Volatile var released = false

        override fun write(sound: ShortArray): Boolean {
            if (written == 0L) startedAt = System.nanoTime()
            written += sound.size
            while (!quiet && written - heard() > 4_000) Thread.sleep(1)
            return !quiet
        }

        override fun heard(): Long = (System.nanoTime() - startedAt) * CountIn.SAMPLE_RATE / 1_000_000_000

        override fun silence() { quiet = true }

        override fun release() { released = true }
    }
}
