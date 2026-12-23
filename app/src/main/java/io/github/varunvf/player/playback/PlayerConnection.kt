package io.github.varunvf.player.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import io.github.varunvf.player.data.LoadedQueue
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

    /** The ids of the songs in the player, in their own order even when shuffle is on. */
    val queue: StateFlow<List<Long>> = _queue.asStateFlow()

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
                controller = runCatching { future.get() }.getOrNull()?.also {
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
        )
    }

    private fun publishQueue() {
        val c = controller ?: return
        _queue.value = (0 until c.mediaItemCount).mapNotNull { c.getMediaItemAt(it).mediaId.toLongOrNull() }
    }

    /** Puts back what was playing when Earshot was last open, without starting it. */
    private fun restoreLastQueue() {
        scope.launch {
            val saved = queues.loadLastUsed() ?: return@launch
            if (controller?.mediaItemCount == 0) load(saved)
        }
    }

    private fun load(saved: LoadedQueue) {
        val c = controller ?: return
        c.shuffleModeEnabled = saved.queue.shuffle
        c.repeatMode = saved.queue.repeatMode
        c.setMediaItems(saved.tracks.map { it.toMediaItem() }, saved.queue.currentIndex, saved.queue.positionMs)
        c.prepare()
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

    /**
     * Runs [change], which rewrites a song's file, with the player's hands off that file. Then
     * shows the song as [change] returns it.
     */
    suspend fun whileFileChanges(trackId: Long, change: suspend () -> Track) {
        val isCurrent = controller?.currentMediaItem?.mediaId == trackId.toString()
        val wasPlaying = isCurrent && controller?.playWhenReady == true
        val position = position()
        if (isCurrent) {
            controller?.pause()
            controller?.stop()
        }
        try {
            val track = change()
            controller?.let { c ->
                for (i in 0 until c.mediaItemCount) {
                    if (c.getMediaItemAt(i).mediaId == trackId.toString()) c.replaceMediaItem(i, track.toMediaItem())
                }
            }
        } finally {
            if (isCurrent) controller?.let {
                it.seekTo(position)
                it.prepare()
                if (wasPlaying) it.play()
            }
        }
    }

    /** Shows the song's new cover in the notification and on the lock screen, without interrupting it. */
    fun showCover(track: Track) {
        val c = controller ?: return
        for (i in 0 until c.mediaItemCount) {
            val item = c.getMediaItemAt(i)
            if (item.mediaId == track.id.toString()) c.replaceMediaItem(i, track.toMediaItem(StageOptions.of(item)))
        }
    }

    fun shuffleTracks(tracks: List<Track>, name: String) {
        if (tracks.isEmpty()) return
        // Doesn't open with something that goes on for an hour, unless that's all there is.
        val short = tracks.indices.filter { !LongSongsLast.isLong(tracks[it].durationMs, LongSongsLast.USUAL_LONG_MS) }
        playTracks(tracks, short.ifEmpty { tracks.indices.toList() }.random(), name, shuffle = true)
    }

    fun switchQueue(id: Long) {
        val c = controller ?: return
        scope.launch {
            val wasPlaying = c.isPlaying
            // Note where this queue is before another one takes over.
            val leaving = queues.activeId
            if (leaving == id) return@launch
            if (leaving != null && c.mediaItemCount > 0) {
                queues.savePlace(leaving, c.currentMediaItemIndex, c.currentPosition, c.shuffleModeEnabled, c.repeatMode)
            }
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
        if (next) c.addMediaItems(c.currentMediaItemIndex + 1, items) else c.addMediaItems(items)
        markEdited()
    }

    /** From now on the queue is the user's own, so playing something else sets it aside. */
    private fun markEdited() { scope.launch { queues.markEdited() } }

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
    }
}
