package io.github.varunvf.player.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A queue with its songs, ready to play from where it stopped. */
data class LoadedQueue(val queue: SavedQueue, val tracks: List<Track>)

/** Remembers what's playing, and other queues the user has set aside. */
class QueueRepository(private val dao: QueueDao) {
    val all: Flow<List<QueueSummary>> = dao.observeAll()

    /** The queue the player is using. Null until something is played. */
    @Volatile
    var activeId: Long? = null
        private set

    /** Keeps saves in the order they were made. */
    private val lock = Mutex()

    /** Puts what's about to play in the current queue, or in a new one so the current one is kept. */
    suspend fun start(name: String, asNew: Boolean): Long = lock.withLock {
        val current = activeId ?: dao.lastUsed()?.id
        val id = if (current == null || asNew) {
            dao.insert(SavedQueue(name = name, lastUsedAt = System.currentTimeMillis()))
        } else {
            dao.rename(current, name)
            dao.markUsed(current, System.currentTimeMillis())
            current
        }
        activeId = id
        id
    }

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
