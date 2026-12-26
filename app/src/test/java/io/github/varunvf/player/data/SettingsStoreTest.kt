package io.github.varunvf.player.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

// Android keeps one of these for as long as the app runs, so the test opens its own.
private val Context.settings by settingsFile()
private val Context.plain by preferencesDataStore("plain")

@RunWith(AndroidJUnit4::class)
class SettingsStoreTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val setupDone = booleanPreferencesKey("setup_done")
    private val wallpaperColours = booleanPreferencesKey("wallpaper_colours")

    private fun damage(name: String) = context.preferencesDataStoreFile(name).run {
        parentFile!!.mkdirs()
        writeBytes(ByteArray(40) { 0x7f })
    }

    @Test
    fun `a damaged file starts the settings again without going back to setup`() {
        damage("plain")
        assertThrows(CorruptionException::class.java) { runBlocking { context.plain.data.first() } }

        damage("settings")
        runBlocking {
            assertEquals(preferencesOf(setupDone to true), context.settings.data.first())
            context.settings.edit { it[wallpaperColours] = true }
            assertEquals(preferencesOf(setupDone to true, wallpaperColours to true), context.settings.data.first())
        }
    }

    @Test
    fun `a backup can't bring numbers that nothing can use`() = runBlocking {
        val settings = SettingsStore(context)
        settings.import(JSONObject().put("tuning_a_hz", 0).put("resume_from_minutes", -5).put("chords_text_size", 23))
        assertEquals(listOf(440, 20, 23), listOf(settings.tuningHz.first(), settings.resumeFromMinutes.first(), settings.chordsSize.first()))
        settings.import(JSONObject().put("chords_text_size", 18)) // Other tests use the same file.
    }
}
