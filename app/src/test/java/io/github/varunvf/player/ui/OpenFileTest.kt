package io.github.varunvf.player.ui

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.session.MediaLibraryService
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.MainActivity
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.ui.theme.EarshotTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController

/** Opening a file from another app, with the real playback service. */
@RunWith(AndroidJUnit4::class)
class OpenFileTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var vm: MainViewModel

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun openLibrary() {
        runBlocking { app.settings.setSetupDone(false) } // Settings outlast each test.
        service = Robolectric.buildService(PlaybackService::class.java).create()
        val name = ComponentName(app, PlaybackService::class.java)
        val binder = service.get().onBind(Intent(MediaLibraryService.SERVICE_INTERFACE).setComponent(name))
        shadowOf(app).setComponentNameAndServiceForBindService(name, binder)
        vm = MainViewModel(app)
        compose.setContent { EarshotTheme { EarshotRoot(vm) } }
    }

    @After
    fun close() {
        vm.player.release()
        service.destroy()
    }

    private fun file(name: String) = Uri.fromFile(File(app.cacheDir, name).apply { writeBytes(ByteArray(100)) })

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(5_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun finishSetup() = runBlocking { app.settings.setSetupDone(true) }

    @Test
    fun playsAFileFromOutsideAndSaysSo() {
        finishSetup()
        app.openRequest.value = file("Take 3.mp3")
        waitFor(hasText("This file isn't in your library", substring = true))
        compose.onNodeWithText("Take 3").assertExists()
        compose.onNodeWithText("Practice").assertDoesNotExist()
        assertNull(app.openRequest.value)

        compose.onNodeWithText("Queue").performClick()
        waitFor(hasText("Not in your library"))
    }

    @Test
    fun opensALibrarySongWithItsTools() {
        finishSetup()
        val uri = file("Tide.mp3")
        runBlocking { app.database.trackDao().insertAll(listOf(track(5, "Tide (live)", "Kavi", path = uri.path, sizeBytes = 100))) }
        app.openRequest.value = uri
        waitFor(hasText("Practice"))
        waitFor(hasContentDescription("Add to favourites"))
        assertEquals("5", vm.player.state.value.mediaId)
    }

    @Test
    fun waitsForSetup() {
        app.openRequest.value = file("Take 3.mp3")
        compose.waitUntil(5_000) { compose.waitForIdle(); vm.setupDone.value != null }
        repeat(20) { Thread.sleep(20); compose.waitForIdle() }
        assertNull(vm.player.state.value.mediaId)
        finishSetup()
        waitFor(hasText("Take 3"))
    }

    @Test
    fun saysThatAPlaylistIsNotASong() {
        finishSetup()
        app.openRequest.value = file("Gig.m3u")
        waitFor(hasText("That's a playlist", substring = true))
        assertNull(vm.player.state.value.mediaId)
    }

    @Test
    fun takesFilesFromOtherApps() {
        val uri = Uri.parse("content://files/7")
        val open = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "audio/mpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertNotNull(app.packageManager.resolveActivity(Intent(open).setPackage(app.packageName), 0))

        // Reopened from the recent apps, it doesn't play again.
        Robolectric.buildActivity(MainActivity::class.java, Intent(open).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)).create()
        assertNull(app.openRequest.value)

        Robolectric.buildActivity(MainActivity::class.java, open).create()
        assertEquals(uri, app.openRequest.value)
        // The player is given the file too, so it can go on once the screen has closed.
        val passed = generateSequence { shadowOf(app).nextStartedService }.first { it.clipData != null }
        assertEquals(uri, passed.clipData?.getItemAt(0)?.uri)
    }
}
