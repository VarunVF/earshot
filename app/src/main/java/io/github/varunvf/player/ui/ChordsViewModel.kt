package io.github.varunvf.player.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.chords.ChordShape
import io.github.varunvf.player.chords.ChordSheet
import io.github.varunvf.player.data.SavedChords
import io.github.varunvf.player.data.SettingsStore
import io.github.varunvf.player.data.Track
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What a song's chord sheet is, once it's been looked up. */
class FoundChords(val saved: SavedChords?) {
    /** Null if the song has none. */
    val sheet: ChordSheet? = saved?.let { ChordSheet.read(it.sheet) }
}

/** The chord sheets that the user adds to songs. */
class ChordsViewModel(app: Application) : AndroidViewModel(app) {
    private val earshot = app as EarshotApp
    private val dao = earshot.database.chordsDao()

    val size: StateFlow<Int> = earshot.settings.chordsSize.stateIn(viewModelScope, SharingStarted.Eagerly, SettingsStore.CHORDS_SIZES[1])

    fun setSize(size: Int) {
        viewModelScope.launch { earshot.settings.setChordsSize(size) }
    }

    fun of(trackId: Long): Flow<FoundChords> = dao.observe(trackId).map(::FoundChords)

    private var saving: Job? = null

    /** Changes are saved in turn, even if the user leaves the app. */
    private fun work(change: suspend () -> Unit) {
        val before = saving
        saving = earshot.scope.launch {
            before?.join()
            change()
        }
    }

    /** The song's sheet as it is, with what the user has just changed. */
    suspend fun sheetNow(trackId: Long): ChordSheet? {
        saving?.join()
        return FoundChords(dao.get(trackId)).sheet
    }

    /** Keeps a sheet, along with any shapes that the user has picked for the song. */
    fun save(trackId: Long, sheet: ChordSheet) = work {
        val before = dao.get(trackId)
        dao.save(before?.copy(sheet = sheet.write()) ?: SavedChords(trackId, sheet.write()))
    }

    /** Keeps a sheet that the user has typed or pasted. Lines that were timed before, here or in the lyrics, keep their times. */
    fun saveTyped(song: Track, sheet: ChordSheet) = work {
        val before = dao.get(song.id)
        val timed = FoundChords(before).sheet?.takeIf { it.synced }
            ?: (earshot.notes.savedLyrics(song.id).first() ?: runCatching { earshot.songFiles.lyrics(song) }.getOrNull())?.let(ChordSheet::of)
        val new = (if (timed == null) sheet else sheet.keepingTimes(timed)).write()
        dao.save(before?.copy(sheet = new) ?: SavedChords(song.id, new))
    }

    fun pickShape(trackId: Long, name: String, shape: ChordShape?) = work { dao.get(trackId)?.let { dao.save(it.withShape(name, shape)) } }

    fun hideShapes(trackId: Long, hide: Boolean) = work { dao.get(trackId)?.let { dao.save(it.copy(hidesShapes = hide)) } }

    fun remove(trackId: Long) = work { dao.delete(trackId) }
}
