package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.Section
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.ui.theme.EarshotTheme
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

/** Works the practice tools on a 100-second song. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h900dp")
class PracticePaneTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private val song = track(1, "Tide", "Kavi", "Low Pressure", "Music/Kavi", durationMs = 100_000)
    private lateinit var player: ExoPlayer
    private var position = 0L

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val practice get() = checkNotNull(app.practice.state.value).practice

    @Before
    fun openPractice() {
        // Robolectric can't run the playback service.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        runBlocking {
            app.database.trackDao().insertAll(listOf(song))
            app.database.practiceDao().saveSection(Section(0, 1, "Verse", 10_000, 20_000))
            app.database.practiceDao().saveSection(Section(0, 1, "Solo", 50_000, 60_000))
        }
        player = ExoPlayer.Builder(app).build()
        player.setMediaItem(MediaItem.Builder().setMediaId("1").setUri("asset:///none").build())
        app.practice.attach(player)
        app.practice.start()
        val vm = MainViewModel(app)
        compose.setContent { EarshotTheme { PracticePane(vm, song) { position } } }
        waitFor(hasText("Solo"))
    }

    @After
    fun release() {
        app.practice.detach()
        player.release()
    }

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(5_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    @Test
    fun loopsSeveralSectionsInARow() {
        tap("Verse")
        compose.onNodeWithText("Looping Verse").assertExists()
        compose.onNodeWithContentDescription("Loop Solo").performScrollTo().performClick()
        compose.onNodeWithText("Looping Verse + Solo").assertExists()
        assertEquals(listOf(10_000L..20_000L, 50_000L..60_000L), practice.partList)
        compose.onNodeWithContentDescription("Loop Verse").performScrollTo().performClick()
        assertEquals(50_000L to 60_000L, practice.loopStartMs to practice.loopEndMs)
        assertNull(practice.parts)
    }

    @Test
    fun marksSectionsAsItPlays() {
        tap("Mark sections as it plays")
        position = 30_000
        tap("Next section")
        waitFor(hasText("0:00 to 0:30")) // The next one's name depends on this one being there.
        position = 45_000
        tap("Finish")
        waitFor(hasText("0:30 to 0:45"))
        val saved = runBlocking { app.database.practiceDao().observeSections(1).first { it.size == 4 } }
        assertEquals(setOf("Verse", "Solo", "Section 3", "Section 4"), saved.map { it.name }.toSet())
    }

    @Test
    fun dragsTheEndOfTheLoop() {
        tap("Verse")
        compose.onNodeWithContentDescription("The song's shape", substring = true).performScrollTo().performTouchInput {
            swipe(centerLeft.copy(x = width * 0.2f), centerLeft.copy(x = width * 0.4f))
        }
        compose.waitForIdle()
        assertEquals(10_000L, practice.loopStartMs)
        assertTrue("${practice.loopEndMs}", practice.loopEndMs!! in 39_000..41_000)
    }

    @Test
    fun nudgesTheEndsOfTheLoop() {
        tap("Verse")
        compose.onNodeWithContentDescription("Start, 0:10.0").assertExists()
        repeat(2) { compose.onNodeWithContentDescription("Start: more").performClick() }
        compose.onNodeWithContentDescription("End: less").performClick()
        assertEquals(10_200L to 19_900L, practice.loopStartMs to practice.loopEndMs)
    }

    @Test
    fun anEndBeforeTheStartLeavesTheLoopAlone() {
        tap("Solo")
        position = 5_000
        compose.onNodeWithText("End here (B)").performClick()
        assertEquals(50_000L to 60_000L, practice.loopStartMs to practice.loopEndMs)
        position = 55_000
        compose.onNodeWithText("End here (B)").performClick()
        assertEquals(55_000L, practice.loopEndMs)
    }

    @Test
    fun theSpeedTrainerHasSomewhereToGo() {
        compose.runOnIdle { app.practice.change { it.copy(trainer = true) } }
        assertEquals(120, practice.trainerTarget)
        compose.onNodeWithText("Climbs from 100% to 120%. Lower the speed above to start slower").assertExists()
    }

    @Test
    fun closedGroupsStayClosedAndSayHowTheyAreSet() {
        compose.onNodeWithContentDescription("Gap, None").assertExists()
        tap("Before each repeat")
        waitFor(hasText("Nothing"))
        compose.onNodeWithContentDescription("Gap, None").assertDoesNotExist()
        runBlocking { assertEquals(setOf("Before each repeat"), app.settings.closedPracticeGroups.first()) }
        tap("Before each repeat")
        waitFor(hasContentDescription("Gap, None"))
    }

    @Test
    fun carriesOnOrStartsFromScratch() {
        compose.runOnIdle { app.practice.change { it.withParts(listOf(10_000L..20_000L)).copy(speed = 70) } }
        compose.onNodeWithText("Stop practising").performClick()
        compose.onNodeWithText("Stop practising").assertDoesNotExist()
        waitFor(hasText("Last time: looping Verse, 70% speed."))
        compose.onNodeWithText("Carry on practising").performClick()
        waitFor(hasText("Looping Verse"))
        assertEquals(70, practice.speed)
        compose.runOnIdle { assertEquals(10_000L, player.currentPosition) }
        compose.runOnIdle { app.practice.stop() }
        waitFor(hasText("Start from scratch"))
        compose.onNodeWithText("Start from scratch").performClick()
        waitFor(hasText("Repeating the whole song"))
        assertEquals(100 to null, practice.speed to practice.loopStartMs)
    }

    @Test
    fun findsTheSectionThatIsPlaying() {
        val whole = Section(1, 1, "Song", 0, 100)
        val verse = Section(2, 1, "Verse", 10_000, 20_000)
        val chorus = Section(3, 1, "Chorus", 20_000, 30_000)
        val sections = listOf(whole.copy(endMs = 90_000), verse, chorus)
        fun at(ms: Long, vararg parts: LongRange) = sectionAt(ms, sections, parts.toList())?.name
        assertEquals(listOf("Song", "Verse", "Chorus", null), listOf(at(5_000), at(10_000), at(20_000), at(95_000)))
        assertEquals("Verse", at(20_100, 10_000L..20_000L)) // About to jump back.
        assertEquals("Chorus", at(20_100, 10_000L..20_000L, 20_000L..30_000L))
        assertEquals("Song", at(15_000, 0L..90_000L))
    }

    @Test
    fun readsTimes() {
        assertEquals(listOf(0L, 65_000L, 65_000L, 3_725_000L), listOf("", "65", "1:05", "1:02:05").map(::parsePosition))
        assertEquals(listOf(null, null, null), listOf("soon", "1:75", "-3").map(::parsePosition))
    }
}
