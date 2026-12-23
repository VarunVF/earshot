package io.github.varunvf.player.data

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How strongly something new starts, such as a drum hit or a chord, at each moment of a song. It's
 * enough to work out the tempo and where the beats fall.
 */
class Onsets(
    /** One for every [STEP_MS], from 0 to 127. */
    val strengths: ByteArray,
) {
    /** The song's tempo, or null if it has no steady beat to go by. Slow, so call it off the main thread. */
    fun tempo(): Int? {
        if (strengths.size < SHORTEST) return null
        val mean = strengths.sumOf { it.toInt() } / strengths.size.toFloat()
        val level = FloatArray(strengths.size) { strengths[it] - mean }
        // How well the song lines up with itself, moved along by each number of steps.
        val alike = FloatArray(LONGEST_BEAT * BEATS_COMPARED + 2) { lag ->
            var sum = 0f
            for (i in lag until level.size) sum += level[i] * level[i - lag]
            sum / (level.size - lag).coerceAtLeast(1)
        }
        if (alike[0] <= 0f) return null
        fun alikeAt(steps: Float): Float {
            val i = steps.toInt()
            return alike[i] + (alike[i + 1] - alike[i]) * (steps - i)
        }

        var best = 0f
        var bestBpm = 0f
        var bpm = SLOWEST
        while (bpm <= FASTEST) {
            val beat = stepsPerBeat(bpm)
            // A real beat still lines up two, three and four beats later.
            val fit = (1..BEATS_COMPARED).sumOf { alikeAt(beat * it).toDouble() }.toFloat() / BEATS_COMPARED / alike[0]
            val octaves = log2(bpm / USUAL) / SPREAD
            // Any tempo also fits at half and double, so go for the one people would tap.
            val score = fit * exp(-octaves * octaves / 2)
            if (fit > WEAKEST_FIT && score > best) {
                best = score
                bestBpm = bpm
            }
            bpm += 0.25f
        }
        if (bestBpm == 0f) return null
        return measured(beats(bestBpm.roundToInt())) ?: bestBpm.roundToInt()
    }

    /** The tempo of [beats], from the middle half of the gaps between beats a bar apart. */
    private fun measured(beats: List<Long>): Int? {
        val bars = beats.indices.drop(SPAN).map { beats[it] - beats[it - SPAN] }.sorted()
        if (bars.size < SPAN) return null
        val middle = bars.subList(bars.size / 4, bars.size - bars.size / 4)
        return (60_000 * SPAN / middle.average()).roundToInt()
    }

    /**
     * Where the beats fall, in milliseconds, at about [bpm]. Picks the run of beats that lands on the
     * most onsets while staying close to that tempo. It leans towards each note, so it's good for
     * measuring the tempo but too uneven to show.
     */
    private fun beats(bpm: Int): List<Long> {
        val beat = stepsPerBeat(bpm.toFloat())
        val nearest = (beat / 2).roundToInt().coerceAtLeast(1)
        val furthest = (beat * 2).roundToInt()
        if (strengths.size <= furthest) return emptyList()
        val spread = sqrt(strengths.sumOf { (it * it).toDouble() } / strengths.size).toFloat().coerceAtLeast(0.01f)
        val penalty = FloatArray(furthest + 1) { gap -> if (gap == 0) 0f else ln(gap / beat).let { it * it } * STEADINESS }

        val score = FloatArray(strengths.size)
        val previous = IntArray(strengths.size) { -1 }
        for (i in strengths.indices) {
            var best = 0f
            for (gap in nearest..minOf(furthest, i)) {
                val through = score[i - gap] - penalty[gap]
                if (through > best || previous[i] < 0 && i > furthest) {
                    best = through
                    previous[i] = i - gap
                }
            }
            score[i] = best + strengths[i] / spread
        }
        val end = (strengths.size - beat.roundToInt() until strengths.size).maxBy { score[it] }
        return generateSequence(end) { previous[it] }.takeWhile { it >= 0 }.map { it * STEP_MS }.toList().asReversed()
    }

    /**
     * The even beat that fits the song best, at [bpm] or a little either side of it. With [nearMs], a moment
     * the user says is on a beat, it only looks for beats close to there.
     */
    fun steadyBeat(bpm: Int, nearMs: Long? = null): SteadyBeat? {
        val usual = stepsPerBeat(bpm.toFloat())
        if (strengths.size < usual * SPAN) return null
        val exact = fold(usual, nearMs)
        if (exact.strength <= 0f) return null
        var best = exact
        fun search(reach: Float, step: Float) {
            val around = best.beat
            for (i in -(reach / step).toInt()..(reach / step).toInt()) {
                fold(around + i * step, nearMs).let { if (it.strength > best.strength) best = it }
            }
        }
        // So small a step that the song's last beat moves by only a few hundredths of a second.
        val step = usual * COARSE_DRIFT / strengths.size
        search(usual * LENIENCE, step)
        search(step, step / 10)
        // Most recordings keep to a whole number, so it takes a clearly better fit to leave it.
        val chosen = if (best.strength > exact.strength * CLEARLY_BETTER) best else exact
        return SteadyBeat(chosen.beat * STEP_MS.toDouble(), chosen.first * STEP_MS.toDouble())
    }

    private class Fold(val beat: Float, val first: Float, val strength: Float)

    /** Lays all the beats of the song over each other, and finds where in the beat most sounds start. */
    private fun fold(beat: Float, nearMs: Long?): Fold {
        val size = beat.roundToInt().coerceAtLeast(4)
        val sums = FloatArray(size)
        val perStep = size / beat.toDouble()
        for (i in strengths.indices) {
            if (strengths[i] > 0) sums[(i * perStep % size).toInt()] += strengths[i].toFloat()
        }
        val near = nearMs?.let { it / STEP_MS.toDouble() * perStep % size }
        var best = -1f
        var at = 0
        for (i in 0 until size) {
            if (near != null) {
                val off = abs(i - near)
                if (minOf(off, size - off) > size * NEAR) continue
            }
            val sum = sums[(i + size - 1) % size] / 2 + sums[i] + sums[(i + 1) % size] / 2
            if (sum > best) {
                best = sum
                at = i
            }
        }
        return Fold(beat, (at / perStep).toFloat(), best)
    }

    companion object {
        const val STEP_MS = 10L
        private const val LENIENCE = 0.025f
        private const val COARSE_DRIFT = 5f
        private const val CLEARLY_BETTER = 1.05f

        /** How far from the user's own beat to look, as a part of one beat. */
        private const val NEAR = 0.2f
        private const val SLOWEST = 50f
        private const val FASTEST = 210f
        private const val USUAL = 115f
        private const val SPREAD = 0.8f
        private const val WEAKEST_FIT = 0.07f
        private const val BEATS_COMPARED = 4
        private const val STEADINESS = 100f

        /** Beats in the stretch used to measure the tempo finely. */
        private const val SPAN = 16

        /** Ten seconds. */
        private const val SHORTEST = 1_000
        private val LONGEST_BEAT = stepsPerBeat(SLOWEST).toInt() + 1

        private fun stepsPerBeat(bpm: Float) = 60_000f / bpm / STEP_MS
    }
}

/** Beats [beatMs] apart, the first at [firstMs]. */
data class SteadyBeat(val beatMs: Double, val firstMs: Double) {
    /** Every beat in a song, in milliseconds. */
    fun times(durationMs: Long): List<Long> =
        List(((durationMs - firstMs) / beatMs).toInt().coerceAtLeast(0) + 1) { (firstMs + it * beatMs).toLong() }

    companion object {
        /** Beats at [bpm], with one at [throughMs]. */
        fun through(bpm: Int, throughMs: Long): SteadyBeat {
            val beat = 60_000.0 / bpm.coerceAtLeast(1)
            return SteadyBeat(beat, throughMs % beat)
        }
    }
}

/** Listens to a song in order, a sample at a time, and notes how strongly new sounds start. */
class OnsetBuilder(durationUs: Long) {
    private val steps = (durationUs / STEP_US).toInt() + 1
    private val energy = Array(PITCHES.size) { FloatArray(steps) }
    private var filters = emptyList<BandFilter>()
    private var rate = 0

    // Fewer samples are plenty, and quicker to go through.
    private var skip = 1
    private var sum = 0f
    private var summed = 0

    /** [level] is one sample of all channels mixed together, from -1 to 1. */
    fun add(timeUs: Long, level: Float, sampleRate: Int) {
        if (sampleRate != rate) {
            rate = sampleRate
            skip = (sampleRate / LOW_RATE).coerceAtLeast(1)
            filters = PITCHES.map { BandFilter(it, sampleRate / skip.toFloat()) }
        }
        sum += level
        if (++summed < skip) return
        val sample = sum / skip
        sum = 0f
        summed = 0
        val step = (timeUs / STEP_US).toInt()
        for (band in filters.indices) {
            val out = filters[band].next(sample)
            if (step in 0 until steps) energy[band][step] += out * out
        }
    }

    fun build(): Onsets {
        val rise = FloatArray(steps)
        for (band in energy) {
            val loudest = band.max()
            if (loudest <= 0f) continue
            // As ears hear it, where a quiet sound getting louder counts too.
            val level = FloatArray(steps) { i ->
                ln(1 + QUIET_DETAIL * (band[i] + band[maxOf(i - 1, 0)]) / (2 * loudest))
            }
            for (i in 2 until steps) rise[i] += (level[i] - level[i - 2] - RIPPLE).coerceAtLeast(0f)
        }
        // Compared with what's usual just around it, so that quiet parts count as much as loud ones.
        val total = DoubleArray(steps + 1)
        for (i in 0 until steps) total[i + 1] = total[i] + rise[i]
        val sharp = FloatArray(steps) { i ->
            val from = maxOf(i - AROUND, 0)
            val to = minOf(i + AROUND + 1, steps)
            (rise[i] - (total[to] - total[from]) / (to - from)).toFloat().coerceAtLeast(0f)
        }
        val mean = sharp.average()
        val most = (mean + 4 * sqrt(sharp.sumOf { (it - mean) * (it - mean) } / steps)).toFloat()
        return Onsets(ByteArray(steps) { if (most <= 0) 0 else (sharp[it] / most * 127).toInt().coerceIn(0, 127).toByte() })
    }

    /** Lets through sounds around one pitch. */
    private class BandFilter(hz: Float, rate: Float) {
        private val a0: Float
        private val a1: Float
        private val a2: Float
        private val b0: Float
        private var in1 = 0f
        private var in2 = 0f
        private var out1 = 0f
        private var out2 = 0f

        init {
            val w = 2 * PI * minOf(hz, rate * 0.45f) / rate
            val alpha = sin(w) / 2
            a0 = (1 + alpha).toFloat()
            a1 = (-2 * cos(w) / a0).toFloat()
            a2 = ((1 - alpha) / a0).toFloat()
            b0 = (alpha / a0).toFloat()
        }

        fun next(sample: Float): Float {
            var out = b0 * (sample - in2) - a1 * out1 - a2 * out2
            // Numbers this small are silence, and slow to work with.
            if (abs(out) < 1e-15f) out = 0f
            in2 = in1
            in1 = sample
            out2 = out1
            out1 = out
            return out
        }
    }

    private companion object {
        const val STEP_US = Onsets.STEP_MS * 1000
        const val LOW_RATE = 11_025
        const val QUIET_DETAIL = 1_000f

        /** Even a held note wavers by this much. */
        const val RIPPLE = 0.1f

        /** Half a second either side. */
        const val AROUND = 50
        val PITCHES = listOf(70f, 180f, 450f, 1_100f, 2_400f, 4_300f)
    }
}
