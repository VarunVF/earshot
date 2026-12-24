package io.github.varunvf.player.tuner

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Finds the pitch of one note at a time, from any instrument. It looks for how far the sound has to be moved along to
 * line up with itself again, which works even when the note's lowest part is too faint to hear, as with bass strings
 * on a phone's microphone. This is McLeod and Wyvill's method, "A Smarter Way to Find Pitch".
 */
class PitchFinder(private val sampleRate: Int) {
    private val longest = (sampleRate / LOWEST_HZ).toInt()
    private val shortest = (sampleRate / HIGHEST_HZ).toInt()
    private val likeness = FloatArray(longest + 2)
    private val sound = FloatArray(WINDOW)

    /** The pitch of the [WINDOW] samples in [heard], from -1 to 1. Null if it's too quiet, or isn't a clear note. */
    fun find(heard: FloatArray): Double? {
        require(heard.size == WINDOW)
        val middle = heard.average().toFloat()
        for (i in heard.indices) sound[i] = heard[i] - middle
        val energy = sound.sumOf { (it * it).toDouble() }
        if (sqrt(energy / WINDOW) < QUIETEST) return null
        compare(energy)

        // The peaks of likeness are at one wave, two waves and so on. The first of the high ones is one wave.
        val peaks = peaks()
        val best = peaks.maxOfOrNull { it.height } ?: return null
        if (best < CLEAREST) return null
        val first = peaks.first { it.height >= best * NEARLY_BEST }
        if (first.at < shortest) return null
        return sampleRate / sharpen(first.at)
    }

    /** Fills [likeness]: 1 where the sound moved along by that many samples is the same again, and -1 where it's upside down. */
    private fun compare(energy: Double) {
        var both = 2 * energy
        for (lag in likeness.indices) {
            var product = 0f
            for (i in 0 until WINDOW - lag) product += sound[i] * sound[i + lag]
            likeness[lag] = if (both > 0) (2 * product / both).toFloat() else 0f
            both -= sound[lag].toDouble().let { it * it } + sound[WINDOW - 1 - lag].toDouble().let { it * it }
        }
    }

    private class Peak(val at: Double, val height: Double)

    /** The highest point of each stretch where [likeness] is above zero, after the one at no lag at all. */
    private fun peaks(): List<Peak> {
        val peaks = ArrayList<Peak>()
        var lag = likeness.indexOfFirst { it <= 0 }
        if (lag < 0) return peaks
        var top = -1
        while (lag <= longest) {
            if (likeness[lag] > 0) {
                if (top < 0 || likeness[lag] > likeness[top]) top = lag
            } else if (top >= 0) {
                peaks += between(top)
                top = -1
            }
            lag++
        }
        // One that's cut off by the end only counts if it has already turned down.
        if (top in 1 until longest) peaks += between(top)
        return peaks
    }

    /** Works out where the top is between samples, by drawing a curve through the three highest. */
    private fun between(top: Int): Peak {
        val before = likeness[top - 1].toDouble()
        val here = likeness[top].toDouble()
        val after = likeness[top + 1].toDouble()
        val bend = before - 2 * here + after
        if (bend >= 0) return Peak(top.toDouble(), here)
        val shift = ((before - after) / (2 * bend)).coerceIn(-0.5, 0.5)
        return Peak(top + shift, here - (before - after) * shift / 4)
    }

    /** A high note's wave is only a few samples long, so this measures several in a row and shares out the difference. */
    private fun sharpen(wave: Double): Double {
        var best = wave
        var count = 2
        while (best * count < longest - 1) {
            val near = (best * count).toInt()
            val reach = (best / 4).toInt().coerceAtLeast(1)
            val top = (near - reach..near + reach + 1).filter { it in 1..longest }.maxBy { likeness[it] }
            if (likeness[top] < CLEAREST) break
            best = between(top).at / count
            count *= 2
        }
        return best
    }

    companion object {
        /** How many samples it needs at once. At 44,100 a second that's about a tenth of a second. */
        const val WINDOW = 4096

        /** A five-string bass's low B is 31 Hz, and a piccolo or a violin's highest notes are over 4,000. */
        const val LOWEST_HZ = 27.0
        const val HIGHEST_HZ = 4_800.0

        /** Microphones made for measuring are very quiet, so this is only just above silence. */
        private const val QUIETEST = 0.0003

        /** How alike the waves have to be. Talking and knocks fall short of it for most of the time. */
        private const val CLEAREST = 0.8

        /**
         * Chosen by trying it on recordings of 19 instruments. Any higher and a guitar string can be taken for one an octave
         * or more below, and any lower for one an octave above.
         */
        private const val NEARLY_BEST = 0.88
    }
}

/**
 * Takes out what's below any note, such as rumble from the phone being handled, and hiss from above them. Give it all
 * the sound, in order.
 */
class NoteFilter(sampleRate: Int) {
    private val keep = exp(-2 * PI * RUMBLE_HZ / sampleRate).toFloat()
    private var before = 0f
    private var above = 0f

    // A low-pass filter from Robert Bristow-Johnson's Audio EQ Cookbook.
    private val b0: Float
    private val a1: Float
    private val a2: Float
    private var in1 = 0f
    private var in2 = 0f
    private var out1 = 0f
    private var out2 = 0f

    init {
        val w = 2 * PI * HISS_HZ / sampleRate
        val alpha = sin(w) / sqrt(2.0)
        b0 = ((1 - cos(w)) / 2 / (1 + alpha)).toFloat()
        a1 = (-2 * cos(w) / (1 + alpha)).toFloat()
        a2 = ((1 - alpha) / (1 + alpha)).toFloat()
    }

    fun next(sample: Float): Float {
        above = keep * (above + sample - before)
        before = sample
        val out = b0 * (above + 2 * in1 + in2) - a1 * out1 - a2 * out2
        in2 = in1
        in1 = above
        out2 = out1
        out1 = out
        return out
    }

    private companion object {
        const val RUMBLE_HZ = 20.0
        const val HISS_HZ = 4_000.0
    }
}

/** Steadies the pitches from [PitchFinder], which jump about as a note starts and fades. */
class PitchSmoother {
    private val recent = ArrayDeque<Double>()

    /** [note] is a pitch in semitones, with fractions, or null for silence. Returns what to show, or null for nothing yet. */
    fun next(note: Double?): Double? {
        if (note == null) {
            recent.clear()
            return null
        }
        recent.addLast(note)
        if (recent.size > KEPT) recent.removeFirst()
        // A new note takes over once it's been heard twice, so that a single wrong one is never shown.
        val sameAsNew = recent.takeLastWhile { abs(it - note) < SAME_NOTE }
        if (sameAsNew.size >= 2) {
            while (recent.size > sameAsNew.size) recent.removeFirst()
        }
        if (recent.size < 2) return null
        return recent.sorted()[recent.size / 2]
    }

    private companion object {
        const val KEPT = 5
        const val SAME_NOTE = 0.6
    }
}
