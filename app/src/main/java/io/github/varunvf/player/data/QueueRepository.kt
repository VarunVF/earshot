package io.github.varunvf.player.data

import androidx.media3.common.Player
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

    /** The queue the player is using. Null until something is played, and while a file from outside plays by itself. */
    @Volatile
    var activeId: Long? = null
        private set

    /** Keeps saves in the order they were made. */
    private val lock = Mutex()

    /**
     * Puts what's about to play in the current queue, or in a new one so the current one is kept.
     * A queue the user has put together is always kept.
     */
    suspend fun start(name: String, asNew: Boolean): Long = lock.withLock {
        val current = activeId ?: dao.lastUsed()?.id
        val built = current?.let { dao.get(it) }?.takeIf { it.edited && dao.tracks(it.id).isNotEmpty() }
        if (built != null) _kept.tryEmit(built.name)
        val id = if (current == null || asNew || built != null) {
            dao.insert(SavedQueue(name = name, lastUsedAt = System.currentTimeMillis()))
        } else {
            dao.rename(current, name)
            dao.setEdited(current, false)
            dao.markUsed(current, System.currentTimeMillis())
            current
        }
        activeId = id
        id
    }

    /** Sets the current queue aside, as what's about to play isn't from the library and so can't be saved in one. */
    suspend fun leave() = lock.withLock { activeId = null }

    /** Call when the user adds, moves or removes songs in the current queue. */
    suspend fun markEdited() = lock.withLock { activeId?.let { dao.setEdited(it, true) } }

    /** The queue that was playing last, with songs whose files are gone left in place. */
    suspend fun loadLastUsed(): LoadedQueue? = lock.withLock { dao.lastUsed()?.let { load(it) } }

    /** Like [loadLastUsed], without making it the current queue. */
    suspend fun peekLastUsed(): LoadedQueue? = dao.lastUsed()?.let { LoadedQueue(it, dao.tracks(it.id)) }

    /** Makes another queue the current one. */
    suspend fun switchTo(id: Long): LoadedQueue? = lock.withLock {
        dao.get(id)?.let { dao.markUsed(id, System.currentTimeMillis()); load(it) }
    }

    suspend fun hasSomethingToPlay(): Boolean = dao.lastUsed()?.let { dao.tracks(it.id).isNotEmpty() } ?: false

    private suspend fun load(queue: SavedQueue): LoadedQueue? {
        val tracks = dao.tracks(queue.id)
        if (tracks.isEmpty()) return null
        activeId = queue.id
        return LoadedQueue(queue.copy(currentIndex = queue.currentIndex.coerceIn(tracks.indices)), tracks)
    }

    suspend fun saveTracks(id: Long, trackIds: List<Long>) = lock.withLock { dao.replaceTracks(id, trackIds) }

    suspend fun savePlace(id: Long, index: Int, positionMs: Long, shuffle: Boolean, repeatMode: Int) =
        lock.withLock { dao.savePlace(id, index, positionMs, shuffle, repeatMode) }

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
        dao.savePlace(queue.id, queue.currentIndex, (song.durationMs * played).toLong(), queue.shuffle, queue.repeatMode)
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
