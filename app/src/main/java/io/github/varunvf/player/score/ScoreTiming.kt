package io.github.varunvf.player.score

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

    private fun convert(at: Double, from: List<Double>, to: List<Double>, single: Double): Double {
        if (from.isEmpty()) return at * single
        if (from.size == 1) return to[0] + (at - from[0]) * single
        val i = from.indexOfLast { it <= at }.coerceIn(0, from.size - 2)
        return to[i] + (at - from[i]) * (to[i + 1] - to[i]) / (from[i + 1] - from[i])
    }

    private companion object {
        const val ROUNDING_MS = 0.5
    }
}
