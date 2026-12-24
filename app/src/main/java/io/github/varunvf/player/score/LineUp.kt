package io.github.varunvf.player.score

import io.github.varunvf.player.data.Onsets
import io.github.varunvf.player.data.Pitches
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Finds where a score's bars fall in a recording, by looking for its notes among the sounds that start there. */
object LineUp {
    /**
     * Marks for [bars], or null if the score doesn't seem to match. [pitches] can be left out, but a song with a
     * steady beat may then come out a beat early or late. Slow, so call it off the main thread.
     */
    fun find(bars: List<PlayedBar>, notes: List<SheetNote>, onsets: Onsets, pitches: Pitches?, scoreBpm: Double, heardBpm: Int?): List<BarMark>? {
        if (bars.isEmpty() || onsets.strengths.isEmpty()) return null
        val starts = notes.map { it.startMs }.distinctBy { (it / Onsets.STEP_MS).roundToInt() }
        if (starts.size < FEWEST_NOTES) return null
        val sound = Sound(onsets.strengths)
        // The tempo could have been heard at half or double the score's.
        val guesses = heardBpm?.let { heard -> listOf(0.5, 1.0, 2.0).map { it * scoreBpm / heard }.filter { it in SHORTEST..LONGEST } }.orEmpty()
        // Many bands tune down, and tabs often don't say so.
        val keys = if (pitches == null) listOf(null) else keys(notes, pitches).map { Harmony(notes, pitches, it) }
        fun bestOf(stretches: List<Double>): Path? =
            stretches.flatMap { stretch -> keys.mapNotNull { follow(bars, starts, sound, it, stretch) } }.maxByOrNull { it.strength }
                ?.takeIf { it.strength / starts.size >= CLEAR && (it.agreement ?: 1f) >= AGREEING }

        val best = (if (guesses.isEmpty()) null else bestOf(guesses)) ?: bestOf(ANY_TEMPO) ?: return null
        return bars.indices.map { BarMark(it, best.steps[it] * Onsets.STEP_MS.toDouble()) }
    }

    /** [agreement] is how alike the chords are on average, from about 0 to 1. */
    private class Path(val steps: IntArray, val strength: Float, val agreement: Float?)

    /**
     * The best way through the whole song, bar by bar. Each bar can take a little more or less than [stretch] times as
     * long as in the score. Looking at the whole song keeps a repeated riff from being taken for another.
     */
    private fun follow(bars: List<PlayedBar>, notes: List<Double>, sound: Sound, harmony: Harmony?, stretch: Double): Path? {
        val size = sound.size
        val from = Array(bars.size) { ShortArray(size) }
        var before = FloatArray(size)
        for ((k, bar) in bars.withIndex()) {
            val now = FloatArray(size) { Float.NEGATIVE_INFINITY }
            val here = notes.filter { it >= bar.startMs - 1 && it < bar.endMs - 1 }.map { ((it - bar.startMs) * stretch / Onsets.STEP_MS).roundToInt() }
            val chords = harmony?.along(bar, stretch, size)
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
                if (chords != null) best += chords[t / STEPS_IN_CHORD]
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
        val agreement = harmony?.run { bars.indices.map { k -> along(bars[k], stretch, size)[steps[k] / STEPS_IN_CHORD] / slices(bars[k]) }.average().toFloat() / CHORDS_COUNT }
        return Path(steps, strength, agreement)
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

    /** How many semitones the recording is above the score: none, and the likeliest other if that isn't it. */
    private fun keys(notes: List<SheetNote>, pitches: Pitches): List<Int> {
        val written = FloatArray(Pitches.NOTES)
        for (note in notes) if (note.key != null) written[note.key.mod(Pitches.NOTES)] += (note.endMs - note.startMs).toFloat()
        val heard = FloatArray(Pitches.NOTES)
        for ((i, strength) in pitches.strengths.withIndex()) heard[i % Pitches.NOTES] += strength.toFloat()
        val likeliest = (-FURTHEST_KEY..FURTHEST_KEY).maxBy { by -> written.indices.sumOf { (written[it] * heard[(it + by).mod(Pitches.NOTES)]).toDouble() } }
        return listOf(0, likeliest).distinct()
    }

    /** How well the chords in the score agree with the ones in the recording. */
    private class Harmony(private val notes: List<SheetNote>, pitches: Pitches, private val key: Int) {
        private val count = pitches.strengths.size / Pitches.NOTES
        private val heard = Array(count) { step -> centred(FloatArray(Pitches.NOTES) { pitches.strengths[step * Pitches.NOTES + it].toFloat() }) }

        /** For a bar that starts at each [Pitches.STEP_MS] of a recording that's [size] steps of [Onsets.STEP_MS] long. */
        fun along(bar: PlayedBar, stretch: Double, size: Int): FloatArray {
            val sums = FloatArray(size / STEPS_IN_CHORD + 1)
            val slices = slices(bar)
            val long = (bar.endMs - bar.startMs) / slices
            for (slice in 0 until slices) {
                val from = bar.startMs + slice * long
                val chord = chordIn(from, from + long) ?: continue
                val offset = ((slice + 0.5) * long * stretch / Pitches.STEP_MS).toInt()
                for (t in sums.indices) {
                    val there = heard.getOrNull(t + offset) ?: continue
                    var alike = 0f
                    for (note in chord.indices) alike += chord[note] * there[note]
                    sums[t] += alike * CHORDS_COUNT
                }
            }
            return sums
        }

        fun slices(bar: PlayedBar) = ((bar.endMs - bar.startMs) / SLICE_MS).roundToInt().coerceAtLeast(1)

        /** Null if nothing's playing. */
        private fun chordIn(fromMs: Double, toMs: Double): FloatArray? {
            val chord = FloatArray(Pitches.NOTES)
            for (note in notes) {
                if (note.startMs >= toMs) break
                val lasts = minOf(note.endMs, toMs) - maxOf(note.startMs, fromMs)
                if (note.key == null || lasts <= 0) continue
                chord[(note.key + key).mod(Pitches.NOTES)] += lasts.toFloat()
                // Most instruments also sound a fifth, more quietly.
                chord[(note.key + key + 7).mod(Pitches.NOTES)] += lasts.toFloat() * OVERTONE
            }
            return if (chord.all { it == 0f }) null else centred(chord)
        }

        /** So that unrelated chords come out at about nothing, and the same one at 1. */
        private fun centred(chord: FloatArray): FloatArray {
            val mean = chord.average().toFloat()
            for (i in chord.indices) chord[i] -= mean
            val length = sqrt(chord.sumOf { (it * it).toDouble() }).toFloat()
            if (length > 0) for (i in chord.indices) chord[i] /= length
            return chord
        }
    }

    private const val STEPS_IN_CHORD = (Pitches.STEP_MS / Onsets.STEP_MS).toInt()
    private const val SLICE_MS = 250.0
    private const val OVERTONE = 0.3f
    private const val FURTHEST_KEY = 3

    /** How many times as much a chord counts as the start of a note. */
    private const val CHORDS_COUNT = 4f

    private const val FEWEST_NOTES = 16

    /** How far into the recording the score can start. */
    private const val LATEST_START_MS = 60_000

    /** For when the tempo that was heard doesn't lead anywhere: how long the recording could take over the score. */
    private val ANY_TEMPO = listOf(1.0, 0.95, 1.05, 0.9, 1.1, 0.85, 1.15, 0.8, 1.2)
    private const val SHORTEST = 0.7
    private const val LONGEST = 1.4

    /** How much a bar can differ from the usual length, and how much is nothing much. */
    private const val GIVE = 0.12
    private const val EASY = 0.04
    private const val STRONGEST = 4f

    /** How much stronger than any old moment the notes have to land, on average. */
    private const val CLEAR = 0.6f

    /** How alike the chords have to be. The right song came to 0.5 or more in trials, and the wrong one 0.2. */
    private const val AGREEING = 0.3f
}
