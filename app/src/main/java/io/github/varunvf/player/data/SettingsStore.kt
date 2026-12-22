package io.github.varunvf.player.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsStore(private val context: Context) {
    private val setupDoneKey = booleanPreferencesKey("setup_done")
    private val skipShortKey = booleanPreferencesKey("skip_short_clips")

    val setupDone: Flow<Boolean?> = context.dataStore.data.map { it[setupDoneKey] ?: false }
    val skipShortClips: Flow<Boolean> = context.dataStore.data.map { it[skipShortKey] ?: true }

    suspend fun setSetupDone(done: Boolean) {
        context.dataStore.edit { it[setupDoneKey] = done }
    }

    suspend fun setSkipShortClips(skip: Boolean) {
        context.dataStore.edit { it[skipShortKey] = skip }
    }
}
