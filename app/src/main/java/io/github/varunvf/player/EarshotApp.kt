package io.github.varunvf.player

import android.app.Application
import io.github.varunvf.player.data.AppDatabase
import io.github.varunvf.player.data.BackupRepository
import io.github.varunvf.player.data.CoverLoader
import io.github.varunvf.player.data.LibraryRepository
import io.github.varunvf.player.data.NotesRepository
import io.github.varunvf.player.data.PlaylistRepository
import io.github.varunvf.player.data.QueueRepository
import io.github.varunvf.player.data.SettingsStore
import io.github.varunvf.player.data.SmartPlaylistRepository
import io.github.varunvf.player.data.SongFile
import io.github.varunvf.player.playback.PracticeController
import io.github.varunvf.player.playback.SleepTimer
import kotlinx.coroutines.MainScope

/** Holds the app-wide singletons. Everything stays on the device. */
class EarshotApp : Application() {
    val database: AppDatabase by lazy { AppDatabase.build(this) }
    val settings: SettingsStore by lazy { SettingsStore(this) }
    val library: LibraryRepository by lazy { LibraryRepository(this, database) }
    val playlists: PlaylistRepository by lazy { PlaylistRepository(this, database) }
    val smartPlaylists: SmartPlaylistRepository by lazy { SmartPlaylistRepository(database) }
    val notes: NotesRepository by lazy { NotesRepository(this, database) }
    val backup: BackupRepository by lazy { BackupRepository(this, database, settings) }
    val queues: QueueRepository by lazy { QueueRepository(database.queueDao()) }
    val practice: PracticeController by lazy { PracticeController(database.practiceDao(), MainScope()) }
    val sleepTimer = SleepTimer()
    val songFiles: SongFile by lazy { SongFile(this) }
    val covers: CoverLoader by lazy { CoverLoader(this) }
}
