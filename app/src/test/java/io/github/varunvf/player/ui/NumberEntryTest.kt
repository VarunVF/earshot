package io.github.varunvf.player.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.Practice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NumberEntryTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun type(text: String) = compose.onNode(hasSetTextAction()).performTextReplacement(text)

    @Test
    fun takesOnlyNumbersThatFit() {
        var speed by mutableIntStateOf(100)
        compose.setContent { Stepper("Speed", speed, 25..200, { speed += it }, { speed = it }, "$speed%", "%") }
        compose.onNodeWithContentDescription("Speed, 100%").performClick()
        // Ready to type, without tapping the box first.
        compose.onNode(hasSetTextAction()).assertIsFocused()
        type("500")
        compose.onNodeWithText("It has to be from 25 to 200").assertExists()
        compose.onNodeWithText("Set").assertIsNotEnabled()
        type("fast")
        compose.onNodeWithText("Type a whole number").assertExists()
        type("")
        compose.onNodeWithText("Set").assertIsNotEnabled()
        type("200")
        compose.onNodeWithText("Set").performClick()
        assertEquals(200, speed)
        compose.onNodeWithContentDescription("Speed: more").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Speed: less").assertIsEnabled()
    }

    @Test
    fun hasAButtonForMinus() {
        var key by mutableIntStateOf(0)
        compose.setContent { Stepper("Key", key, -12..12, {}, { key = it }) }
        compose.onNodeWithContentDescription("Key, 0").performClick()
        type("3")
        compose.onNodeWithText("+/−").performClick()
        compose.onNodeWithText("Set").performClick()
        assertEquals(-3, key)
    }

    @Test
    fun takesOnlyTimesThatFit() {
        var time: Long? by mutableStateOf(null)
        compose.setContent { TimeDialog("Start", 70_050, 0L..79_540L, { time = it }, {}) }
        compose.onNodeWithText("From 0:00.0 to 1:19.5").assertExists()
        compose.onNodeWithText("Minutes").assertIsFocused()
        fun seconds(text: String) = compose.onNodeWithText("Seconds").performTextReplacement(text)
        seconds("19.6")
        compose.onNodeWithText("It has to be from 0:00.0 to 1:19.5").assertExists()
        seconds("75")
        compose.onNodeWithText("Type minutes, and seconds up to 59.9").assertExists()
        compose.onNodeWithText("Set").assertIsNotEnabled()
        seconds("12.5")
        compose.onNodeWithText("Set").performClick()
        assertEquals(72_500L, time)
    }

    @Test
    fun goingIntoAFieldSelectsItsNumber() {
        compose.setContent { TimeDialog("Start", 70_050, 0L..79_540L, {}, {}) }
        fun selected(field: String) = compose.onNodeWithText(field).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
        assertEquals(TextRange(0, 1), selected("Minutes"))
        compose.onNodeWithText("Seconds").performClick()
        compose.waitForIdle()
        assertEquals(TextRange(0, 4), selected("Seconds"))
        // Typing replaces it.
        compose.onNodeWithText("Seconds").performTextInput("9")
        compose.onNodeWithText("9").assertExists()
        compose.onNodeWithText("Minutes").performClick()
        compose.waitForIdle()
        assertEquals(TextRange(0, 1), selected("Minutes"))
    }

    @Test
    fun plainTextFieldsForNumbersSelectThemToo() {
        var year by mutableStateOf("1999")
        compose.setContent {
            NumberSelected(year, { year = it.filter(Char::isDigit) }) { value, onChange, entry -> BasicTextField(value, onChange, entry) }
        }
        val field = compose.onNode(hasSetTextAction())
        field.performClick()
        compose.waitForIdle()
        field.performTextInput("2x0")
        assertEquals("20", year)
        field.performTextInput("5")
        assertEquals("205", year)
    }

    @Test
    fun readsTypedNumbers() {
        assertEquals(listOf(80, 3, -2, -2, null, null), listOf("80", "+3", "-2", " −2 ", "", "1.5").map(::readWhole))
        fun time(min: String, sec: String) = readTime(min, sec)
        assertEquals(listOf(65_300L, 75_000L, 120_000L, 500L), listOf(time("1", "5.3"), time("", "75"), time("2", ""), time("0", ",5")))
        assertEquals(listOf(null, null, null), listOf(time("1", "75"), time("-1", "5"), time("1", "x")))
    }

    @Test
    fun picksNudgesOrTypesASpeed() {
        var practice by mutableStateOf(Practice(trackId = 1))
        compose.setContent { SpeedPicker(practice, practice.speed) { practice = it(practice) } }
        compose.onNodeWithContentDescription("Speed, 100%").performClick()
        compose.onNodeWithText("70%").performClick()
        assertEquals(70, practice.speed)
        // Picking one closes the list.
        compose.onNodeWithText("80%").assertDoesNotExist()
        compose.onNodeWithContentDescription("Speed, 70%").performClick()
        compose.onNodeWithContentDescription("Speed: more").performClick()
        assertEquals(75, practice.speed)
        compose.onNodeWithContentDescription("Type the speed, 75%").performClick()
        type("63")
        compose.onNodeWithText("Set").performClick()
        assertEquals(63, practice.speed)
    }
}
