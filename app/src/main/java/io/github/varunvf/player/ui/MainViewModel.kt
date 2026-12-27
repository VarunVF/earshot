package io.github.varunvf.player.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.PlayerWidget
import io.github.varunvf.player.data.AudioFormat
import io.github.varunvf.player.data.AutoBackupState
import io.github.varunvf.player.data.BackupRepository
import io.github.varunvf.player.data.FilledSmartPlaylist
import io.github.varunvf.player.data.FolderSummary
import io.github.varunvf.player.data.GroupKind
import io.github.varunvf.player.data.GroupSort
import io.github.varunvf.player.data.HeardTrack
import io.github.varunvf.player.data.ImportedPlaylist
import io.github.varunvf.player.data.LibraryViews
import io.github.varunvf.player.data.Lyrics
import io.github.varunvf.player.data.NotABackupException
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.PlaylistRepository
import io.github.varunvf.player.data.PlaylistSummary
import io.github.varunvf.player.data.PlaylistTrack
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.QueueSummary
import io.github.varunvf.player.data.RemovedFile
import io.github.varunvf.player.data.SavedLyrics
import io.github.varunvf.player.data.ScanReview
import io.github.varunvf.player.data.Section
import io.github.varunvf.player.data.SettingsStore
import io.github.varunvf.player.data.SmartRules
import io.github.varunvf.player.data.SongDetails
import io.github.varunvf.player.data.SongShape
import io.github.varunvf.player.data.SongSort
import io.github.varunvf.player.data.SongTuning
import io.github.varunvf.player.data.SortOrder
import io.github.varunvf.player.data.TempoAndKey
import io.github.varunvf.player.data.TooManyFilesException
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.TrackGroup
import io.github.varunvf.player.data.YearReview
import io.github.varunvf.player.playback.EqualiserSettings
import io.github.varunvf.player.playback.GainMode
import io.github.varunvf.player.playback.HeadsetButton
import io.github.varunvf.player.playback.LibraryBrowser
import io.github.varunvf.player.playback.MetronomeSettings
import io.github.varunvf.player.playback.Pedal
import io.github.varunvf.player.playback.PedalAction
import io.github.varunvf.player.playback.PlayerConnection
import io.github.varunvf.player.playback.StageOptions
import io.github.varunvf.player.playback.trySave
import io.github.varunvf.player.score.HasScoreException
import io.github.varunvf.player.score.LoneScores
import io.github.varunvf.player.score.LostScoreException
import io.github.varunvf.player.score.ScoreShelf.Companion.isPaged
import io.github.varunvf.player.tuner.TunerSettings
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class MainViewModel(app: Application) : EarshotViewModel(app) {
    private val earshot = app as EarshotApp
    private val library = earshot.library
    private val playlistStore = earshot.playlists
    private val settings = earshot.settings

    val practice = earshot.practice
    val sleepTimer = earshot.sleepTimer
    val player = PlayerConnection(app, earshot.queues, practice, viewModelScope)

    val tracks: StateFlow<List<Track>> =
        library.allTracks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val songs: StateFlow<Sorted<SongSort, Track>> =
        combine(library.allTracks, settings.songSort) { tracks, order ->
            Sorted(order, LibraryViews.sortSongs(tracks, order))
        }.inBackground(SongSort.Title)

    /** Every score, with or without a song. Null until they've been read. */
    val scores: StateFlow<Sorted<SongSort, ScoreEntry>?> =
        combine(library.allTracks, earshot.database.scoreDao().observeAll(), settings.scoreSort) { tracks, scores, order ->
            val files = scores.associate { it.trackId to it.file }
            Sorted(order, sortScores(tracks.mapNotNull { track -> files[track.id]?.let { ScoreEntry(track, it, earshot.scores.kindOf(it)) } }, order))
        }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setScoreSort(order: SortOrder<SongSort>) {
        viewModelScope.launch { settings.setScoreSort(order) }
    }

    suspend fun countParts(file: String): Int? = earshot.scores.countParts(file)

    private val groups = GroupKind.entries.associateWith { kind ->
        val grouped = library.allTracks.map { all ->
            val it = all.filterNot { track -> track.isScoreOnly }
            when (kind) {
                GroupKind.Albums -> LibraryViews.albums(it)
                GroupKind.Artists -> LibraryViews.artists(it)
                GroupKind.Genres -> LibraryViews.genres(it)
                GroupKind.Folders -> LibraryViews.folders(it)
            }
        }
        combine(grouped, settings.groupSort(kind)) { groups, order ->
            Sorted(order, LibraryViews.sortGroups(groups, order))
        }.inBackground(GroupSort.Name)
    }

    fun groups(kind: GroupKind): StateFlow<Sorted<GroupSort, TrackGroup>> = groups.getValue(kind)

    /** Null until the playlists have been read, so "no playlists" isn't shown too early. */
    val playlists: StateFlow<List<PlaylistSummary>?> =
        playlistStore.all.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val smartPlaylists: StateFlow<List<FilledSmartPlaylist>?> =
        earshot.smartPlaylists.all.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val readyMadePlaylists: StateFlow<List<FilledSmartPlaylist>?> =
        earshot.smartPlaylists.readyMade.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The song that's playing, as the library has it. */
    val currentTrack: StateFlow<Track?> =
        combine(player.state.map { it.mediaId }.distinctUntilChanged(), library.allTracks) { id, tracks ->
            tracks.firstOrNull { it.id.toString() == id }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun playlistTracks(id: Long): Flow<List<PlaylistTrack>> = playlistStore.tracksIn(id)

    val setupDone: StateFlow<Boolean?> =
        settings.setupDone.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val skipShortClips: StateFlow<Boolean> =
        settings.skipShortClips.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val checkOnOpen: StateFlow<Boolean> =
        settings.checkOnOpen.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** After the first import, a scan reviews only what's new instead of listing every folder. */
    val hasChosenFolders: StateFlow<Boolean> =
        library.hasChosenFolders.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    var folders by mutableStateOf<List<FolderSummary>?>(null)
        private set
    var scanning by mutableStateOf(false)
        private set
    var importing by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    /** Takes back what a message says was done. Only for that message, so a later one can't offer it. */
    private var undo: Undo? = null

    /** [label] is what its button says. */
    class Undo(val message: String, val label: String = "Undo", val action: () -> Unit)

    fun undoFor(message: String): Undo? = undo?.takeIf { it.message == message }

    /** What the last check for new music found, until the user acts on it. */
    var review by mutableStateOf<ScanReview?>(null)
        private set
    var checking by mutableStateOf(false)
        private set

    /**
     * The files or folders that the user ticked (true) or unticked. Turning the phone looks for files again, so only the
     * changes are kept, and what's suggested may be different then. It's here as there can be too many for Android to save.
     */
    class Ticks {
        var changes by mutableStateOf(emptyMap<String, Boolean>())
    }

    val fileTicks = Ticks()
    val folderTicks = Ticks()

    /** New files to mention at the top of the library. */
    var newFileCount by mutableIntStateOf(0)
        private set

    /** How many new files the last check found, even if the user hid the offer in the library. */
    var newFilesFound by mutableIntStateOf(0)
        private set
    private var checkedOnOpen = false

    /** Songs waiting for the user to pick a playlist for them. */
    var addingToPlaylist by mutableStateOf<List<Track>?>(null)
    var importedPlaylist by mutableStateOf<ImportedPlaylist?>(null)

    /** A song that the user is choosing a cover for. */
    var changingCover by mutableStateOf<Track?>(null)

    /** A note to write or change. One without an id is new. */
    var openingNote by mutableStateOf<Note?>(null)

    /** A song whose info screen should open. */
    var openingInfo by mutableStateOf<Long?>(null)

    /** Set to open the player. */
    var openingPlayer by mutableStateOf(false)

    /** Set to open the player with its practice tools. */
    var openingPractice by mutableStateOf(false)

    /** The song whose score is about to open. */
    var openingScore by mutableStateOf<Long?>(null)

    fun openScore(track: Track) {
        player.prepareSong(track)
        openingScore = track.id
    }

    /** A score without a recording that the user is about to choose one for. */
    var openingRecordings by mutableStateOf<Long?>(null)

    /** Reading a new score. */
    var addingScore by mutableStateOf(false)
        private set

    /** A PDF or pictures that have just been added without a song. Only the user can say how fast they go, so their screen asks. */
    var settingClicksOf by mutableStateOf<Long?>(null)

    fun addScore(uri: Uri) = addScore(NOT_A_SCORE) { earshot.loneScores.add(uri) }

    fun addScore(pictures: List<Uri>, name: String) = addScore(NOT_A_SCORE) { earshot.loneScores.add(pictures, name) }

    fun addScore(text: String, name: String) = addScore(NO_TAB) { earshot.loneScores.add(text, name) }

    /** Adds a score that has no song, and opens it. */
    private fun addScore(problem: String, add: suspend () -> LoneScores.Added) {
        if (addingScore) return
        viewModelScope.launch {
            addingScore = true
            try {
                val added = add()
                if (added.hasClicks) settingClicksOf = added.track.id
                openScore(added.track)
                if (added.skipped.isNotEmpty()) message = "Some lines were left out. To fix them, open the menu and choose Edit this tab"
                if (added.hasClicks && added.track.sizeBytes > BackupRepository.MAX_PAGED_BYTES) message = tooBigForBackups(hasClicks = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = scoreProblem(e, problem)
            } catch (e: OutOfMemoryError) {
                message = scoreProblem(e, problem)
            } finally {
                addingScore = false
            }
        }
    }

    /** Listening to a song, to line a score up with it. */
    var addingRecording by mutableStateOf(false)
        private set

    private var recordingJob: Job? = null

    /** The song that a score without a recording has just gone to, whose score is about to open. */
    var openingMovedScore by mutableStateOf<Long?>(null)

    /** Uses a file from the phone, which joins the library if it isn't there. */
    fun addRecording(scoreId: Long, uri: Uri) = addRecording(scoreId) {
        suspend fun inLibrary() = library.songAt(uri)?.takeIf { !it.isOutside }
        inLibrary() ?: run {
            library.addPickedFiles(listOf(uri))
            // A song that was removed comes back under the address that it had, which can be another one.
            earshot.database.trackDao().getByUri(uri.toString()) ?: inLibrary()
        }
    }

    fun addRecording(scoreId: Long, song: Track) = addRecording(scoreId) { song }

    /** For when the user leaves while Earshot listens. The song only gets the score after that, and then this does nothing. */
    fun stopAddingRecording() {
        recordingJob?.cancel()
        addingRecording = false
    }

    /** Gives a score without a recording to a song, then opens it there. */
    private fun addRecording(scoreId: Long, find: suspend () -> Track?) {
        if (addingRecording) return
        addingRecording = true
        val before = recordingJob
        recordingJob = viewModelScope.launch {
            try {
                // One that was stopped can take a while to end, and two at once could take too much memory.
                before?.join()
                val score = earshot.database.trackDao().get(scoreId)?.takeIf { !it.isRemoved } ?: return@launch
                val song = find()
                if (song == null) {
                    message = "Earshot can't play that file"
                    return@launch
                }
                val isPaged = earshot.database.scoreDao().get(scoreId)?.isPaged == true
                val linedUp = earshot.loneScores.addRecording(score, song)
                // Nothing from here on can be cancelled, as the song has the score.
                player.removeSongs(setOf(scoreId))
                player.prepareSong(song)
                openingMovedScore = song.id
                message = if (linedUp) "Lined up with the song. Check that the line is on the beat"
                else if (isPaged) "To turn the pages in time with the song, open the menu and choose Page turns"
                else "Earshot couldn't match this to the song. To line it up by hand, open the menu"
            } catch (e: CancellationException) {
                throw e
            } catch (_: HasScoreException) {
                message = "That song already has a score. Remove it first, or choose another song"
            } catch (_: LostScoreException) {
                message = "This score's file isn't on this phone. Open the score to choose it again"
            } catch (_: TooManyFilesException) {
                message = "Android won't let Earshot keep any more files that are picked one by one. Add the song's folder instead"
            } catch (_: Exception) {
                message = "Earshot couldn't add the recording"
            } finally {
                if (recordingJob == currentCoroutineContext()[Job]) addingRecording = false
            }
        }
    }

    /** The song whose chord sheet is about to open. */
    var openingChords by mutableStateOf<Long?>(null)

    /** Set after a restore, to look for the files of the songs it brought back. */
    var findingRestoredSongs by mutableStateOf(false)

    init {
        viewModelScope.launch { earshot.customCovers.deleteUnused() }
        viewModelScope.launch { earshot.scores.deleteUnused() }
        earshot.scope.launch { earshot.autoBackup.catchUp() }
        viewModelScope.launch {
            earshot.playRequest.filterNotNull().collect { query ->
                player.awaitConnection()
                earshot.playRequest.value = null
                val found = LibraryBrowser(earshot.database).selectBySearch(query)
                if (found == null) message = "Nothing in your library matches “$query”"
                else player.playTracks(found.tracks, found.index, found.name)
            }
        }
        viewModelScope.launch {
            earshot.isOnNewPhone.collect {
                if (!it) return@collect
                findingRestoredSongs = true
                earshot.askedToFindSongs()
            }
        }
        viewModelScope.launch {
            combine(library.allTracks, player.queue) { tracks, _ -> tracks }.collect(player::useFoundFiles)
        }
        viewModelScope.launch {
            earshot.openRequest.filterNotNull().collectLatest { uri ->
                setupDone.first { it == true } // Until then, there's no player on the screen to stop it with.
                player.awaitConnection()
                val song = library.songAt(uri)
                earshot.openRequest.compareAndSet(uri, null)
                when {
                    song == null -> message = "That's a playlist. To add it, open Playlists and choose “Import M3U”"
                    song.isOutside -> player.playOutside(song)
                    else -> player.playTracks(listOf(song), 0, song.title)
                }
                if (song != null) openingPlayer = true
            }
        }
        viewModelScope.launch {
            earshot.saveProblems.happened.collect { message = "Couldn't save that. Your phone may be full" }
        }
        viewModelScope.launch {
            earshot.queues.kept.collect { message = "Kept your queue “$it”. It's under Queue" }
        }
        viewModelScope.launch {
            earshot.unplayable.collect {
                val why = when {
                    it.isScore -> "Its score may be missing, or your phone may be full"
                    player.state.value.outside == null -> "Its file may have been moved or deleted"
                    else -> "Earshot may not know this kind of file"
                }
                message = "Couldn't play ${it.title}. $why"
            }
        }
    }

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
            val count = try {
                library.importFolders(chosen, all.toSet(), skipShortClips.value)
            } finally {
                importing = false
            }
            // Folders that were turned off take their songs out of the queue too.
            val left = library.allTracks.first().mapTo(HashSet()) { it.id }
            player.removeSongs(player.queue.value.filterTo(HashSet()) { it != PlayerConnection.OUTSIDE_ID && it !in left })
            // The import read every file's details, so there's nothing left to fill in.
            trySave { settings.setTrackDetailsFilled() }
            clearReview()
            message = "${songCount(count)} in your library from scanned folders"
            onDone()
        }
    }

    /** How many songs an import would take out of the library, and so out of playlists. */
    suspend fun countRemovedBy(chosen: Set<String>): Int =
        library.countRemovedBy(chosen, folders.orEmpty().map { it.path }.toSet(), skipShortClips.value)

    /** Looks for new, moved and missing files, for the user to review. */
    fun checkForNewMusic() {
        if (checking) return
        viewModelScope.launch {
            checking = true
            runCatching { library.checkForChanges(settings.skipShortClips.first()) }
                .onSuccess {
                    review = it
                    newFilesFound = it.newFiles.size
                    trySave { settings.setTrackDetailsFilled() }
                }
                .onFailure { message = "Couldn't look for new music" }
            checking = false
        }
    }

    /**
     * Once per launch, for people who have already scanned: looks for new files so the library
     * can offer them. Also fills in track numbers and paths for songs imported by 0.1.0.
     */
    fun checkOnOpen() {
        if (checkedOnOpen || !AudioPermission.granted(earshot)) return
        checkedOnOpen = true
        viewModelScope.launch {
            if (!settings.trackDetailsFilled()) runCatching { library.fillPickedGenres() }
            if (!library.hasChosenFolders.first()) return@launch
            val offerNew = settings.checkOnOpen.first()
            if (!offerNew && settings.trackDetailsFilled()) return@launch
            val found = runCatching { library.checkForChanges(settings.skipShortClips.first()) }.getOrNull() ?: return@launch
            trySave { settings.setTrackDetailsFilled() }
            if (offerNew) {
                newFilesFound = found.newFiles.size
                val dismissedUntil = settings.newFilesDismissedUntil()
                newFileCount = if (found.newFiles.any { it.dateAddedSec > dismissedUntil }) found.newFiles.size else 0
            }
        }
    }

    /** Hides the offer until files newer than these turn up. */
    fun dismissNewFiles() {
        newFileCount = 0
        viewModelScope.launch { settings.dismissNewFilesUntil(System.currentTimeMillis() / 1000) }
    }

    fun applyReview(chosenUris: Set<String>, onDone: () -> Unit) {
        val current = review ?: return
        viewModelScope.launch {
            importing = true
            val added = try {
                library.applyReview(current, chosenUris)
            } finally {
                importing = false
            }
            clearReview()
            message = if (added == 0) "Nothing added" else "Added ${songCount(added)}"
            onDone()
        }
    }

    fun removeMissing() {
        val current = review ?: return
        viewModelScope.launch {
            player.removeSongs(current.missing.mapTo(HashSet()) { it.id })
            library.removeMissing(current.missing.map { it.id })
            review = current.copy(missing = emptyList())
            message = "Removed ${songCount(current.missing.size)}"
        }
    }

    val removedTracks: StateFlow<List<Track>> =
        library.removedTracks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Takes songs out of the library, but not off the phone. */
    fun removeFromLibrary(tracks: List<Track>) {
        val ids = tracks.map { it.id }
        player.removeSongs(ids.toSet())
        viewModelScope.launch {
            library.removeTracks(ids)
            val alone = tracks.all { it.isScoreOnly }
            val text = tracks.singleOrNull()?.let { "Removed “${it.title}”" + if (alone) "" else ". Its file is still on your phone" }
                ?: ("Removed ${songCount(tracks.size)}" + if (alone) "" else ". The files are still on your phone")
            undo = Undo(text) { bringBack(tracks) }
            message = text
        }
    }

    fun bringBack(tracks: List<Track>) {
        viewModelScope.launch { library.bringBack(tracks.map { it.id }) }
    }

    private fun bringBackFrom(removed: List<RemovedFile>) {
        viewModelScope.launch { message = "Brought back ${songCount(library.bringBackFrom(removed))}" }
    }

    private fun clearReview() {
        review = null
        newFileCount = 0
        newFilesFound = 0
    }

    fun addFiles(uris: List<Uri>) {
        viewModelScope.launch {
            val added = try {
                library.addPickedFiles(uris)
            } catch (e: TooManyFilesException) {
                message = "Android only lets Earshot keep ${e.most} files that are picked one by one. Add their folder instead"
                return@launch
            }
            val skipped = uris.size - added
            message = buildString {
                append(if (added == 1) "Added 1 file" else "Added $added files")
                if (skipped > 0) append(". $skipped couldn't be read as audio or were already added")
            }
        }
    }

    fun addFolder(tree: Uri) {
        viewModelScope.launch {
            message = "Looking through that folder…"
            message = runCatching { library.addPickedFolder(tree) }.fold(
                { (added, removed) ->
                    val text = if (added == 0) "No new songs in that folder" else "Added ${songCount(added)}"
                    if (removed.isEmpty()) return@fold text
                    val leftOut = if (removed.size == 1) "1 you removed was left out" else "${"%,d".format(removed.size)} you removed were left out"
                    "$text. $leftOut".also { undo = Undo(it, "Bring back") { bringBackFrom(removed) } }
                },
                { "Couldn't read that folder" },
            )
        }
    }

    fun setFavourites(tracks: List<Track>, on: Boolean) {
        viewModelScope.launch { tracks.filter { it.favourite != on }.forEach { library.setFavourite(it.id, on) } }
    }

    fun toggleFavourite(track: Track) {
        viewModelScope.launch { library.setFavourite(track.id, !track.favourite) }
    }

    /** Makes [image] the song's cover, or goes back to its usual one if that's null. */
    fun setCover(trackId: Long, image: Uri?) {
        viewModelScope.launch {
            runCatching { earshot.customCovers.run { if (image == null) remove(trackId) else set(trackId, image) } }
                .onSuccess { track ->
                    track?.let(player::showChanges)
                    PlayerWidget.refresh(earshot)
                }
                .onFailure { message = "Couldn't use that image" }
        }
    }

    fun createPlaylist(name: String, tracks: List<Track> = emptyList(), onCreated: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = playlistStore.create(name, tracks.map { it.id })
            if (tracks.isNotEmpty()) message = "Added ${songCount(tracks.size)} to ${name.trim()}"
            onCreated(id)
        }
    }

    fun addToPlaylist(playlistId: Long, name: String, tracks: List<Track>) {
        viewModelScope.launch {
            val added = playlistStore.add(playlistId, tracks.map { it.id })
            val already = tracks.size - added
            message = when {
                added == 0 && already == 1 -> "Already in $name"
                added == 0 -> "All of these are already in $name"
                already > 0 -> "Added ${songCount(added)} to $name. $already already there"
                else -> "Added ${songCount(added)} to $name"
            }
        }
    }

    fun renamePlaylist(id: Long, name: String) {
        viewModelScope.launch { playlistStore.rename(id, name) }
    }

    fun deletePlaylist(id: Long) {
        viewModelScope.launch { playlistStore.delete(id) }
    }

    fun removeFromPlaylist(vararg entryIds: Long) {
        viewModelScope.launch { entryIds.forEach { playlistStore.removeEntry(it) } }
    }

    fun reorderPlaylist(entryIds: List<Long>) {
        viewModelScope.launch { playlistStore.reorder(entryIds) }
    }

    fun importPlaylist(uri: Uri) {
        viewModelScope.launch {
            runCatching { playlistStore.importM3u(uri) }
                .onSuccess {
                    when {
                        it.playlistId == null && it.notFound.isEmpty() -> message = "That file isn't an M3U playlist"
                        it.notFound.isEmpty() -> message = "Imported ${it.name}, ${songCount(it.matched)}"
                        else -> importedPlaylist = it // Show which songs are missing.
                    }
                }
                .onFailure { message = "Couldn't read that file as a playlist" }
        }
    }

    /** Reads the playlist itself, as Android can close Earshot while the user picks a place, and the screen starts empty then. */
    fun exportPlaylist(id: Long, uri: Uri) {
        viewModelScope.launch {
            val name = playlists.filterNotNull().first().firstOrNull { it.id == id }?.name ?: return@launch
            message = runCatching { playlistStore.exportM3u(name, playlistTracks(id).first().map { it.track }, uri) }
                .fold(
                    { scores ->
                        "Saved $name" + when (scores) {
                            0 -> ""
                            1 -> ". 1 score was left out, as it has no recording"
                            else -> ". $scores scores were left out, as they have no recordings"
                        }
                    },
                    { "Couldn't save the playlist there" },
                )
        }
    }

    fun saveSmartPlaylist(id: Long, name: String, rules: SmartRules) {
        viewModelScope.launch { earshot.smartPlaylists.save(id, name, rules) }
    }

    /** Keeps the songs a smart playlist has now as a normal playlist. */
    fun savePlaylistCopy(name: String, tracks: List<Track>, existing: List<PlaylistSummary>) =
        createPlaylist(PlaylistRepository.uniqueName(name, existing.map { it.name }), tracks)

    fun setStageOptions(entryId: Long, options: StageOptions) {
        viewModelScope.launch { playlistStore.setStageOptions(entryId, options.startMs, options.trimDb, options.playsOn) }
    }

    val stageActions: Flow<PedalAction> = earshot.stageActions
    private val headset = HeadsetButton.entries.associateWith {
        settings.headsetAction(it).stateIn(viewModelScope, SharingStarted.Eagerly, it.usual)
    }

    fun headsetAction(button: HeadsetButton): StateFlow<PedalAction> = headset.getValue(button)

    fun setHeadsetAction(button: HeadsetButton, action: PedalAction) {
        viewModelScope.launch { settings.setHeadsetAction(button, action) }
    }

    fun onStage(on: Boolean) {
        earshot.onStage.value = on
    }

    val stagePlaysOn: StateFlow<Boolean> = settings.stagePlaysOn.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Null until the settings have been read. */
    val stageExplained: StateFlow<Boolean?> = settings.stageExplained.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setStageExplained() {
        viewModelScope.launch { settings.setStageExplained() }
    }

    private val pedals = Pedal.entries.associateWith {
        settings.pedalAction(it).stateIn(viewModelScope, SharingStarted.Eagerly, it.usual)
    }

    fun pedalAction(pedal: Pedal): StateFlow<PedalAction> = pedals.getValue(pedal)

    fun setPedalAction(pedal: Pedal, action: PedalAction) {
        viewModelScope.launch { settings.setPedalAction(pedal, action) }
    }

    fun setStagePlaysOn(on: Boolean) {
        viewModelScope.launch { settings.setStagePlaysOn(on) }
    }

    /** Null until the settings have been read. */
    val equaliser: StateFlow<EqualiserSettings?> = settings.equaliser.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val equaliserAvailable: StateFlow<Boolean?> = earshot.equaliser.available

    /** Changes the sound straight away, and remembers it once [keep] is set. */
    fun setEqualiser(new: EqualiserSettings, keep: Boolean = true) {
        earshot.equaliser.apply(new)
        if (keep) viewModelScope.launch { settings.setEqualiser(new) }
    }

    fun heardSince(since: Long): Flow<List<HeardTrack>> = earshot.database.listenDao().observeSince(since)

    /** The result is null inside if nothing was heard that year. */
    fun yearReview(year: Int): Flow<Result<YearReview?>> {
        val range = YearReview.range(year)
        return earshot.database.listenDao().observeBetween(range.first, range.last + 1)
            .map { Result.success(YearReview.of(year, it)) }
            .flowOn(Dispatchers.Default)
    }

    val firstListenYear: Flow<Int?> = earshot.database.listenDao().observeFirst().map { first ->
        first?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).year }
    }

    fun clearStats() {
        viewModelScope.launch { earshot.database.listenDao().clear() }
    }

    /** What the song's file says, or null if the user hasn't changed anything from that. */
    fun detailsInFile(trackId: Long): Flow<SongDetails?> = earshot.songEditor.inFile(trackId)

    fun saveDetails(trackId: Long, details: SongDetails) {
        viewModelScope.launch { earshot.songEditor.save(trackId, details)?.let(player::showChanges) }
    }

    fun deleteSmartPlaylist(id: Long) {
        viewModelScope.launch { earshot.smartPlaylists.delete(id) }
    }

    fun notesFor(trackId: Long): Flow<List<Note>> = earshot.notes.notesFor(trackId)

    fun saveNote(note: Note) {
        viewModelScope.launch { earshot.notes.save(note) }
    }

    fun deleteNote(note: Note) {
        viewModelScope.launch { earshot.notes.delete(note) }
    }

    /** The song's lyrics: ones the user added if there are any, or else the ones in its file. */
    fun lyricsFor(track: Track): Flow<SongLyrics> = earshot.notes.savedLyrics(track.id).map { added ->
        SongLyrics(added ?: earshot.songFiles.lyrics(track), addedByUser = added != null)
    }

    fun addLyrics(track: Track, uri: Uri) {
        viewModelScope.launch {
            val before = earshot.notes.lyricsAdded(track.id)
            message = runCatching { earshot.notes.addLyrics(track.id, uri) }.fold(
                { if (it) undoingLyrics("Added lyrics to ${track.title}", before) else "That file has no lyrics in it" },
                { "Couldn't read that file" },
            )
        }
    }

    fun removeLyrics(track: Track) {
        viewModelScope.launch {
            val before = earshot.notes.removeLyrics(track.id)
            message = undoingLyrics("Removed the lyrics you added to ${track.title}", before)
        }
    }

    /** Lets the user go back from what [text] says to the lyrics they'd added [before], if there were any. */
    private fun undoingLyrics(text: String, before: SavedLyrics?): String {
        undo = before?.let { Undo(text) { viewModelScope.launch { earshot.notes.putBackLyrics(it) } } }
        return text
    }

    private var savingLyrics: Job? = null

    /** Keeps lyrics that the user typed or timed. Changes are saved in turn, even if the user leaves the app. */
    fun saveLyrics(track: Track, lyrics: Lyrics) {
        val before = savingLyrics
        savingLyrics = earshot.scope.launch {
            before?.join()
            earshot.notes.saveTypedLyrics(track.id, lyrics)
        }
    }

    /** Keeps lyrics that the user typed in place of any that the song had. */
    fun replaceLyrics(track: Track, lyrics: Lyrics) {
        val last = savingLyrics
        savingLyrics = earshot.scope.launch {
            last?.join()
            val before = earshot.notes.lyricsAdded(track.id)
            earshot.notes.saveTypedLyrics(track.id, lyrics)
            withContext(Dispatchers.Main) {
                // The player shows them, unless the song ended while the user was typing.
                if (before != null) message = undoingLyrics("Replaced the lyrics of ${track.title}", before)
                else if (currentTrack.value?.id != track.id) message = "Saved the lyrics of ${track.title}"
            }
        }
    }

    /** The song's lyrics as they are, with what the user has just changed. */
    suspend fun lyricsNow(track: Track): Lyrics? {
        savingLyrics?.join()
        return lyricsFor(track).first().lyrics
    }

    fun addLyricsFolder(tree: Uri) {
        viewModelScope.launch {
            message = runCatching { earshot.notes.addLyricsFolder(tree) }.fold(
                { if (it == 0) "No .lrc files there match your songs" else "Added lyrics to ${songCount(it)}" },
                { "Couldn't read that folder" },
            )
        }
    }

    /** Whether it's a PDF or pictures without a song, which play a metronome. */
    suspend fun playsClicks(track: Track): Boolean = track.isScoreOnly && earshot.database.scoreDao().get(track.id)?.isPaged == true

    suspend fun audioFormat(track: Track): AudioFormat? = earshot.songFiles.format(track)

    fun backUp(uri: Uri) {
        viewModelScope.launch {
            message = runCatching { earshot.backup.backUp(uri) }.fold({ "Backup saved" }, { "Couldn't save the backup there" })
        }
    }

    /** Null while automatic backups are off. */
    val autoBackup: StateFlow<AutoBackupState?> = earshot.autoBackup.state.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    var savingAutoBackup by mutableStateOf(false)
        private set
    private var autoBackupJob: Job? = null

    /** Saves to [folder] from now on. Null turns automatic backups off. */
    fun setAutoBackupFolder(folder: Uri?) = autoBackupWork {
        if (folder == null) {
            earshot.autoBackup.turnOff()
        } else {
            runCatching { earshot.autoBackup.turnOn(folder) }
                .onSuccess { if (it == null) message = "Backup saved" }
                .onFailure { message = "Earshot can't save to that folder. Try another one" }
        }
    }

    fun backUpNow() {
        if (savingAutoBackup) return
        autoBackupWork { message = if (earshot.autoBackup.run(always = true) == null) "Backup saved" else "Couldn't save the backup" }
    }

    /** Carries on if the user leaves the app, as a backup shouldn't be cut short. What's asked for meanwhile comes after it. */
    private fun autoBackupWork(work: suspend () -> Unit) {
        val before = autoBackupJob
        savingAutoBackup = true
        autoBackupJob = earshot.scope.launch {
            before?.join()
            try {
                work()
            } finally {
                if (autoBackupJob == coroutineContext[Job]) savingAutoBackup = false
            }
        }
    }

    /** A new backup for sending to another app, until a screen has offered to. */
    var backupToShare by mutableStateOf<Uri?>(null)
    private var sharing: Job? = null

    /** Carries on if the phone is turned meanwhile, as it can take a while. */
    fun makeBackupToShare() {
        if (sharing?.isActive == true) return
        sharing = viewModelScope.launch {
            backupToShare = runCatching {
                val folder = File(earshot.cacheDir, "shared")
                val file = File(folder, "earshot-${LocalDate.now()}.backup")
                withContext(Dispatchers.IO) {
                    folder.mkdirs()
                    folder.listFiles().orEmpty().forEach { it.delete() }
                }
                earshot.backup.backUp(Uri.fromFile(file))
                FileProvider.getUriForFile(earshot, "${earshot.packageName}.shared", file)
            }.onFailure { message = "Couldn't make a backup to share" }.getOrNull()
        }
    }

    fun restore(uri: Uri) {
        viewModelScope.launch {
            runCatching { earshot.backup.restore(uri) }
                .onSuccess {
                    message = "Restored ${songCount(it.songs)}, ${it.playlists} new playlists and ${it.notes} new notes"
                    if (setupDone.value != true) settings.setSetupDone(true)
                    if (it.missing > 0) findingRestoredSongs = true
                }
                .onFailure { message = (it as? NotABackupException)?.message ?: "Couldn't read that file" }
        }
    }

    suspend fun tempoAndKey(track: Track): TempoAndKey = earshot.tempoAndKey(track)

    fun songShape(track: Track): Flow<SongShape> = earshot.waveforms.shape(track)

    val referenceTone = earshot.referenceTone
    val tuningHz: StateFlow<Int> = settings.tuningHz.stateIn(viewModelScope, SharingStarted.Eagerly, 440)

    /** With [retune], a tuning note that's playing changes to the new A. */
    fun setTuningHz(hz: Int, retune: Boolean = true) {
        val allowed = hz.coerceIn(SettingsStore.TUNINGS)
        if (retune && referenceTone.playing.value) referenceTone.start(allowed)
        viewModelScope.launch { settings.setTuningHz(allowed) }
    }

    val turnEarlyMs: StateFlow<Int> = settings.turnEarlyMs.stateIn(viewModelScope, SharingStarted.Eagerly, SettingsStore.TURN_EARLY_MS[1])

    fun setTurnEarlyMs(ms: Int) {
        viewModelScope.launch { settings.setTurnEarlyMs(ms) }
    }

    /** How many PDF and picture scores are too big for backups. */
    suspend fun scoresLeftOut(): Int = earshot.backup.scoresLeftOut()

    val tuner: StateFlow<TunerSettings?> = settings.tuner.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setTuner(new: TunerSettings) {
        viewModelScope.launch { settings.setTuner(new) }
    }

    val metronome = earshot.metronome

    /** Null until what was saved has been read. */
    var metronomeSettings by mutableStateOf<MetronomeSettings?>(null)
        private set
    private var savingMetronome: Job? = null

    init {
        viewModelScope.launch {
            // Restoring a backup changes these too.
            settings.metronome.collect { saved ->
                // A change that's on its way to being saved wins over what was there before it, but not over what comes after.
                var latest = saved
                while (savingMetronome?.isActive == true) {
                    savingMetronome?.join()
                    latest = settings.metronome.first()
                }
                metronomeSettings = latest
                metronome.settings = latest
            }
        }
    }

    fun setMetronome(new: MetronomeSettings) {
        metronomeSettings = new
        metronome.settings = new
        // Dragging the tempo changes it many times a second. This outlives the screen, so the last change is kept.
        savingMetronome?.cancel()
        savingMetronome = earshot.scope.launch {
            delay(300)
            settings.setMetronome(new)
        }
    }

    /** Which of the player's tools already have something for a song. Its file may have to be read for the lyrics, so they come last. */
    fun toolsFor(track: Track): Flow<SongTools> = combine(
        lyricsFor(track).map { it.lyrics?.lines.orEmpty().isNotEmpty() }.onStart { emit(false) },
        sectionsFor(track.id),
        earshot.database.chordsDao().observe(track.id),
        earshot.database.scoreDao().observeHasOne(track.id),
    ) { lyrics, sections, chords, score -> SongTools(lyrics, sections.isNotEmpty(), chords != null, score) }

    /** Null if the user hasn't given the song a tuning or a capo. */
    fun tuningFor(trackId: Long): Flow<SongTuning?> = earshot.database.tuningDao().observe(trackId)

    fun setSongTuning(tuning: SongTuning) {
        viewModelScope.launch { earshot.database.tuningDao().save(tuning) }
    }

    val wallpaperColours: StateFlow<Boolean> = settings.wallpaperColours.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setWallpaperColours(on: Boolean) {
        viewModelScope.launch { settings.setWallpaperColours(on) }
    }

    /** Every note, by the song it's about, for searching. */
    val allNotes: StateFlow<Map<Long, List<Note>>> =
        earshot.notes.all.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val queues: StateFlow<List<QueueSummary>> =
        earshot.queues.all.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun enqueue(tracks: List<Track>, next: Boolean) {
        player.enqueue(tracks, next)
        val what = tracks.singleOrNull()?.title ?: songCount(tracks.size)
        message = if (next) "$what plays next" else "Added $what to the queue"
    }

    fun deleteQueue(id: Long) {
        viewModelScope.launch { earshot.queues.delete(id) }
    }

    /** Where the song is right now. The player itself knows better than [PlayerConnection], which estimates it. */
    fun exactPosition(): Long = earshot.livePlayer?.currentPosition ?: player.position()

    /** Whether the music is on, even if the player needs a moment to load. */
    fun isMeantToPlay(): Boolean = earshot.livePlayer?.playWhenReady ?: false

    /** Turns practice mode on for a song that may still be on its way into the player. */
    suspend fun startPractising(trackId: Long) {
        withTimeoutOrNull(5_000) { startWhenLoaded(trackId) }
    }

    /** Keeps practice mode on for a song until this is cancelled. It ends by itself when another song comes on. */
    suspend fun keepPractising(trackId: Long) {
        while (true) {
            practice.state.first { it?.practice?.trackId != trackId }
            startWhenLoaded(trackId)
            delay(100) // It may not have worked.
        }
    }

    private suspend fun startWhenLoaded(trackId: Long) {
        while (earshot.livePlayer?.currentMediaItem?.mediaId != trackId.toString()) {
            delay(20)
            // Another song may stay on for as long as the phone's locked, so this doesn't look again until it's this one's turn.
            player.state.first { it.mediaId == trackId.toString() }
        }
        practice.start()?.join()
    }

    /** The names of the groups of practice settings that the user has closed. */
    val closedPracticeGroups: StateFlow<Set<String>> =
        settings.closedPracticeGroups.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    fun setPracticeGroupClosed(group: String, closed: Boolean) {
        viewModelScope.launch { settings.setPracticeGroupClosed(group, closed) }
    }

    fun sectionsFor(trackId: Long): Flow<List<Section>> = earshot.database.practiceDao().observeSections(trackId)

    fun saveSection(section: Section) {
        viewModelScope.launch { earshot.database.practiceDao().saveSection(section) }
    }

    fun deleteSection(section: Section) {
        viewModelScope.launch { earshot.database.practiceDao().deleteSection(section.id) }
    }

    val gainMode: StateFlow<GainMode> = settings.gainMode.stateIn(viewModelScope, SharingStarted.Eagerly, GainMode.Off)
    val resumeFromMinutes: StateFlow<Int> =
        settings.resumeFromMinutes.stateIn(viewModelScope, SharingStarted.Eagerly, 20)

    fun setGainMode(mode: GainMode) {
        viewModelScope.launch { settings.setGainMode(mode) }
    }

    fun setResumeFromMinutes(minutes: Int) {
        viewModelScope.launch { settings.setResumeFromMinutes(minutes) }
    }

    fun setSongSort(order: SortOrder<SongSort>) {
        viewModelScope.launch { settings.setSongSort(order) }
    }

    fun setGroupSort(kind: GroupKind, order: SortOrder<GroupSort>) {
        viewModelScope.launch { settings.setGroupSort(kind, order) }
    }

    fun setCheckOnOpen(check: Boolean) {
        viewModelScope.launch { settings.setCheckOnOpen(check) }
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

    /** Sorting and grouping a big library takes a moment, so keep it off the main thread. */
    private fun <S : Enum<S>, T> Flow<Sorted<S, T>>.inBackground(default: S): StateFlow<Sorted<S, T>> =
        flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Sorted(SortOrder(default), emptyList()))
}

data class SongLyrics(val lyrics: Lyrics?, val addedByUser: Boolean)

/** A list with the order it's in, so screens can tell a new order from a change to the songs. */
data class Sorted<S : Enum<S>, T>(val order: SortOrder<S>, val items: List<T>)

fun songCount(n: Int): String = if (n == 1) "1 song" else "%,d songs".format(n)
