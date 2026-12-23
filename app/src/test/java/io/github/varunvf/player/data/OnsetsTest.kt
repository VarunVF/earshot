package io.github.varunvf.player.data

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnsetsTest {
    private val rate = 22_050

    private fun listen(seconds: Int, sound: (Double) -> Double): Onsets {
        val builder = OnsetBuilder(seconds * 1_000_000L)
        for (i in 0 until seconds * rate) builder.add(i * 1_000_000L / rate, sound(i.toDouble() / rate).toFloat(), rate)
        return builder.build()
    }

    /** A drum on each beat and a quieter tick between, over a held chord. */
    private fun band(bpm: Double, firstBeat: Double): (Double) -> Double = { t ->
        val beat = 60 / bpm
        val since = (t - firstBeat).mod(beat)
        val sinceTick = (t - firstBeat - beat / 2).mod(beat)
        val drum = if (t < firstBeat) 0.0 else sin(2 * PI * 80 * since) * exp(-since * 25) * 0.6
        val tick = if (t < firstBeat) 0.0 else sin(2 * PI * 3_000 * sinceTick) * exp(-sinceTick * 80) * 0.15
        drum + tick + 0.1 * sin(2 * PI * 440 * t) + 0.1 * sin(2 * PI * 554 * t)
    }

    @Test
    fun findsTheTempoAndTheBeats() {
        for (bpm in listOf(88, 97, 120, 141)) {
            val onsets = listen(30, band(bpm.toDouble(), firstBeat = 0.3))
            assertEquals(bpm, onsets.tempo())
            val beat = 60_000.0 / bpm
            for (found in onsets.beats(bpm)) {
                val off = (found - 300 + beat / 2).mod(beat) - beat / 2
                assertTrue("$bpm bpm: $found is $off ms off the beat", abs(off) <= 30)
            }
        }
    }

    @Test
    fun followsTheTempoItIsTold() {
        val onsets = listen(30, band(120.0, firstBeat = 0.3))
        assertEquals(1_000.0, onsets.beats(60).zipWithNext { a, b -> b - a }.average(), 10.0)
    }

    @Test
    fun saysNothingWhenThereIsNoBeat() {
        val random = Random(1)
        assertNull(listen(30) { 0.0 }.tempo())
        assertNull(listen(30) { random.nextGaussian() * 0.1 }.tempo())
        assertNull(listen(30) { sin(2 * PI * 440 * it) * 0.3 }.tempo())
        assertNull(listen(3, band(120.0, 0.0)).tempo()) // Too short to tell.
        assertEquals(emptyList<Long>(), Onsets(ByteArray(0)).beats(120))
    }
}
