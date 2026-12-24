package io.github.varunvf.player.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.ui.theme.EarshotTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The setup screen's choices have to fit, whatever the phone. */
@RunWith(AndroidJUnit4::class)
class WelcomeTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun showsEveryChoice(textScale: Float) {
        val app = ApplicationProvider.getApplicationContext<EarshotApp>()
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val vm = MainViewModel(app)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, textScale)) {
                EarshotTheme { WelcomeScreen(vm, onScan = {}, onSkip = {}) }
            }
        }
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        var above = 0.dp
        for (choice in listOf("Yes, show me what's there", "No, I'll add music myself", "Restore from a backup")) {
            val button = compose.onNodeWithText(choice).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$choice: $button in $screen", button.top >= above && button.bottom <= screen.bottom && button.height >= 40.dp)
            above = button.bottom
        }
        compose.onNodeWithText("Earshot will list", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w384dp-h750dp")
    fun fitsAUsualPhone() = showsEveryChoice(1f)

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun fitsASmallPhone() = showsEveryChoice(1f)

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun fitsASmallPhoneWithLargeText() = showsEveryChoice(2f)
}
