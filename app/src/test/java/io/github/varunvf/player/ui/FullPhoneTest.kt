package io.github.varunvf.player.ui

import android.content.ComponentName
import android.content.Intent
import androidx.media3.session.MediaLibraryService
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.chords.ChordLine
import io.github.varunvf.player.chords.ChordSheet
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PlaybackService
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLooper

/** What the user hears about when there's no room left on the phone. Without this, the app closes. */
@RunWith(AndroidJUnit4::class)
class FullPhoneTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var vm: MainViewModel

    @Before
    fun fill() {
        runBlocking { app.database.trackDao().insertAll(listOf(track(1, "Tide"))) }
        service = Robolectric.buildService(PlaybackService::class.java).create()
        val name = ComponentName(app, PlaybackService::class.java)
        val binder = service.get().onBind(Intent(MediaLibraryService.SERVICE_INTERFACE).setComponent(name))
        shadowOf(app).setComponentNameAndServiceForBindService(name, binder)
        vm = MainViewModel(app)
        val db = app.database.openHelper.writableDatabase
        for (table in listOf("playlists", "notes", "chord_sheets", "tracks")) for (change in listOf("INSERT", "UPDATE")) {
            db.execSQL("CREATE TRIGGER full_${table}_$change BEFORE $change ON $table BEGIN SELECT RAISE(ABORT, 'full'); END")
        }
    }

    @After
    fun close() {
        vm.player.release()
        service.destroy()
    }

    private fun saysSoAfter(change: () -> Unit) {
        vm.message = null
        change()
        repeat(200) {
            ShadowLooper.idleMainLooper()
            if (vm.message != null) return assertEquals("Couldn't save that. Your phone may be full", vm.message)
            Thread.sleep(20)
        }
        throw AssertionError("It said nothing")
    }

    @Test
    fun saysThatSomethingCouldNotBeSaved() {
        saysSoAfter { vm.createPlaylist("Evening") }
        saysSoAfter { vm.saveNote(Note(trackId = 1, positionMs = null, text = "Slower", createdAt = 1)) }
        saysSoAfter { vm.toggleFavourite(track(1, "Tide")) }
        // The rest of the app's work goes on.
        app.database.openHelper.writableDatabase.execSQL("DROP TRIGGER full_playlists_INSERT")
        var made: Long? = null
        vm.message = null
        vm.createPlaylist("Evening") { made = it }
        repeat(200) { if (made == null) { ShadowLooper.idleMainLooper(); Thread.sleep(20) } }
        assertEquals(listOf("Evening"), runBlocking { app.database.playlistDao().getAll() }.map { it.name })
        assertNull(vm.message)
    }

    @Test
    fun aChordSheetThatCouldNotBeSavedDoesNotStopTheNextOne() {
        val chords = ChordsViewModel(app)
        val high = ChordSheet(listOf(ChordLine(null, "High tide")))
        saysSoAfter { chords.save(1, ChordSheet(listOf(ChordLine(null, "Low tide")))) }
        app.database.openHelper.writableDatabase.execSQL("DROP TRIGGER full_chord_sheets_INSERT")
        chords.save(1, high)
        val sheet = runBlocking {
            repeat(200) { if (app.database.chordsDao().get(1) == null) { ShadowLooper.idleMainLooper(); Thread.sleep(20) } }
            app.database.chordsDao().get(1)?.sheet
        }
        assertEquals(high.write(), sheet)
    }

    @Test
    fun anImportThatCouldNotBeSavedCanBeTriedAgain() {
        fun until(done: () -> Boolean) {
            repeat(200) { if (!done()) { ShadowLooper.idleMainLooper(); Thread.sleep(20) } }
            assertTrue("Took too long", done())
        }
        vm.scan()
        until { vm.folders != null && !vm.scanning }
        vm.checkForNewMusic()
        until { vm.review != null && !vm.checking }
        app.database.openHelper.writableDatabase.execSQL("DROP TABLE folders")
        var done = false
        saysSoAfter { vm.importFolders(emptySet()) { done = true } }
        assertFalse(vm.importing)
        saysSoAfter { vm.applyReview(emptySet()) { done = true } }
        assertFalse(vm.importing)
        assertNotNull(vm.review)
        assertFalse(done)
    }
}
