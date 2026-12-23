package io.github.varunvf.player.ui

import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.FolderChoice
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.ui.theme.EarshotTheme
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver

@RunWith(AndroidJUnit4::class)
class SettingsTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun openSettings() {
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        shadowOf(app).grantPermissions(AudioPermission.name)
        ShadowContentResolver.registerProviderInternal("media", TwoSongs())
        runBlocking {
            app.settings.setSetupDone(true)
            app.settings.setCheckOnOpen(false)
            app.database.folderDao().upsertAll(listOf(FolderChoice("Music", true)))
        }
        val vm = MainViewModel(app)
        compose.setContent { EarshotTheme { EarshotRoot(vm) } }
        waitFor("Settings")
        compose.onNodeWithText("Settings").performClick()
    }

    private fun waitFor(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun saysHowManyNewSongsAreWaiting() {
        waitFor("Scan for new music")
        compose.onNodeWithText("You choose what gets added").assertExists()

        compose.onNodeWithText("Scan for new music").performScrollTo().performClick()
        waitFor("Add 2 songs")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("2 new tracks ready to review")

        compose.onNodeWithText("Scan for new music").performScrollTo().performClick()
        waitFor("Add 2 songs")
        compose.onNodeWithText("Add 2 songs").performClick()
        waitFor("Settings")
        compose.onNodeWithText("Settings").performClick()
        waitFor("You choose what gets added")
    }

    /** Stands in for Android's list of the audio files on the phone. */
    private class TwoSongs : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, sort: String?): Cursor {
            val asked = requireNotNull(columns)
            return MatrixCursor(asked).apply {
                for (id in 1..2) {
                    addRow(
                        asked.map {
                            when (it) {
                                "_id" -> id
                                "title" -> "Song $id"
                                "duration" -> 200_000
                                "_size" -> 1_000 + id
                                "_display_name" -> "song$id.mp3"
                                "relative_path" -> "Music/"
                                "_data" -> "/storage/emulated/0/Music/song$id.mp3"
                                else -> null
                            }
                        },
                    )
                }
            }
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
    }
}
