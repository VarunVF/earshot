package io.github.varunvf.player.data

import androidx.media3.common.Player
import io.github.varunvf.player.playback.trySave
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A queue with its songs, ready to play from where it stopped. */
data class LoadedQueue(val queue: SavedQueue, val tracks: List<Track>)

/** Remembers what's playing, and other queues the user has set aside. */
class QueueRepository(private val dao: QueueDao) {
    val all: Flow<List<QueueSummary>> = dao.observeAll()

    private val _kept = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** Names of queues that were set aside because the user had put them together. */
    val kept: SharedFlow<String> = _kept.asSharedFlow()

    /**
     * The queue the player is using. Null until something is played, while a file from outside plays by itself,
     * and when there was no room on the phone to start a queue.
     */
    @Volatile
    var activeId: Long? = null
        private set

    /** The songs of queues until they're written down. A queue's place means nothing without them, so they go together. */
    private val unsaved = ConcurrentHashMap<Long, List<Long>>()

    /** Keeps saves in the order they were made. */
    private val lock = Mutex()

    /**
     * Puts what's about to play in the current queue, or in a new one so the current one is kept.
     * A queue the user has put together is always kept.
     * If that can't be written down, the songs play without a queue, so they can't end up in place of another's.
     */
    suspend fun start(name: String, asNew: Boolean): Long? = lock.withLock {
        var started: Long? = null
        trySave { started = startNow(name, asNew) }
        activeId = started
        started
    }

    private suspend fun startNow(name: String, asNew: Boolean): Long {
        val current = activeId ?: dao.lastUsed()?.id
        // There's nothing in it to go back to, so it would only be in the way among the other queues.
        val isEmptied = current != null && (unsaved[current] ?: dao.songIds(current)).isEmpty()
        val built = current?.let { dao.get(it) }?.takeIf { it.edited && dao.tracks(it.id).isNotEmpty() && !isEmptied }
        if (built != null) _kept.tryEmit(built.name)
        if (current == null || asNew && !isEmptied || built != null) {
            return dao.insert(SavedQueue(name = name, lastUsedAt = System.currentTimeMillis()))
        }
        dao.rename(current, name)
        dao.setEdited(current, false)
        dao.markUsed(current, System.currentTimeMillis())
        return current
    }

    /** Sets the current queue aside, as what's about to play isn't from the library and so can't be saved in one. */
    suspend fun leave() = lock.withLock { activeId = null }

    /** Call when the user adds, moves or removes songs in the current queue. */
    suspend fun markEdited() = lock.withLock { activeId?.let { dao.setEdited(it, true) } }

    /** The queue that was playing last, with songs whose files are gone left in place. */
    suspend fun loadLastUsed(): LoadedQueue? = lock.withLock { dao.lastUsed()?.let { load(it) } }

    /** Like [loadLastUsed], without making it the current queue. */
    suspend fun peekLastUsed(): LoadedQueue? = dao.lastUsed()?.let { LoadedQueue(it, dao.tracks(it.id)) }

    /** Makes another queue the current one, unless there are no songs in it. */
    suspend fun switchTo(id: Long): LoadedQueue? = lock.withLock {
        dao.get(id)?.takeIf { dao.tracks(id).isNotEmpty() }?.let {
            trySave { dao.markUsed(id, System.currentTimeMillis()) }
            load(it)
        }
    }

    /** Not if none of its songs have a file, as on a new phone before a scan. */
    suspend fun hasSomethingToPlay(): Boolean = dao.lastUsed()?.let { queue -> dao.tracks(queue.id).any { !it.isMissing } } ?: false

    private suspend fun load(queue: SavedQueue): LoadedQueue? {
        val tracks = dao.tracks(queue.id)
        if (tracks.isEmpty()) return null
        activeId = queue.id
        return LoadedQueue(queue.copy(currentIndex = queue.currentIndex.coerceIn(tracks.indices)), tracks)
    }

    /** Notes a queue's new songs, which are written down with its next place. */
    fun changeTracks(id: Long, trackIds: List<Long>) { unsaved[id] = trackIds }

    /** Also saves the queue's songs if they've changed, in one go so that an older place can't end up on top of a newer one. */
    suspend fun savePlace(id: Long, index: Int, positionMs: Long, shuffle: Boolean, repeatMode: Int) = lock.withLock {
        unsaved[id]?.let {
            dao.replaceTracks(id, it)
            unsaved.remove(id, it) // Unless they've changed again meanwhile.
        }
        dao.savePlace(id, index, positionMs, shuffle, repeatMode)
    }

    /**
     * Moves the queue used last to its next or previous song while there's no player to do it, so that's
     * what plays next. Shuffled queues go to any other song, as the order they were in isn't kept.
     */
    suspend fun skip(forward: Boolean) = lock.withLock {
        val queue = dao.lastUsed() ?: return@withLock
        val songs = dao.tracks(queue.id).indices
        if (songs.isEmpty()) return@withLock
        val at = queue.currentIndex.coerceIn(songs)
        val to = if (forward) at + 1 else at - 1
        val index = when {
            queue.shuffle && songs.last > 0 -> (songs - at).random()
            to in songs -> to
            queue.repeatMode == Player.REPEAT_MODE_ALL -> Math.floorMod(to, songs.count())
            forward -> return@withLock
            else -> 0
        }
        dao.savePlace(queue.id, index, 0, queue.shuffle, queue.repeatMode)
    }

    /** Moves to a part of the song that plays next, from 0 to 1, while there's no player to do it. */
    suspend fun moveTo(played: Float) = lock.withLock {
        val queue = dao.lastUsed() ?: return@withLock
        val song = dao.tracks(queue.id).getOrNull(queue.currentIndex) ?: return@withLock
        if (song.durationMs <= 0) return@withLock
        dao.savePlace(queue.id, queue.currentIndex, (song.durationMs * played).toLong(), queue.shuffle, queue.repeatMode)
        // Otherwise a long song would go from the start back to where it stopped before.
        dao.clearResumePoint(song.id)
    }

    /** The current queue can't be deleted, only replaced. */
    suspend fun delete(id: Long) = lock.withLock { if (id != activeId) dao.delete(id) }

    suspend fun resumePoint(trackId: Long): Long? = dao.resumePoint(trackId)

    suspend fun saveResumePoint(trackId: Long, positionMs: Long, durationMs: Long) = lock.withLock {
        if (worthResuming(positionMs, durationMs)) dao.saveResumePoint(trackId, positionMs) else dao.clearResumePoint(trackId)
    }

    companion object {
        private const val EDGE_MS = 30_000

        /** Not right at the start, and not when it's all but finished. */
        fun worthResuming(positionMs: Long, durationMs: Long): Boolean =
            positionMs >= EDGE_MS && positionMs <= durationMs - EDGE_MS
    }
}
