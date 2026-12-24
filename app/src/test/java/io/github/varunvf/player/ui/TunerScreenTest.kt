package io.github.varunvf.player.ui

import android.Manifest
import android.content.ComponentName
import android.media.AudioTrack
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.SongTuning
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.tuner.Heard
import io.github.varunvf.player.tuner.Notes
import io.github.varunvf.player.tuner.TunerSettings
import io.github.varunvf.player.tuner.Tuning
import io.github.varunvf.player.ui.theme.EarshotTheme
import kotlin.math.pow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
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
import org.robolectric.shadows.ShadowAudioTrack

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h900dp")
class TunerScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()

    /** What the microphone picks up. */
    @Volatile
    private var sound: Heard = Heard.Quiet

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun prepare() {
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking {
            app.database.trackDao().insertAll(listOf(track(1, "Tide")))
            app.settings.setTuner(TunerSettings()) // Settings outlive a test.
        }
    }

    private fun open(songId: Long? = null, allowed: Boolean = true) {
        if (allowed) shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val vm = MainViewModel(app)
        val listen = { flow { while (true) { emit(sound); delay(46) } } }
        val refuses = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, false)
            }
        }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = refuses
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                EarshotTheme { TunerScreen(vm, songId, onBack = {}, listen = listen) }
            }
        }
    }

    private fun play(note: Int, cents: Int = 0) {
        sound = Heard.Pitch(Notes.toHz(note, 440) * 2.0.pow(cents / 1200.0))
    }

    private fun waitFor(what: SemanticsMatcher) =
        compose.waitUntil(5_000) { compose.onAllNodes(what).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun namesAnyNoteFromAnyInstrument() {
        open()
        waitFor(hasText("Play a note"))
        play(61, cents = 20) // Not a note of any guitar string.
        waitFor(hasText("20 cents sharp, tune down"))
        compose.onNodeWithText("C♯").assertExists()
        compose.onNodeWithText("octave 4 · or D♭ · 280.4 Hz").assertExists()
        play(100)
        waitFor(hasText("In tune"))
        compose.onNodeWithText("E").assertExists()
    }

    @Test
    fun showsNotesAsATrumpetPlayerReadsThem() {
        open()
        waitFor(hasText("As they sound"))
        compose.onNodeWithText("As they sound").performScrollTo().performClick()
        compose.onNodeWithText("B♭ instruments").performClick()
        play(58)
        waitFor(hasText("sounds as B♭", substring = true))
        compose.onNodeWithText("C").assertExists()
    }

    @Test
    fun tunesTheStringsOfASongsTuning() {
        runBlocking { app.database.tuningDao().save(SongTuning(1, "38 45 50 55 59 64", capo = 2)) }
        open(songId = 1)
        waitFor(hasText("Drop D · Capo 2", substring = true))
        play(39)
        waitFor(hasContentDescription("1 semitone sharp, tune down"))
        play(38)
        waitFor(hasContentDescription("String 6, D") and hasStateDescription("In tune"))

        // Only the string that's tapped counts, however far off it is.
        compose.onNodeWithContentDescription("String 5, A").performScrollTo().performClick()
        waitFor(hasContentDescription("7 semitones flat, tune up"))
        compose.onNodeWithText("Tap the string you want to tune").assertExists()

        // Auto goes back to the string that's nearest, and forgets none that are done.
        compose.onNodeWithText("Auto").performClick()
        play(45, cents = -20)
        waitFor(hasContentDescription("20 cents flat, tune up"))
        play(45, cents = 3)
        waitFor(hasContentDescription("String 5, A") and hasStateDescription("In tune"))
        compose.onNodeWithContentDescription("String 6, D").assert(hasStateDescription("In tune"))
    }

    @Test
    @Config(shadows = [SilentAudioTrack::class])
    fun thePlayingNoteFollowsTheStringThatsTapped() {
        val tone = app.referenceTone
        fun string(name: String) = compose.onNodeWithContentDescription(name).performScrollTo().performClick()
        runBlocking { app.database.tuningDao().save(SongTuning(1, Tuning.Standard.toString())) }
        open(songId = 1)
        waitFor(hasText("Play a string"))
        string("String 6, E")
        compose.waitForIdle()
        assertEquals(false, tone.playing.value) // Picking a string makes no sound by itself.
        compose.onNodeWithText("Hear the E string").performScrollTo().performClick()
        waitFor(hasText("Playing the E string"))
        compose.onNodeWithText("82.4 Hz").assertExists()

        string("String 5, A")
        waitFor(hasText("Playing the A string"))
        compose.onNodeWithText("110.0 Hz").assertExists()
        assertEquals(true, tone.playing.value)

        string("String 5, A")
        waitFor(hasText("Play the A string"))
        assertEquals(false, tone.playing.value)
    }

    @Test
    fun remembersPegLayoutsByNumberOfStrings() {
        open()
        waitFor(hasText("Bass"))
        compose.onNodeWithText("Bass").performClick()
        waitFor(hasText("2 on each side"))
        val picked = compose.onNodeWithText("2 on each side", useUnmergedTree = true).performScrollTo().fetchSemanticsNode().boundsInWindow
        compose.onNodeWithText("2 on each side").performClick()
        val option = compose.onNodeWithText("4 on one side", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("The menu opens at ${option.positionOnScreen}, away from $picked", option.positionOnScreen.x > picked.left - 80)
        compose.onNodeWithText("4 on one side").performClick()
        waitFor(hasText("4 on one side"))
        compose.onNodeWithText("Guitar").performClick()
        waitFor(hasText("3 on each side"))
        assertEquals(setOf(4), runBlocking { app.settings.tuner.first().oneSided })
        compose.onNodeWithText("Ukulele").performClick()
        waitFor(hasContentDescription("String 4, G"))
        compose.onNodeWithText("Tuning pegs").assertDoesNotExist()
    }

    @Test
    fun saysWhenTheTuningIsntTheSongs() {
        open(songId = 1)
        waitFor(hasText("No tuning set"))
        compose.onNodeWithText("Set tuning").assertExists()
        fun saved() = runBlocking { app.database.tuningDao().observe(1).first() }
        runBlocking { app.database.tuningDao().save(SongTuning(1, Tuning.Standard.toString(), capo = 3)) }
        waitFor(hasText("Standard · Capo 3"))
        fun pickDropD() {
            compose.onNode(hasText("Tuning") and hasText("Standard")).performScrollTo().performClick()
            compose.onNodeWithText("Drop D").performClick()
            waitFor(hasText("Song uses Standard. You're in Drop D."))
        }

        pickDropD()
        waitFor(hasContentDescription("String 6, D"))
        assertEquals("Standard tuning, capo 3", saved().toString())
        compose.onNodeWithText("Back to Standard").performScrollTo().performClick()
        waitFor(hasContentDescription("String 6, E"))
        compose.onNodeWithText("Standard · Capo 3").assertExists()

        pickDropD()
        compose.onNodeWithText("Save Drop D").performScrollTo().performClick()
        waitFor(hasText("Drop D · Capo 3"))
        assertEquals("Drop D, capo 3", saved().toString())
    }

    @Test
    fun explainsItselfWithoutTheMicrophone() {
        open(allowed = false)
        waitFor(hasText("The tuner needs the microphone"))
    }

    @Test
    fun savesASongsTuningAndCapo() {
        val vm = MainViewModel(app)
        compose.setContent { EarshotTheme { SongTuningDialog(vm, track(1, "Tide"), null) {} } }
        compose.onNodeWithText("Not set").performClick()
        compose.onNodeWithText("Drop D").performClick()
        repeat(2) { compose.onNodeWithContentDescription("Capo: more").performClick() }
        compose.onNodeWithText("Save").performClick()
        val saved = runBlocking { app.database.tuningDao().observe(1).first { it != null } }
        assertEquals("Drop D, capo 2", saved.toString())
        assertEquals("Capo 3", SongTuning(1, capo = 3).toString())
        assertEquals("Standard tuning", SongTuning(1, Tuning.Standard.toString()).toString())
    }
}

/** Robolectric can't play a sound that's all written beforehand, so this only says that it does. */
@Implements(AudioTrack::class)
class SilentAudioTrack : ShadowAudioTrack() {
    @Implementation
    public override fun play() = Unit
}
