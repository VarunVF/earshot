package io.github.varunvf.player

import android.app.Application
import android.net.Uri
import androidx.media3.common.Player
import io.github.varunvf.player.data.AppDatabase
import io.github.varunvf.player.data.AutoBackup
import io.github.varunvf.player.data.BackupRepository
import io.github.varunvf.player.data.CoverLoader
import io.github.varunvf.player.data.CustomCovers
import io.github.varunvf.player.data.LibraryRepository
import io.github.varunvf.player.data.NotesRepository
import io.github.varunvf.player.data.PlaylistRepository
import io.github.varunvf.player.data.QueueRepository
import io.github.varunvf.player.data.SettingsStore
import io.github.varunvf.player.data.SmartPlaylistRepository
import io.github.varunvf.player.data.SongFile
import io.github.varunvf.player.data.SongEditor
import io.github.varunvf.player.data.WaveformLoader
import io.github.varunvf.player.playback.Equaliser
import io.github.varunvf.player.playback.Metronome
import io.github.varunvf.player.playback.PedalAction
import io.github.varunvf.player.playback.PracticeController
import io.github.varunvf.player.playback.ReferenceTone
import io.github.varunvf.player.playback.SaveProblems
import io.github.varunvf.player.playback.SleepTimer
import io.github.varunvf.player.score.ScoreShelf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.plus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** Holds the app-wide singletons. Earshot never goes online. */
class EarshotApp : Application() {
    val database: AppDatabase by lazy { AppDatabase.build(this) { isOnNewPhone.value = true } }

    /** Set when Android has brought the library from another phone, until the user is asked to find its songs here. */
    val isOnNewPhone = MutableStateFlow(false)

    /** A widget or headset can open the library first, so until this is called Earshot remembers to ask, even once it's closed. */
    fun askedToFindSongs() {
        isOnNewPhone.value = false
        AppDatabase.songsToFind(this).delete()
    }

    val settings: SettingsStore by lazy { SettingsStore(this) }
    val library: LibraryRepository by lazy { LibraryRepository(this, database) }
    val playlists: PlaylistRepository by lazy { PlaylistRepository(this, database) }
    val smartPlaylists: SmartPlaylistRepository by lazy { SmartPlaylistRepository(database) }
    val notes: NotesRepository by lazy { NotesRepository(this, database) }
    val backup: BackupRepository by lazy { BackupRepository(this, database, settings, customCovers, scores) }
    val autoBackup: AutoBackup by lazy { AutoBackup(this, backup, settings) }
    val queues: QueueRepository by lazy { QueueRepository(database.queueDao()) }
    val practice: PracticeController by lazy {
        PracticeController(
            database.practiceDao(),
            scope,
            taggedBpm = { id -> database.trackDao().get(id)?.let { songFiles.tempoAndKey(it) }?.bpm },
            onsets = { id -> database.trackDao().get(id)?.let { waveforms.onsets(it) } },
        )
    }
    val referenceTone = ReferenceTone()
    val metronome: Metronome by lazy { Metronome(this) }
    val sleepTimer = SleepTimer()
    val equaliser = Equaliser()
    val songEditor: SongEditor by lazy { SongEditor(database) }

    /** Tells the screens when something couldn't be saved. */
    val saveProblems = SaveProblems()

    /** For work that should finish even if a screen or the player closes. Runs on the main thread. */
    val scope: CoroutineScope = MainScope() + saveProblems

    /** Whether stage mode is open. */
    val onStage = MutableStateFlow(false)

    /** Headset buttons pressed in stage mode that have been given another job. */
    val stageActions = MutableSharedFlow<PedalAction>(extraBufferCapacity = 4)

    /** Titles of songs that the player couldn't play. It goes straight on to the next, so it says so here. */
    val unplayable = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** What a voice assistant asked for, until it's playing. Empty means anything. */
    val playRequest = MutableStateFlow<String?>(null)

    /** A file that another app has asked Earshot to open, until it's playing. */
    val openRequest = MutableStateFlow<Uri?>(null)

    /** The player, while the playback service is running. Use it on the main thread. */
    var livePlayer: Player? = null
    val songFiles: SongFile by lazy { SongFile(this) }
    val waveforms: WaveformLoader by lazy { WaveformLoader(this) }
    val covers: CoverLoader by lazy { CoverLoader(this, customCovers) }
    val scores: ScoreShelf by lazy { ScoreShelf(this, database.scoreDao(), database.tuningDao()) }
    val customCovers: CustomCovers by lazy { CustomCovers(this, database.trackDao()) }
}
