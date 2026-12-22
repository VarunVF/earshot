package io.github.varunvf.player

import android.app.Application
import io.github.varunvf.player.data.AppDatabase
import io.github.varunvf.player.data.LibraryRepository
import io.github.varunvf.player.data.PlaylistRepository
import io.github.varunvf.player.data.SettingsStore

/** Holds the app-wide singletons. Everything stays on the device. */
class EarshotApp : Application() {
    val database: AppDatabase by lazy { AppDatabase.build(this) }
    val settings: SettingsStore by lazy { SettingsStore(this) }
    val library: LibraryRepository by lazy { LibraryRepository(this, database) }
    val playlists: PlaylistRepository by lazy { PlaylistRepository(this, database) }
}
