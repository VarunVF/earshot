package io.github.varunvf.player.score

import io.github.varunvf.player.data.Onsets
import kotlin.math.abs
import kotlin.math.roundToInt

/** Finds where a score's bars fall in a recording, by looking for its notes among the sounds that start there. */
object LineUp {
    /**
     * Marks for [bars], or null if the score doesn't seem to match. [notes] is when each note starts in the score, in
     * milliseconds. Slow, so call it off the main thread.
     */
    fun find(bars: List<PlayedBar>, notes: List<Double>, onsets: Onsets, scoreBpm: Double, heardBpm: Int?): List<BarMark>? {
        if (bars.isEmpty() || onsets.strengths.isEmpty()) return null
        val starts = notes.distinctBy { (it / Onsets.STEP_MS).roundToInt() }.sorted()
        if (starts.size < FEWEST_NOTES) return null
        val sound = Sound(onsets.strengths)
        // The tempo could have been heard at half or double the score's.
        val guesses = heardBpm?.let { heard -> listOf(0.5, 1.0, 2.0).map { it * scoreBpm / heard }.filter { it in SHORTEST..LONGEST } }.orEmpty()
        val best = guesses.ifEmpty { listOf(1.0) }.mapNotNull { follow(bars, starts, sound, it) }.maxByOrNull { it.strength } ?: return null
        if (best.strength / starts.size < CLEAR) return null
        return bars.indices.map { BarMark(it, best.steps[it] * Onsets.STEP_MS.toDouble()) }
    }

    private class Path(val steps: IntArray, val strength: Float)

    /**
     * The best way through the whole song, bar by bar. Each bar can take a little more or less than [stretch] times as
     * long as in the score. Looking at the whole song keeps a repeated riff from being taken for another.
     */
    private fun follow(bars: List<PlayedBar>, notes: List<Double>, sound: Sound, stretch: Double): Path? {
        val size = sound.size
        val from = Array(bars.size) { ShortArray(size) }
        var before = FloatArray(size)
        for ((k, bar) in bars.withIndex()) {
            val now = FloatArray(size) { Float.NEGATIVE_INFINITY }
            val here = notes.filter { it >= bar.startMs - 1 && it < bar.endMs - 1 }.map { ((it - bar.startMs) * stretch / Onsets.STEP_MS).roundToInt() }
            val previous = bars.getOrNull(k - 1)
            val usual = if (previous == null) 0 else ((previous.endMs - previous.startMs) * stretch / Onsets.STEP_MS).roundToInt()
            val reach = (usual * GIVE).roundToInt().coerceAtLeast(1)
            val cost = FloatArray(2 * reach + 1) { i -> ((i - reach) / (usual * EASY).coerceAtLeast(1.0)).let { it * it }.toFloat() }
            val latest = if (previous == null) minOf(size, LATEST_START_MS / Onsets.STEP_MS.toInt()) else size
            for (t in 0 until latest) {
                var best = if (previous == null) 0f else Float.NEGATIVE_INFINITY
                if (previous != null) {
                    for (by in -reach..reach) {
                        val came = t - usual - by
                        if (came < 0 || came >= size) continue
                        val through = before[came] - cost[by + reach]
                        if (through > best) {
                            best = through
                            from[k][t] = by.toShort()
                        }
                    }
                }
                if (best == Float.NEGATIVE_INFINITY) continue
                for (step in here) best += sound.at(t + step)
                now[t] = best
            }
            before = now
        }
        var at = before.indices.maxBy { before[it] }
        val strength = before[at]
        if (strength == Float.NEGATIVE_INFINITY) return null
        val steps = IntArray(bars.size)
        for (k in bars.indices.reversed()) {
            steps[k] = at
            if (k == 0) break
            val previous = bars[k - 1]
            at -= ((previous.endMs - previous.startMs) * stretch / Onsets.STEP_MS).roundToInt() + from[k][at]
        }
        return Path(steps, strength)
    }

    /** How much more strongly than usual a sound starts, with a note a few hundredths of a second off still counting. */
    private class Sound(strengths: ByteArray) {
        private val level: FloatArray

        init {
            val soft = FloatArray(strengths.size) { i -> (-2..2).maxOf { by -> strengths.getOrElse(i + by) { 0 } * (1 - abs(by) * 0.25f) } }
            val usual = soft.average().toFloat().coerceAtLeast(0.01f)
            level = FloatArray(soft.size) { ((soft[it] - usual) / usual).coerceAtMost(STRONGEST) }
        }

        val size = level.size

        fun at(step: Int): Float = if (step in level.indices) level[step] else -1f
    }

    private const val FEWEST_NOTES = 16

    /** How far into the recording the score can start. */
    private const val LATEST_START_MS = 60_000
    private const val SHORTEST = 0.7
    private const val LONGEST = 1.4

    /** How much a bar can differ from the usual length, and how much is nothing much. */
    private const val GIVE = 0.08
    private const val EASY = 0.015
    private const val STRONGEST = 4f

    /** How much stronger than any old moment the notes have to land, on average. */
    private const val CLEAR = 0.6f
}
