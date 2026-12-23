package io.github.varunvf.player.data

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Which notes are sounding along a song: how strong each of the twelve is, from C up to B, whatever octave it's in. It's
 * enough to tell which chord is playing, and so to follow a score.
 */
class Pitches(
    /** Twelve for every [STEP_MS], from 0 to 127. */
    val strengths: ByteArray,
) {
    companion object {
        const val STEP_MS = 40L
        const val NOTES = 12
    }
}

/** Listens to a song in order, a sample at a time, and notes which pitches are in it. */
class PitchBuilder(durationUs: Long) {
    private val steps = (durationUs / STEP_US).toInt() + 1
    private val energy = Array(HIGHEST - LOWEST + 1) { FloatArray(steps) }
    private var filters = emptyList<NoteFilter>()
    private var rate = 0
    private var skip = 1
    private var sum = 0f
    private var summed = 0

    /** [level] is one sample of all channels mixed together, from -1 to 1. */
    fun add(timeUs: Long, level: Float, sampleRate: Int) {
        if (sampleRate != rate) {
            rate = sampleRate
            skip = (sampleRate / LOW_RATE).coerceAtLeast(1)
            filters = (LOWEST..HIGHEST).map { NoteFilter(440.0 * 2.0.pow((it - 69) / 12.0), sampleRate / skip.toDouble()) }
        }
        sum += level
        if (++summed < skip) return
        val sample = sum / skip
        sum = 0f
        summed = 0
        val step = (timeUs / STEP_US).toInt()
        for (note in filters.indices) {
            val out = filters[note].next(sample)
            if (step in 0 until steps) energy[note][step] += out * out
        }
    }

    fun build(): Pitches {
        val loudest = energy.maxOf { it.max() }
        val result = ByteArray(steps * Pitches.NOTES)
        if (loudest <= 0f) return Pitches(result)
        val level = FloatArray(energy.size)
        for (step in 0 until steps) {
            for (note in energy.indices) level[note] = ln(1 + QUIET_DETAIL * energy[note][step] / loudest)
            val folded = FloatArray(Pitches.NOTES)
            for (note in level.indices) {
                // Drums and hiss are loud at every pitch. A note stands out from the ones around it.
                val from = maxOf(note - AROUND, 0)
                val to = minOf(note + AROUND, level.lastIndex)
                var around = 0f
                for (i in from..to) around += level[i]
                folded[(note + LOWEST) % Pitches.NOTES] += (level[note] - around / (to - from + 1)).coerceAtLeast(0f)
            }
            val length = sqrt(folded.sumOf { (it * it).toDouble() }).toFloat()
            // Next to nothing playing doesn't count as a chord.
            if (length < QUIETEST) continue
            for (note in folded.indices) result[step * Pitches.NOTES + note] = (folded[note] / length * 127).toInt().toByte()
        }
        return Pitches(result)
    }

    /** Rings when it hears one note, and hardly for the ones next to it. */
    private class NoteFilter(hz: Double, rate: Double) {
        private val a1: Float
        private val a2: Float
        private val b0: Float
        private var in1 = 0f
        private var in2 = 0f
        private var out1 = 0f
        private var out2 = 0f

        init {
            val w = 2 * PI * hz / rate
            val alpha = sin(w) / (2 * SHARPNESS)
            a1 = (-2 * cos(w) / (1 + alpha)).toFloat()
            a2 = ((1 - alpha) / (1 + alpha)).toFloat()
            b0 = (alpha / (1 + alpha)).toFloat()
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
        const val STEP_US = Pitches.STEP_MS * 1000
        const val LOW_RATE = 11_025

        /** The low E of a guitar, and four octaves up. A bass's lowest notes are heard an octave higher. */
        const val LOWEST = 40
        const val HIGHEST = 87
        const val SHARPNESS = 30.0
        const val QUIET_DETAIL = 10_000f
        const val AROUND = 6
        const val QUIETEST = 0.5f
    }
}
