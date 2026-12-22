package io.github.varunvf.player.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.FolderSummary
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.playback.PlayerConnection
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val earshot = app as EarshotApp
    private val library = earshot.library
    private val settings = earshot.settings

    val player = PlayerConnection(app)

    val tracks: StateFlow<List<Track>> =
        library.allTracks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val setupDone: StateFlow<Boolean?> =
        settings.setupDone.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val skipShortClips: StateFlow<Boolean> =
        settings.skipShortClips.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    var folders by mutableStateOf<List<FolderSummary>?>(null)
        private set
    var scanning by mutableStateOf(false)
        private set
    var importing by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    fun scan() {
        if (scanning) return
        viewModelScope.launch {
            scanning = true
            folders = runCatching { library.scanDevice() }.getOrElse { emptyList() }
            scanning = false
        }
    }

    fun importFolders(chosen: Set<String>, onDone: () -> Unit) {
        val all = folders?.map { it.path } ?: return
        viewModelScope.launch {
            importing = true
            val count = library.importFolders(chosen, all, skipShortClips.value)
            importing = false
            message = "$count songs in your library from scanned folders"
            onDone()
        }
    }

    fun addFiles(uris: List<Uri>) {
        viewModelScope.launch {
            val added = library.addPickedFiles(uris)
            val skipped = uris.size - added
            message = buildString {
                append(if (added == 1) "Added 1 file" else "Added $added files")
                if (skipped > 0) append(". $skipped couldn't be read as audio or were already added")
            }
        }
    }

    fun toggleFavourite(track: Track) {
        viewModelScope.launch { library.setFavourite(track.id, !track.favourite) }
    }

    fun setSkipShortClips(skip: Boolean) {
        viewModelScope.launch { settings.setSkipShortClips(skip) }
    }

    fun finishSetup() {
        viewModelScope.launch { settings.setSetupDone(true) }
    }

    override fun onCleared() {
        player.release()
    }
}
