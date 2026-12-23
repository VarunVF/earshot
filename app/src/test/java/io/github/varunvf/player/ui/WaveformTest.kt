package io.github.varunvf.player.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.SongShape
import io.github.varunvf.player.data.WaveformLoader
import io.github.varunvf.player.ui.theme.EarshotTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WaveformTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun saysWhyTheShapeIsntWhole() {
        var shape by mutableStateOf<SongShape?>(null)
        var sought = -1L
        compose.setContent {
            EarshotTheme { Waveform(shape, 100_000, { 0 }, emptyList(), emptyList(), null, { sought = it }, {}, {}) }
        }
        val reading = compose.onNodeWithText("Reading the song…")
        reading.assertDoesNotExist()
        shape = SongShape.Reading(ByteArray(30) { 40 })
        reading.assertExists()
        reading.performClick() // Goes through to the waveform.
        compose.runOnIdle { assertEquals(50_000.0, sought.toDouble(), 1_000.0) }
        shape = SongShape.Whole(ByteArray(WaveformLoader.BARS) { 40 })
        reading.assertDoesNotExist()
        shape = SongShape.TooLong
        compose.onNodeWithText("Songs over 20 minutes are too long to draw").assertExists()
        shape = SongShape.Unreadable
        compose.onNodeWithText("Earshot couldn't draw this song's shape").assertExists()
    }
}
