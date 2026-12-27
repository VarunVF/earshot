package io.github.varunvf.player.score

import io.github.varunvf.player.playback.ClickMaker
import io.github.varunvf.player.playback.MetronomeSettings
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * The metronome that plays a PDF or pictures without a song. Earshot can't read their notes, so the user says how fast they
 * go and how many bars are on each page, which is also when the pages turn.
 */
data class Clicks(
    val bpm: Int,
    /** In each bar. */
    val beats: Int,
    /** How many bars each page has. */
    val bars: List<Int>,
) {
    private val beatMs get() = 60_000.0 / bpm

    /** When each page starts, and then the end of the last one. */
    private val starts: List<Double> by lazy { bars.runningFold(0) { sum, count -> sum + count }.map { it * beats * beatMs } }

    val lengthMs: Long get() = starts.last().roundToLong()
    val turns: PageTurns by lazy { PageTurns(bars.indices.map { PageTurn(it, starts[it].roundToLong()) }) }

    /** How many bars most pages have. */
    val usualBars: Int get() = bars.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: 1

    /** Whether it's short enough to play. */
    val fits: Boolean get() = bars.isNotEmpty() && lengthMs <= LONGEST_MS

    /** Which beat of the bar is on at [ms], from 0. */
    fun beatAt(ms: Long): Int = ((ms.coerceAtLeast(0) + ROUNDING_MS / 2) / beatMs).toInt() % beats

    /** Where [ms] has gone once the clicks are as in [now]. [order] is where each of its pages was before. */
    fun moved(ms: Long, now: Clicks, order: List<Int> = bars.indices.toList()): Long =
        place(bars.indices.lastOrNull { starts[it] <= ms + ROUNDING_MS } ?: 0, ms, now, order)

    /** The same for a loop. One of whole pages stays that way. It's empty if none of its pages are left. */
    fun moved(loop: LongRange, now: Clicks, order: List<Int> = bars.indices.toList()): LongRange {
        val first = bars.indices.lastOrNull { starts[it] <= loop.first + ROUNDING_MS } ?: 0
        val last = bars.indices.lastOrNull { starts[it] < loop.last - ROUNDING_MS } ?: 0
        val start = place(first, loop.first, now, order)
        if ((first..last).none { order.indexOf(it) in now.bars.indices }) return start..start
        return start..place(last, loop.last, now, order, isEnd = true)
    }

    private fun place(page: Int, ms: Long, now: Clicks, order: List<Int>, isEnd: Boolean = false): Long {
        fun find(page: Int) = order.indexOf(page).takeIf { it in now.bars.indices }
        val to = find(page)
        if (to == null) {
            // Its page has gone, so this goes to the nearest one that's left. An end only takes in what was before it.
            val before = (page - 1 downTo 0).firstNotNullOfOrNull(::find)
            val after = (page + 1..bars.lastIndex).firstNotNullOfOrNull(::find)
            return now.starts[if (isEnd && before != null) before + 1 else after ?: before ?: 0].roundToLong()
        }
        // Times are rounded, and what's just before a page's first beat mustn't end up a long way before it at a slower tempo.
        if (ms <= starts[page] + ROUNDING_MS) return now.starts[to].roundToLong()
        if (ms >= starts[page + 1] - ROUNDING_MS) return now.starts[to + 1].roundToLong()
        return (now.starts[to] + (ms - starts[page]) / beatMs * now.beatMs).coerceAtMost(now.starts[to + 1]).roundToLong()
    }

    /** For pages in a new order, as [moved] takes it. [count] is how many there are now, with any new ones at the end. */
    fun reordered(order: List<Int>, count: Int) = copy(bars = List(count) { order.getOrNull(it)?.let(bars::getOrNull) ?: usualBars })

    /** Writes the sound of all of it to a file. */
    fun play(into: File, onProgress: (Float) -> Unit = {}, checkActive: () -> Unit = {}) {
        val settings = MetronomeSettings(bpm, MetronomeSettings.barOf(beats))
        val maker = ClickMaker(SAMPLE_RATE)
        val total = starts.last() * SAMPLE_RATE / 1000
        WavWriter(into, SAMPLE_RATE).use { wav ->
            var left = total.roundToLong()
            while (left > 0) {
                checkActive()
                val piece = ShortArray(minOf(left, SAMPLE_RATE.toLong()).toInt())
                maker.fill(piece, settings)
                wav.write(piece)
                left -= piece.size
                onProgress((1 - left / total).toFloat().coerceIn(0f, 1f))
            }
        }
    }

    /** For keeping it in the database, as "84 4 2,2,3". */
    fun write(): String = "$bpm $beats ${bars.joinToString(",")}"

    companion object {
        val BARS = 1..99

        /** The sound of three hours is about as big as a film. */
        private const val LONGEST_MS = 3 * 60 * 60 * 1000L

        /** Plenty for clicks, and it keeps the file small. */
        private const val SAMPLE_RATE = 22_050
        private const val ROUNDING_MS = 1.0

        /** Null if it makes no sense. One that's too long to play does, as the user can still put it right. */
        fun read(text: String?): Clicks? {
            val (bpm, beats, bars) = text?.split(' ')?.takeIf { it.size == 3 } ?: return null
            val counts = bars.split(',').map { it.toIntOrNull()?.takeIf(BARS::contains) ?: return null }
            return Clicks(
                bpm.toIntOrNull()?.takeIf(MetronomeSettings.TEMPOS::contains) ?: return null,
                beats.toIntOrNull()?.takeIf(MetronomeSettings.BEATS::contains) ?: return null,
                counts,
            )
        }

        /** A guess to begin with: about four bars to a line of music, and more on a whole page. */
        fun guess(pages: ScorePages): Clicks {
            val bars = pages.sizes.map { size -> (size.height * LINES_IN_SQUARE / size.width).roundToInt().coerceIn(1, MOST_LINES) * BARS_IN_LINE }
            val first = Clicks(100, 4, bars)
            // A songbook is played a song at a time, and can be too long for a sensible guess.
            return if (first.fits) first else Clicks(100, 4, bars.map { 1 })
        }

        private const val LINES_IN_SQUARE = 4.0
        private const val MOST_LINES = 6
        private const val BARS_IN_LINE = 4
    }
}
