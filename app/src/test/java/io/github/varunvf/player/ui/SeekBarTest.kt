package io.github.varunvf.player.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.ui.theme.EarshotTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SeekBarTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val seeks = mutableListOf<Long>()

    private fun show() = compose.setContent {
        EarshotTheme {
            SeekBar(100_000, 10_000, listOf(Note(1, 1, 50_500, "Bridge", 0)), onSeek = { seeks += it })
        }
    }

    private val bar get() = compose.onNodeWithContentDescription("Position in the song")

    @Test
    fun tappingADotGoesToItsNote() {
        show()
        bar.performTouchInput { click(center) }
        assertEquals(listOf(50_500L), seeks)
    }

    @Test
    fun tappingElsewhereGoesThere() {
        show()
        bar.performTouchInput { click(Offset(width * 0.8f, centerY)) }
        assertTrue("$seeks", seeks.single() in 78_000..84_000)
    }

    @Test
    fun draggingPastADotDoesntSnapToIt() {
        show()
        bar.performTouchInput { swipe(Offset(width * 0.2f, centerY), center, durationMillis = 400) }
        assertNotEquals(50_500L, seeks.single())
    }

    @Test
    fun movingForwardStopsJustBeforeTheEnd() {
        assertEquals(15_000L, movedBy(5_000, 10_000, 100_000))
        assertEquals(99_000L, movedBy(5_000, 97_000, 100_000))
        assertEquals(99_600L, movedBy(5_000, 99_600, 100_000))
        assertEquals(15_000L, movedBy(5_000, 10_000, 0))
    }

    @Test
    fun movingBackStopsAtTheStart() {
        assertEquals(5_000L, movedBy(-5_000, 10_000, 100_000))
        assertEquals(0L, movedBy(-5_000, 3_000, 100_000))
        assertEquals(94_600L, movedBy(-5_000, 99_600, 100_000))
    }
}
