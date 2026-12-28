package io.github.varunvf.player.ui

import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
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
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.FolderChoice
import io.github.varunvf.player.data.FolderProvider
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.ui.theme.EarshotTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
            app.settings.setAutoBackup(null)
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

    @Test
    fun showsHowAutomaticBackupsAreGoing() {
        val storage = FolderProvider(File(app.filesDir, "Earshot"))
        storage.register(app)
        waitFor("Automatic backups")
        compose.onNodeWithText("Backup folder").assertDoesNotExist()

        runBlocking { app.autoBackup.turnOn(FolderProvider.TREE) }
        waitFor("Documents/Earshot. Keeps the last 5")
        waitFor("Last backup: just now")
        compose.onNodeWithContentDescription("Backup failed").assertDoesNotExist()

        storage.folder.deleteRecursively()
        compose.onNodeWithText("Last backup: just now").performScrollTo().performClick()
        waitFor("The last backup failed")
        compose.onNodeWithContentDescription("Backup failed", useUnmergedTree = true).assertExists()

        compose.onNodeWithText("Automatic backups").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("The last backup failed").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun sharesABackup() {
        compose.onNodeWithText("Share a backup").performScrollTo().performClick()
        var chooser: Intent? = null
        compose.waitUntil(10_000) {
            // The backup is offered once the screen has been drawn with it.
            compose.waitForIdle()
            shadowOf(app).nextStartedActivity?.also { chooser = it } != null
        }
        val send = checkNotNull(IntentCompat.getParcelableExtra(checkNotNull(chooser), Intent.EXTRA_INTENT, Intent::class.java))
        val file = checkNotNull(IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java))
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        runBlocking { app.backup.check(file) }
    }

    @Test
    fun opensGitHubInTheBrowser() {
        for ((row, address) in listOf(
            "Latest release" to "https://github.com/VarunVF/earshot/releases/latest",
            "Source code" to "https://github.com/VarunVF/earshot",
        )) {
            compose.onNodeWithText(row).performScrollTo().performClick()
            compose.waitForIdle()
            val opened = checkNotNull(shadowOf(app).nextStartedActivity)
            assertEquals(Intent.ACTION_VIEW, opened.action)
            assertEquals(address, opened.dataString)
        }
    }

    @Test
    fun saysWhereToLookWithoutABrowser() {
        shadowOf(app).checkActivities(true)
        compose.onNodeWithText("Latest release").performScrollTo().performClick()
        waitFor("There's no browser to open github.com/VarunVF/earshot/releases/latest")
    }
}

/** Stands in for Android's list of the audio files on the phone. */
internal class TwoSongs : ContentProvider() {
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
