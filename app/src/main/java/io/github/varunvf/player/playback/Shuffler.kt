package io.github.varunvf.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import kotlin.random.Random

/**
 * Decides the order when shuffle is on. The player's own would start somewhere in the middle, so it would stop with songs
 * left that were never played. It would also put songs that are added to play next just anywhere.
 *
 * Here, everything else comes after the song that's playing, and mixes, lectures and audiobooks wait until the end rather
 * than turn up in the middle. Changing the queue doesn't shuffle it again, so songs that have been played don't come back.
 */
@OptIn(UnstableApi::class)
class Shuffler(private val player: ExoPlayer, private val random: Random = Random) : Player.Listener {
    var longFromMs = USUAL_LONG_MS

    /** The queue in the order it plays, by what the player knows each place in it by. Null while shuffle is off. */
    private var order: List<Any>? = null

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        order = null
        if (shuffleModeEnabled) arrange()
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED && player.shuffleModeEnabled) arrange()
    }

    /** A song that's picked from further on in the queue comes next, so that the ones before it are still played. */
    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        if (reason != Player.DISCONTINUITY_REASON_SEEK || !player.shuffleModeEnabled) return
        val order = order ?: return
        val from = order.indexOf(old.windowUid)
        val to = order.indexOf(new.windowUid)
        if (from < 0 || to <= from + 1) return
        // Going back from the first song to the last, while everything repeats.
        if (player.repeatMode == Player.REPEAT_MODE_ALL && from == 0 && to == order.lastIndex) return
        use(order.toMutableList().apply { add(from + 1, removeAt(to)) })
    }

    /** The queue as it is now. The one that a listener is told about can be older, if another listener changed it since. */
    private fun places(): List<Any> {
        val timeline = player.currentTimeline
        val window = Timeline.Window()
        return List(timeline.windowCount) { timeline.getWindow(it, window).uid }
    }

    private fun arrange() {
        val places = places()
        val current = places.getOrNull(player.currentMediaItemIndex) ?: return
        val long = places.filterIndexedTo(HashSet()) { i, _ -> isLong(player.getMediaItemAt(i).mediaMetadata.durationMs, longFromMs) }
        val before = order?.let { swapped(it, places, current) }
        use(
            if (before == null || current !in before) shuffled(places, current, long, random)
            else changed(before, places, current, long, random),
        )
    }

    private fun use(wanted: List<Any>) {
        order = wanted // First, as setting the order comes back here.
        val timeline = player.currentTimeline
        val places = places()
        val now = generateSequence(timeline.getFirstWindowIndex(true).takeIf { it != C.INDEX_UNSET }) { at ->
            timeline.getNextWindowIndex(at, Player.REPEAT_MODE_OFF, true).takeIf { it != C.INDEX_UNSET }
        }.map(places::get).toList()
        if (now == wanted) return
        val indexes = places.withIndex().associate { (i, place) -> place to i }
        player.setShuffleOrder(DefaultShuffleOrder(IntArray(wanted.size) { indexes.getValue(wanted[it]) }, random.nextLong()))
    }

    companion object {
        const val USUAL_LONG_MS = 20 * 60_000L

        fun isLong(durationMs: Long?, longFromMs: Long) = durationMs != null && durationMs != C.TIME_UNSET && durationMs >= longFromMs

        /** A new queue: the current song, then short ones, then long ones. */
        internal fun <T> shuffled(places: List<T>, current: T, long: Set<T>, random: Random): List<T> {
            val (last, first) = places.filter { it != current }.shuffled(random).partition { it in long }
            return listOf(current) + first + last
        }

        /** The order with [current] in the place of the song it was swapped for, if that's all that changed. */
        internal fun <T> swapped(before: List<T>, places: List<T>, current: T): List<T> {
            if (before.size != places.size || current in before) return before
            val gone = (before - places.toSet()).singleOrNull() ?: return before
            return before.map { if (it == gone) current else it }
        }

        /**
         * The order after songs were added to a queue or taken out: the same as [before] for those that are still there.
         * Songs added right after the current one play next, and others somewhere among the ones to come.
         */
        internal fun <T> changed(before: List<T>, places: List<T>, current: T, long: Set<T>, random: Random): List<T> {
            val had = before.toHashSet()
            val has = places.toHashSet()
            val order = before.filterTo(ArrayList()) { it in has }
            val next = places.drop(places.indexOf(current) + 1).takeWhile { it !in had }
            order.addAll(order.indexOf(current) + 1, next)
            val played = order.indexOf(current) + 1 + next.size
            var firstLong = (order.indexOfLast { it !in long } + 1).coerceAtLeast(played)
            for (place in places.filter { it !in had } - next.toSet()) {
                if (place in long) order.add(place) else order.add(random.nextInt(played, ++firstLong), place)
            }
            return order
        }
    }
}
