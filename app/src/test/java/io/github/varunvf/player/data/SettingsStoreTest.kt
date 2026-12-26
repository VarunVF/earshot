package io.github.varunvf.player.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val key = booleanPreferencesKey("setup_done")

    @Test
    fun `a damaged file starts the settings again`() = runBlocking {
        fun damaged(name: String) = File(folder.root, "$name.preferences_pb").apply { writeBytes(ByteArray(40) { 0x7f }) }
        val plain = PreferenceDataStoreFactory.create { damaged("plain") }
        assertThrows(CorruptionException::class.java) { runBlocking { plain.data.first() } }

        val settings = PreferenceDataStoreFactory.create(startAgainIfDamaged) { damaged("settings") }
        assertEquals(emptyMap<Any, Any>(), settings.data.first().asMap())
        settings.edit { it[key] = true }
        assertEquals(true, settings.data.first()[key])
    }
}
