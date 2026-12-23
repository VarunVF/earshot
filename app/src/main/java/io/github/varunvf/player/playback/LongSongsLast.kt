package io.github.varunvf.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import kotlin.random.Random

/** Keeps mixes, lectures and audiobooks from turning up in the middle of a shuffle: they wait until the end. */
@OptIn(UnstableApi::class)
class LongSongsLast(private val player: ExoPlayer) : Player.Listener {
    var longFromMs = USUAL_LONG_MS

    /** The songs the order was last made for, so that setting it doesn't set it again. */
    private var arranged: List<String>? = null

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        arranged = null
        arrange()
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) arrange()
    }

    private fun arrange() {
        if (!player.shuffleModeEnabled) return
        val items = (0 until player.mediaItemCount).map(player::getMediaItemAt)
        val ids = items.map { it.mediaId }
        if (ids == arranged) return
        arranged = ids
        val isLong = items.map { isLong(it.mediaMetadata.durationMs, longFromMs) }
        // Without any, or with nothing else, the player's own shuffle does.
        if (isLong.none { it } || isLong.all { it }) return
        val order = order(isLong, player.currentMediaItemIndex, Random)
        player.setShuffleOrder(DefaultShuffleOrder(order, Random.nextLong()))
    }

    companion object {
        const val USUAL_LONG_MS = 20 * 60_000L

        fun isLong(durationMs: Long?, longFromMs: Long) = durationMs != null && durationMs != C.TIME_UNSET && durationMs >= longFromMs

        /** The playing order: the current song, then short ones, then long ones. */
        fun order(isLong: List<Boolean>, current: Int, random: Random): IntArray {
            val (long, short) = isLong.indices.filter { it != current }.shuffled(random).partition { isLong[it] }
            return (listOfNotNull(current.takeIf { it in isLong.indices }) + short + long).toIntArray()
        }
    }
}
