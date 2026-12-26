package io.github.varunvf.player.playback

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import io.github.varunvf.player.data.QueueRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Writes down what's happening while music plays: the queue and how far it has got, where long
 * songs stopped, and when a song has been heard for long enough to count as played.
 */
@OptIn(UnstableApi::class)
class PlaybackKeeper(
    private val player: Player,
    private val queues: QueueRepository,
    private val scope: CoroutineScope,
    private val onPlayed: suspend (trackId: Long) -> Unit,
    private val onHeard: suspend (Hearing) -> Unit = {},
    private val onTick: () -> Unit = {},
    /** On stage, each song says where it starts. */
    private val isOnStage: () -> Boolean = { false },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val now: () -> Long = System::currentTimeMillis,
) : Player.Listener {
    /** Songs at least this long carry on from where they stopped. Null turns that off. */
    var resumeFromMs: Long? = null

    /** What was on before the player went to another place in the queue. */
    private var last: MediaItem? = null

    private var ticker: Job? = null
    private var resuming: Job? = null
    private var hearing: Hearing? = null
    private var meter = HeardMeter(0)

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        ticker?.cancel()
        ticker = null
        if (!isPlaying) {
            save()
            return
        }
        ticker = scope.launch {
            var last = clock()
            var ticks = 0
            while (isActive) {
                delay(TICK_MS)
                val time = clock()
                count(time - last)
                last = time
                onTick()
                if (++ticks % SAVE_EVERY_TICKS == 0) save()
            }
        }
    }

    private fun count(ms: Long) {
        val id = trackId(player.currentMediaItem) ?: return
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: return
        val counts = meter.add(ms, duration)
        if (counts) scope.launchSave { onPlayed(id) }
        val before = hearing ?: Hearing(id, startedAt = now(), heardMs = 0, counted = false)
        hearing = before.copy(heardMs = before.heardMs + ms, counted = before.counted || counts)
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
        val queue = queues.activeId ?: return
        if (timeline.isEmpty) {
            // Otherwise the songs that were taken out would be back the next time Earshot opens.
            val shuffle = player.shuffleModeEnabled
            val repeat = player.repeatMode
            queues.changeTracks(queue, emptyList())
            scope.launchSave { queues.savePlace(queue, 0, 0, shuffle, repeat) }
            return
        }
        val ids = (0 until player.mediaItemCount).mapNotNull { trackId(player.getMediaItemAt(it)) }
        queues.changeTracks(queue, ids)
        save()
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = save()

    override fun onRepeatModeChanged(repeatMode: Int) = save()

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // One of the song's parts takes the place of its recording, or the other way round. The same sound again is the
        // song's next turn, as it can be in the queue twice.
        val isSameSong = reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK && mediaItem != null &&
            mediaItem.mediaId == last?.mediaId && mediaItem.localConfiguration?.uri != last?.localConfiguration?.uri
        last = mediaItem
        if (isSameSong) return save()
        saveHearing()
        hearing = null
        meter = HeardMeter(0)
        save()
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) resume(mediaItem)
    }

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        if (old.mediaItem?.mediaId == new.mediaItem?.mediaId) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) movedWithin(new)
            return
        }
        val id = trackId(old.mediaItem) ?: return
        // The song is over if the player moved on by itself.
        val finished = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
        saveResumePoint(id, if (finished) 0 else old.positionMs, old.mediaItem?.mediaMetadata?.durationMs)
    }

    /** The user chose a place in the song. While it's paused, nothing else would write that down. */
    private fun movedWithin(new: Player.PositionInfo) {
        resuming?.cancel() // It may still be looking up where the song stopped, and would move it from here.
        // Back to the start on purpose, so it shouldn't jump ahead again the next time.
        if (new.positionMs < STILL_AT_START_MS) trackId(new.mediaItem)?.let { saveResumePoint(it, 0, new.mediaItem?.mediaMetadata?.durationMs) }
        if (!player.isPlaying) save()
    }

    /** Takes a long song back to where it stopped, unless something chose a place in it already. */
    private fun resume(item: MediaItem?) {
        val id = trackId(item) ?: return
        if (!isLong(item?.mediaMetadata?.durationMs) || isOnStage()) return
        resuming = scope.launch {
            val point = queues.resumePoint(id) ?: return@launch
            if (trackId(player.currentMediaItem) == id && player.currentPosition < STILL_AT_START_MS) player.seekTo(point)
        }
    }

    /** Songs that were only skipped past aren't worth writing down. */
    private fun saveHearing() {
        val heard = hearing?.takeIf { it.heardMs >= SKIPPED_MS } ?: return
        scope.launchSave { onHeard(heard) }
    }

    /** Call when the player is closing. */
    fun release() {
        ticker?.cancel()
        save()
    }

    /** Records what was heard, the queue's place, and the song's own if it's a long one. */
    fun save() {
        saveHearing()
        val item = player.currentMediaItem ?: return
        val (index, position) = player.placeInLibrary()
        val shuffle = player.shuffleModeEnabled
        val repeat = player.repeatMode
        queues.activeId?.let { queue -> scope.launchSave { queues.savePlace(queue, index, position, shuffle, repeat) } }
        // Leaves the saved place alone while the song is only just starting.
        if (position >= STILL_AT_START_MS) trackId(item)?.let { saveResumePoint(it, position, item.mediaMetadata.durationMs) }
    }

    private fun saveResumePoint(trackId: Long, positionMs: Long, durationMs: Long?) {
        if (durationMs == null || !isLong(durationMs)) return
        scope.launchSave { queues.saveResumePoint(trackId, positionMs, durationMs) }
    }

    private fun isLong(durationMs: Long?): Boolean = (durationMs ?: 0) >= (resumeFromMs ?: Long.MAX_VALUE)

    private fun trackId(item: MediaItem?): Long? = item?.mediaId?.toLongOrNull()

    private companion object {
        const val TICK_MS = 1_000L
        const val SAVE_EVERY_TICKS = 10
        const val SKIPPED_MS = 5_000L
        const val STILL_AT_START_MS = 2_000L
    }
}

/** One time a song was played, and how much of it was heard. */
data class Hearing(val trackId: Long, val startedAt: Long, val heardMs: Long, val counted: Boolean)

/** Decides when a song counts as played: after 30 seconds, or half of a shorter one. */
class HeardMeter(private var heardMs: Long) {
    private var counted = false

    /** Returns true once, when the song has been heard for long enough. */
    fun add(ms: Long, durationMs: Long): Boolean {
        heardMs += ms
        if (counted || heardMs < minOf(ENOUGH_MS, durationMs / 2)) return false
        counted = true
        return true
    }

    private companion object {
        const val ENOUGH_MS = 30_000L
    }
}
