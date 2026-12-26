package io.github.varunvf.player.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import io.github.varunvf.player.data.LoadedQueue
import io.github.varunvf.player.data.MISSING_PREFIX
import io.github.varunvf.player.data.PlaylistTrack
import io.github.varunvf.player.data.QueueRepository
import io.github.varunvf.player.data.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PlayerUiState(
    val mediaId: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val isPlaying: Boolean = false,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    /** Where the song is in [PlayerConnection.queue]. */
    val index: Int = 0,
    /** The song itself, if it's a file from outside the library. */
    val outside: Track? = null,
)

/** The UI's handle on the playback service. */
class PlayerConnection(
    context: Context,
    private val queues: QueueRepository,
    private val practice: PracticeController,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _queue = MutableStateFlow<List<Long>>(emptyList())

    /** The ids of the songs in the player, in their own order even when shuffle is on. [OUTSIDE_ID] stands for [queuedFile]. */
    val queue: StateFlow<List<Long>> = _queue.asStateFlow()

    private val _queuedFile = MutableStateFlow<Track?>(null)

    /** The file from outside the library that's in the player, if there is one. */
    val queuedFile: StateFlow<Track?> = _queuedFile.asStateFlow()

    private val _failures = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** Titles of songs that couldn't be played. */
    val failures: SharedFlow<String> = _failures.asSharedFlow()

    private var controller: MediaController? = null
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            publish()
            if (events.contains(Player.EVENT_TIMELINE_CHANGED)) publishQueue()
        }

        override fun onPlayerError(error: PlaybackException) {
            controller?.mediaMetadata?.title?.let { _failures.tryEmit(it.toString()) }
        }
    }
    private val future = MediaController.Builder(
        context,
        SessionToken(context, ComponentName(context, PlaybackService::class.java)),
    ).buildAsync()

    private val connected = CompletableDeferred<Unit>()

    /** Waits until there's a player to talk to. */
    suspend fun awaitConnection() = connected.await()

    init {
        future.addListener(
            {
                runCatching { future.get() }.getOrNull()?.let {
                    controller = it // Before publishing, which reads it. Music may be playing already.
                    it.addListener(listener)
                    publish()
                    publishQueue()
                    if (it.mediaItemCount == 0) restoreLastQueue()
                    connected.complete(Unit)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private fun publish() {
        val c = controller ?: return
        _state.value = PlayerUiState(
            mediaId = c.currentMediaItem?.mediaId,
            title = c.mediaMetadata.title?.toString(),
            artist = c.mediaMetadata.artist?.toString(),
            isPlaying = c.isPlaying,
            durationMs = c.duration.coerceAtLeast(0),
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            index = c.currentMediaItemIndex,
            outside = c.currentMediaItem?.outsideSong(),
        )
    }

    private fun publishQueue() {
        val c = controller ?: return
        val items = (0 until c.mediaItemCount).map(c::getMediaItemAt)
        _queuedFile.value = items.firstNotNullOfOrNull { it.outsideSong() }
        _queue.value = items.map { it.mediaId.toLongOrNull() ?: OUTSIDE_ID }
    }

    /** Puts back what was playing when Earshot was last open, without starting it. */
    private fun restoreLastQueue() {
        scope.launch {
            val saved = queues.loadLastUsed() ?: return@launch
            if (controller?.mediaItemCount != 0) return@launch
            // The player skips songs that it can't open, and the queue would lose its place before a scan finds them.
            load(saved, prepare = !saved.tracks[saved.queue.currentIndex].isMissing)
        }
    }

    private fun load(saved: LoadedQueue, prepare: Boolean = true) {
        val c = controller ?: return
        c.shuffleModeEnabled = saved.queue.shuffle
        c.repeatMode = saved.queue.repeatMode
        c.setMediaItems(saved.tracks.map { it.toMediaItem() }, saved.queue.currentIndex, saved.queue.positionMs)
        if (prepare) c.prepare()
    }

    fun position(): Long = controller?.currentPosition ?: 0L

    /**
     * Plays [tracks] in place of what's in the current queue. [name] says where they come from.
     * With [asNew], the current queue is kept to go back to.
     */
    fun playTracks(
        tracks: List<Track>,
        startIndex: Int,
        name: String,
        positionMs: Long = 0,
        asNew: Boolean = false,
        shuffle: Boolean = false,
    ) {
        val c = controller ?: return
        if (tracks.isEmpty()) return
        scope.launch {
            queues.start(name, asNew)
            if (shuffle) c.shuffleModeEnabled = true
            c.setMediaItems(tracks.map { it.toMediaItem() }, startIndex, positionMs)
            c.prepare()
            c.play()
        }
    }

    /** Plays a file that isn't in the library, and leaves the current queue as it is to go back to. */
    fun playOutside(song: Track) {
        val c = controller ?: return
        scope.launch {
            savePlace(c)
            queues.leave()
            c.setMediaItem(song.toMediaItem())
            c.prepare()
            c.play()
        }
    }

    /** Notes where the current queue is before something else takes over. */
    private suspend fun savePlace(c: Player) {
        val leaving = queues.activeId ?: return
        if (c.mediaItemCount == 0) return
        val (index, position) = c.placeInLibrary()
        trySave { queues.savePlace(leaving, index, position, c.shuffleModeEnabled, c.repeatMode) }
    }

    /** Gets a setlist ready to play in order, without starting it. */
    fun prepareSetlist(songs: List<PlaylistTrack>, name: String) {
        val c = controller ?: return
        if (songs.isEmpty()) return
        val options = songs.map { StageOptions(it.stageStartMs, it.stageTrimDb, it.stagePlaysOn) }
        val items = songs.zip(options) { song, option -> song.track.toMediaItem(option) }
        practice.stop()
        c.shuffleModeEnabled = false
        c.repeatMode = Player.REPEAT_MODE_OFF
        // Already set up, such as when coming back to stage mode after looking something up.
        if (_queue.value == songs.map { it.track.id }) {
            items.forEachIndexed { i, item -> if (StageOptions.of(c.getMediaItemAt(i)) != options[i]) c.replaceMediaItem(i, item) }
            return
        }
        c.pause()
        scope.launch {
            queues.start(name, asNew = false)
            c.setMediaItems(items, 0, options.first().startMs)
            c.prepare()
        }
    }

    /** Gets one song ready to work on, without starting it. Leaves it be if it's already in the player. */
    fun prepareSong(track: Track) {
        val c = controller ?: return
        if (c.currentMediaItem?.mediaId == track.id.toString()) return
        c.pause()
        scope.launch {
            queues.start(track.title, asNew = false)
            c.setMediaItems(listOf(track.toMediaItem()), 0, 0)
            c.prepare()
        }
    }

    /** Shows a song's new details or cover wherever it is in the queue, without interrupting it. */
    fun showChanges(track: Track) {
        val c = controller ?: return
        for (i in 0 until c.mediaItemCount) {
            val item = c.getMediaItemAt(i)
            if (item.mediaId == track.id.toString()) c.replaceMediaItem(i, track.toMediaItem(StageOptions.of(item)))
        }
    }

    /** Gives the player the files of songs that a scan has found since they were queued. Until then it can't play them. */
    fun useFoundFiles(library: List<Track>) {
        val c = controller ?: return
        val items = (0 until c.mediaItemCount).map(c::getMediaItemAt)
        val waiting = items.indices.filter { items[it].requestMetadata.mediaUri.toString().startsWith(MISSING_PREFIX) }
        if (waiting.isEmpty()) return
        val songs = library.filterNot { it.isMissing }.associateBy { it.id.toString() }
        val found = waiting.mapNotNull { i -> songs[items[i].mediaId]?.let { i to it.toMediaItem(StageOptions.of(items[i])) } }.toMap()
        if (c.currentMediaItemIndex !in found) {
            found.forEach { (i, item) -> c.replaceMediaItem(i, item) }
            return
        }
        // Replacing the current song by itself would lose the place in it.
        c.setMediaItems(items.mapIndexed { i, item -> found[i] ?: item }, c.currentMediaItemIndex, c.currentPosition)
        if (!c.playWhenReady) c.prepare() // Otherwise it would start by itself, long after the user pressed play.
    }

    fun shuffleTracks(tracks: List<Track>, name: String) {
        if (tracks.isEmpty()) return
        // Doesn't open with something that goes on for an hour, unless that's all there is.
        val short = tracks.indices.filter { !Shuffler.isLong(tracks[it].durationMs, Shuffler.USUAL_LONG_MS) }
        playTracks(tracks, short.ifEmpty { tracks.indices.toList() }.random(), name, shuffle = true)
    }

    fun switchQueue(id: Long) {
        val c = controller ?: return
        scope.launch {
            val wasPlaying = c.isPlaying
            if (queues.activeId == id) return@launch
            savePlace(c)
            c.pause()
            load(queues.switchTo(id) ?: return@launch)
            if (wasPlaying) c.play()
        }
    }

    /** Adds songs after the current one, or at the end. Starts them if nothing is loaded. */
    fun enqueue(tracks: List<Track>, next: Boolean) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) {
            playTracks(tracks, 0, QUEUE_NAME)
            markEdited()
            return
        }
        val items = tracks.map { it.toMediaItem() }
        scope.launch {
            // Only a file from outside is on, which no queue has. These songs get one of their own.
            if (queues.activeId == null) queues.start(QUEUE_NAME, asNew = true)
            if (next) c.addMediaItems(c.currentMediaItemIndex + 1, items) else c.addMediaItems(items)
            trySave { queues.markEdited() }
        }
    }

    /** From now on the queue is the user's own, so playing something else sets it aside. */
    private fun markEdited() { scope.launchSave { queues.markEdited() } }

    fun moveInQueue(from: Int, to: Int) {
        controller?.moveMediaItem(from, to)
        markEdited()
    }

    fun removeFromQueue(index: Int) {
        controller?.removeMediaItem(index)
        markEdited()
    }

    /** Takes every copy of these songs out of the player. If one of them is playing, the next song that's left takes over. */
    fun removeSongs(trackIds: Set<Long>) {
        val c = controller ?: return
        fun leaves(index: Int) = c.getMediaItemAt(index).mediaId.toLongOrNull() in trackIds
        var end = c.mediaItemCount
        while (end > 0) {
            var start = end
            while (start > 0 && leaves(start - 1)) start--
            if (start < end) c.removeMediaItems(start, end)
            end = start - 1
        }
    }

    fun skipTo(index: Int) {
        val c = controller ?: return
        c.seekTo(index, 0)
        c.prepare()
        c.play()
    }

    fun togglePlay() {
        val c = controller ?: return
        when {
            practice.state.value?.countingIn == true -> practice.cancelCountIn()
            c.isPlaying -> c.pause()
            practice.state.value != null -> practice.play()
            else -> {
                if (c.playbackState == Player.STATE_IDLE) c.prepare() // After a file that couldn't be played.
                c.play()
            }
        }
    }

    fun pause() {
        if (practice.state.value?.countingIn == true) practice.cancelCountIn()
        controller?.pause()
    }

    fun next() { controller?.seekToNext() }
    fun previous() { controller?.seekToPrevious() }
    fun previousSong() { controller?.seekToPreviousMediaItem() }
    fun seekTo(ms: Long) { controller?.seekTo(ms) }
    fun toggleShuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }

    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun release() {
        controller?.removeListener(listener)
        MediaController.releaseFuture(future)
    }

    companion object {
        const val QUEUE_NAME = "Queue"

        /** No song in the library has this id. */
        const val OUTSIDE_ID = 0L
    }
}
