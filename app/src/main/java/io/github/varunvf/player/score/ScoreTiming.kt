package io.github.varunvf.player.score

import kotlin.math.abs

/** A bar as it's played. A bar inside a repeat is played more than once. */
data class PlayedBar(
    /** Which bar on the page, from 0. */
    val bar: Int,
    /** Which time through it this is, from 0. */
    val pass: Int,
    /** When it starts and ends if the score is played at its own tempo. */
    val startMs: Double,
    val endMs: Double,
)

/** A moment in the song where a bar starts, as set by the user or heard by Earshot. */
data class BarMark(
    /** Which of the played bars, from 0. */
    val played: Int,
    val songMs: Double,
) {
    companion object {
        /** For keeping marks in the database: a line for each, as "4 11800.0". */
        fun write(marks: List<BarMark>): String = marks.joinToString("\n") { "${it.played} ${it.songMs}" }

        fun read(text: String): List<BarMark> = text.lines().mapNotNull { line ->
            BarMark(line.substringBefore(' ').toIntOrNull() ?: return@mapNotNull null, line.substringAfter(' ').toDoubleOrNull() ?: return@mapNotNull null)
        }
    }
}

/**
 * Turns time in the score into time in the recording and back. Between two marks the recording is taken to keep
 * an even tempo, and past the last one it carries on as it was.
 */
class ScoreTiming(
    val bars: List<PlayedBar>,
    marks: List<BarMark>,
    /** How long the recording takes over a second of the score, for when there's only one mark to go by. */
    private val stretch: Double = 1.0,
) {
    val marks: List<BarMark> = marks.filter { it.played in bars.indices }.sortedBy { it.played }.fold(emptyList()) { kept, mark ->
        // A mark that would make the song go backwards can't be right.
        if (kept.isEmpty() || mark.played > kept.last().played && mark.songMs > kept.last().songMs) kept + mark else kept
    }

    private val score = this.marks.map { bars[it.played].startMs }
    private val song = this.marks.map { it.songMs }

    fun songMs(scoreMs: Double): Double = convert(scoreMs, score, song, stretch)

    fun scoreMs(songMs: Double): Double = convert(songMs, song, score, 1 / stretch)

    /** Which of the played bars is on at [songMs]. The first one before it starts, and the last one after it ends. */
    fun barAt(songMs: Double): Int {
        val at = scoreMs(songMs)
        return bars.indexOfLast { it.startMs <= at + ROUNDING_MS }.coerceAtLeast(0)
    }

    /** When the played [bars] start and end in the recording, in whole milliseconds. */
    fun songRange(bars: IntRange): LongRange =
        songMs(this.bars[bars.first].startMs).toLong().coerceAtLeast(0)..songMs(this.bars[bars.last].endMs).toLong()

    /** Where a loop of whole bars has gone once the score is lined up as in [now]. Null if it wasn't of whole bars, and so stays. */
    fun moved(loop: LongRange, now: ScoreTiming): LongRange? {
        // A loop is in whole milliseconds, so its ends can be just outside its bars.
        val bars = barAt(loop.first + LOOSE_MS)..barAt(loop.last - LOOSE_MS)
        return if (!bars.isEmpty() && songRange(bars) == loop) now.songRange(bars) else null
    }

    /**
     * The played bars from one bar on the page to another, whichever is first. Bars in a repeat are played more than once,
     * so it's the time through that's nearest to [nowMs] in the song. Null if they're never played in that order.
     */
    fun barsBetween(one: Int, other: Int, nowMs: Double): IntRange? {
        val starts = bars.indices.filter { bars[it].bar == minOf(one, other) }.sortedBy { abs(songMs(bars[it].startMs) - nowMs) }
        return starts.firstNotNullOfOrNull { start ->
            (start..bars.lastIndex).firstOrNull { bars[it].bar == maxOf(one, other) }?.let { start..it }
        }
    }

    private fun convert(at: Double, from: List<Double>, to: List<Double>, single: Double): Double {
        if (from.isEmpty()) return at * single
        if (from.size == 1) return to[0] + (at - from[0]) * single
        val i = from.indexOfLast { it <= at }.coerceIn(0, from.size - 2)
        return to[i] + (at - from[i]) * (to[i + 1] - to[i]) / (from[i + 1] - from[i])
    }

    private companion object {
        const val ROUNDING_MS = 0.5
        const val LOOSE_MS = 20.0
    }
}
