package io.github.varunvf.player.tuner

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PitchFinderTest {
    private val finder = PitchFinder(RATE)

    /** [parts] says how loud the note's lowest part is, then the one at twice its pitch, and so on. */
    private fun sound(hz: Double, vararg parts: Double, level: Double = 0.2, noise: Double = 0.0, fade: Double = 0.0): FloatArray {
        val random = Random(1)
        return FloatArray(PitchFinder.WINDOW) { i ->
            val t = i / RATE.toDouble()
            // Hardly any instrument or microphone reaches higher than this.
            val wave = parts.withIndex().filter { (n) -> hz * (n + 1) < 15_000 }.sumOf { (n, loud) -> loud * sin(2 * PI * hz * (n + 1) * t + n) } * exp(-fade * t)
            (level * wave / parts.sum() + noise * random.nextGaussian()).toFloat()
        }
    }

    private fun centsOff(hz: Double, sound: FloatArray): Double =
        100 * (Notes.fromHz(checkNotNull(finder.find(sound)) { "No note at $hz Hz" }.hz, 440) - Notes.fromHz(hz, 440))

    @Test
    fun findsEveryNoteFromABassToAPiccolo() {
        for (note in 23..108) {
            // Not quite in tune, so that it isn't only right for whole notes.
            val hz = Notes.toHz(note, 440) * 1.007
            val plain = centsOff(hz, sound(hz, 1.0))
            val rich = centsOff(hz, sound(hz, 1.0, 0.7, 0.5, 0.3, 0.2))
            assertEquals("Plain ${Notes.name(note)}${Notes.octave(note)}", 0.0, plain, 1.5)
            assertEquals("Rich ${Notes.name(note)}${Notes.octave(note)}", 0.0, rich, 1.5)
        }
    }

    @Test
    fun findsLowStringsWhoseLowestPartIsFaint() {
        for (hz in listOf(41.2, 61.7, 73.4, 82.4, 110.0)) {
            assertEquals("$hz", 0.0, centsOff(hz, sound(hz, 0.15, 1.0, 0.8, 0.4, 0.3, 0.2, fade = 4.0, noise = 0.005)), 2.0)
        }
    }

    @Test
    fun hearsAQuietNote() = assertEquals(0.0, centsOff(196.0, sound(196.0, 1.0, 0.5, 0.3, level = 0.002)), 1.0)

    @Test
    fun findsNothingInSilenceOrNoise() {
        assertNull(finder.find(FloatArray(PitchFinder.WINDOW)))
        assertNull(finder.find(FloatArray(PitchFinder.WINDOW) { 0.3f }))
        assertNull(finder.find(sound(440.0, 1.0, level = 0.0, noise = 0.1)))
    }

    /** What's heard in a string played softly, [level] loud, near noise that's [noise] loud. */
    private fun follow(level: Double, noise: Double, hum: Double = 0.0): List<Double?> {
        val random = Random(2)
        val follower = NoteFollower(RATE, Tuning.Standard)
        var rumble = 0.0
        return List(120) { step ->
            follower.next(FloatArray(STEP) {
                val t = (step * STEP + it) / RATE.toDouble()
                // It's plucked after a second.
                val string = if (t < 1) 0.0 else exp(-0.5 * (t - 1)) * listOf(0.6, 1.0, 0.5, 0.3).withIndex().sumOf { (n, loud) -> loud * sin(2 * PI * 110 * (n + 1) * t + n) }
                // Rooms are louder at the bottom.
                rumble = 0.98 * rumble + 0.2 * random.nextGaussian()
                (level * string + noise * rumble + hum * sin(2 * PI * 100 * t)).toFloat()
            })
        }
    }

    @Test
    fun hearsSoftPlayingInARoomWithNoise() {
        for ((level, noise) in listOf(0.002 to 0.0005, 0.0002 to 0.00005)) {
            val heard = follow(level, noise)
            assertTrue("Before it's played: $heard", heard.take(20).all { it == null })
            val notes = heard.subList(28, 60).filterNotNull()
            assertTrue("Heard ${notes.size} of 32", notes.size > 24)
            assertTrue("$notes", notes.all { abs(Notes.fromHz(it, 440) - 45) < 0.3 })
        }
    }

    @Test
    fun leavesOutTheRoom() {
        assertEquals("Noise", 0, follow(level = 0.0, noise = 0.01).count { it != null })
        // Soft enough that a string would have to stand out from it.
        assertEquals("A hum", 0, follow(level = 0.0, noise = 0.00001, hum = 0.0003).count { it != null })
    }

    @Test
    fun steadiesTheNoteAndLeavesOutASingleWrongOne() {
        val smoother = PitchSmoother()
        val shown = listOf(45.3, 45.1, 57.0, 45.0, 45.0, 45.1, 50.0, 50.1, null, 50.0).map(smoother::next)
        assertNull(shown[0])
        assertTrue("$shown", shown.subList(1, 7).all { it != null && it in 45.0..45.3 })
        assertTrue("$shown", shown[7]!! >= 50.0)
        assertEquals(listOf(null, null), shown.takeLast(2))
    }

    private companion object {
        const val RATE = 44_100
        const val STEP = 2048
    }
}
