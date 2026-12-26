package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.allowManyTagReads
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.playback.PlayerConnection
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.ui.theme.EarshotTheme
import kotlinx.coroutines.flow.MutableStateFlow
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

private val seeks = mutableListOf<Long>()
private var skips = 0

/** Stands in for the playback service, which Robolectric can't run. */
@Implements(PlayerConnection::class)
class RecordingConnection {
    @Implementation
    fun position(): Long = seeks.lastOrNull() ?: 10_000L

    @Implementation
    fun seekTo(ms: Long) { seeks += ms }

    @Implementation
    fun next() { skips++ }
}

@RunWith(AndroidJUnit4::class)
@Config(shadows = [RecordingConnection::class], qualifiers = "w393dp-h851dp")
class MiniPlayerTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private lateinit var shown: MutableStateFlow<PlayerUiState>
    private var opened = 0

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val mini get() = compose.onNodeWithTag("mini")

    @Before
    fun show() {
        seeks.clear()
        skips = 0
        allowManyTagReads()
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val vm = MainViewModel(app)
        @Suppress("UNCHECKED_CAST")
        shown = vm.player.javaClass.getDeclaredField("_state").apply { isAccessible = true }.get(vm.player) as MutableStateFlow<PlayerUiState>
        shown.value = PlayerUiState(mediaId = "1", title = "Tide", artist = "Kavi", durationMs = 100_000, isPlaying = true)
        compose.setContent { EarshotTheme { Box(Modifier.testTag("mini")) { MiniPlayer(vm, { opened++ }) } } }
    }

    /** On the line, which is near the bottom of the mini-player. */
    private fun TouchInjectionScope.onLine(part: Float) = Offset(width * part, height - 17.dp.toPx())

    @Test
    fun draggingTheLineMovesThroughTheSongOnce() {
        mini.performTouchInput { swipe(onLine(0.2f), onLine(0.5f), durationMillis = 400) }
        assertTrue("$seeks", seeks.single() in 49_000..51_000)
        assertEquals("opened", 0, opened)
    }

    @Test
    fun theTimeShowsOnlyWhileDragging() {
        mini.performTouchInput { down(onLine(0.2f)); moveTo(onLine(0.4f)); moveTo(onLine(0.5f)) }
        compose.onNodeWithText("0:50 / 1:40").assertExists()
        assertEquals("moved before letting go", emptyList<Long>(), seeks)
        mini.performTouchInput { up() }
        compose.onNodeWithText("Kavi").assertExists()
    }

    @Test
    fun aDragThatIsCutShortDoesntCount() {
        mini.performTouchInput { down(onLine(0.2f)); moveTo(onLine(0.5f)); cancel() }
        compose.onNodeWithText("Kavi").assertExists()
        assertEquals(emptyList<Long>(), seeks)
    }

    @Test
    fun aDragEndsWithItsSong() {
        mini.performTouchInput { down(onLine(0.2f)); moveTo(onLine(0.4f)); moveTo(onLine(0.5f)) }
        shown.value = shown.value.copy(mediaId = "2", title = "Lune", artist = "Mira", durationMs = 200_000)
        compose.onNodeWithText("Mira").assertExists()
        mini.performTouchInput { moveTo(onLine(0.6f)); up() }
        assertEquals(emptyList<Long>(), seeks)
    }

    @Test
    fun tapsStillOpenThePlayerAndPressTheButtons() {
        mini.performTouchInput { click(onLine(0.4f)) }
        assertEquals("opened", 1, opened)
        // The bottom of the button is within reach of the line.
        compose.onNodeWithContentDescription("Next song").performTouchInput { click(Offset(centerX, height - 2f)) }
        assertEquals("skipped", 1, skips)
        assertEquals("opened", 1, opened)
        assertEquals(emptyList<Long>(), seeks)
    }

    @Test
    fun draggingHigherUpDoesNothing() {
        mini.performTouchInput { swipe(Offset(width * 0.3f, height * 0.3f), Offset(width * 0.6f, height * 0.3f), durationMillis = 400) }
        assertEquals(emptyList<Long>(), seeks)
    }

    @Test
    fun screenReadersCanMoveThroughTheSong() {
        val line = compose.onNodeWithContentDescription("Move through the song")
        assertTrue("isn't at the line", line.fetchSemanticsNode().boundsInRoot.top > mini.fetchSemanticsNode().boundsInRoot.center.y)
        line.performSemanticsAction(SemanticsActions.SetProgress) { it(0.25f) }
        assertEquals(listOf(25_000L), seeks)
    }

    private fun shownToScreenReaders() = compose.onNodeWithContentDescription("Move through the song")
        .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

    /** Lets a little time pass, with the clock stopped otherwise. */
    private fun advance(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    @Test
    fun screenReadersCanTakeTwoQuickSteps() {
        assertEquals(0.1f, shownToScreenReaders(), 0.001f)
        compose.mainClock.autoAdvance = false
        repeat(2) {
            val next = shownToScreenReaders() + 0.05f
            compose.onNodeWithContentDescription("Move through the song").performSemanticsAction(SemanticsActions.SetProgress) { it(next) }
            advance(50)
        }
        assertEquals(listOf(15_000L, 20_000L), seeks)
    }

    @Test
    fun thePlayheadWaitsWhereItWasLetGo() {
        compose.mainClock.autoAdvance = false
        mini.performTouchInput { down(onLine(0.2f)); moveTo(onLine(0.4f)); moveTo(onLine(0.5f)); up() }
        // The position is only looked at twice a second, so it's still the old one here.
        advance(100)
        assertEquals(0.5f, shownToScreenReaders(), 0.001f)
        advance(1_000)
        assertEquals(0.5f, shownToScreenReaders(), 0.001f)
    }

    @Test
    fun aSwipeUpThatStraysSidewaysDoesntCount() {
        mini.performTouchInput {
            val from = onLine(0.4f)
            swipe(from, Offset(from.x + 40.dp.toPx(), from.y - 120.dp.toPx()), durationMillis = 400)
        }
        assertEquals(emptyList<Long>(), seeks)
    }
}
