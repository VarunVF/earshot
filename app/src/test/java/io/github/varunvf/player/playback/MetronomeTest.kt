package io.github.varunvf.player.playback

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MetronomeTest {
    private val rate = CountIn.SAMPLE_RATE

    /** Plays [seconds] of sound in the small pieces that the metronome uses, and returns it with its beats. */
    private fun ClickMaker.play(seconds: Double, settings: MetronomeSettings): Pair<ShortArray, List<BeatAt>> {
        val pieces = List((seconds * rate / 256).toInt()) { ShortArray(256) }
        val beats = pieces.flatMap { fill(it, settings) }
        return ShortArray(pieces.size * 256) { pieces[it / 256][it % 256] } to beats
    }

    private fun assertNear(expected: Double, actual: Long) =
        assertTrue("$actual should be within a sample of $expected", abs(actual - expected) <= 1.5)

    /** Where each click starts, and how loud it gets. */
    private fun clicks(sound: ShortArray): List<Pair<Int, Int>> {
        val found = mutableListOf<Pair<Int, Int>>()
        var quiet = rate
        for (i in sound.indices) {
            if (abs(sound[i].toInt()) > 1_000) {
                if (quiet > 200) found += i to 0
                quiet = 0
                found[found.lastIndex] = found.last().first to maxOf(found.last().second, abs(sound[i].toInt()))
            } else quiet++
        }
        return found
    }

    @Test
    fun beatsNeverDrift() {
        // 131 bpm doesn't come to a whole number of samples.
        val (_, beats) = ClickMaker().play(1200.0, MetronomeSettings(131, MetronomeSettings.barOf(3)))
        assertEquals(2620, beats.size)
        beats.forEachIndexed { i, it ->
            assertNear(i * 60.0 * rate / 131, it.frame)
            assertEquals(i % 3, it.beat)
        }
    }

    @Test
    fun loudNormalAndSilentBeatsSoundDifferent() {
        val bar = listOf(Stress.Loud, Stress.Normal, Stress.Silent)
        val (sound, beats) = ClickMaker().play(3.0, MetronomeSettings(120, bar))
        val heard = clicks(sound)
        assertEquals(listOf(0, 1, 3, 4), heard.map { (at, _) -> ((at + 100) / (rate / 2)) })
        assertTrue(heard[0].second > heard[1].second)
        assertEquals(heard[0].second, heard[2].second)
        assertEquals(listOf(0, 1, 2, 0, 1, 2), beats.map { it.beat }.take(6)) // A silent beat still lights up.
    }

    @Test
    fun clicksBetweenBeatsAreEvenAndQuieter() {
        for (count in MetronomeSettings.CLICKS) {
            val (sound, beats) = ClickMaker().play(2.0, MetronomeSettings(60, MetronomeSettings.barOf(4), count))
            val heard = clicks(sound)
            assertEquals(2, beats.size)
            assertEquals(2 * count, heard.size)
            heard.forEachIndexed { i, (at, _) -> assertEquals(i * rate / count.toDouble(), at.toDouble(), 20.0) }
            if (count > 1) assertTrue(heard[1].second < heard[count].second)
        }
    }

    @Test
    fun theFastestClicksStayApart() {
        val (sound, _) = ClickMaker().play(2.0, MetronomeSettings(300, MetronomeSettings.barOf(4), 4))
        assertEquals(40, clicks(sound).size)
    }

    @Test
    fun changesInTheMiddleOfABeat() {
        val maker = ClickMaker()
        val (_, first) = maker.play(0.5, MetronomeSettings(60))
        assertEquals(1, first.size)
        // Half the beat has gone, and the other half goes twice as fast.
        val (_, next) = maker.play(2.0, MetronomeSettings(120, clicks = 3))
        assertEquals(0.75 * rate, next[0].frame.toDouble(), 256.0)
        assertNear(next[0].frame + rate / 2.0, next[1].frame)

        // A shorter bar starts again rather than running past its end.
        val (_, last) = maker.play(2.0, MetronomeSettings(120, MetronomeSettings.barOf(2)))
        assertTrue(last.all { it.beat < 2 })
        assertEquals(1, abs(last[1].beat - last[0].beat))
    }

    @Test
    fun readsWhatWasSavedAndIgnoresNonsense() {
        val bar = listOf(Stress.Loud, Stress.Silent, Stress.Normal)
        assertEquals(MetronomeSettings(90, bar, 3), MetronomeSettings.read(90, "lsn", 3))
        assertEquals(MetronomeSettings(), MetronomeSettings.read(null, null, null))
        assertEquals(MetronomeSettings(300), MetronomeSettings.read(9_000, "", 0))
        assertEquals(MetronomeSettings(), MetronomeSettings.read(null, "n".repeat(13), 5))
    }

    @Test
    fun keepsTheBeatsThatStayWhenTheBarChanges() {
        val settings = MetronomeSettings(bar = listOf(Stress.Normal, Stress.Silent, Stress.Loud))
        assertEquals(listOf(Stress.Normal, Stress.Silent), settings.withBeats(2).bar)
        assertEquals(settings.bar + Stress.Normal, settings.withBeats(4).bar)
        assertEquals(1, settings.withBeats(0).bar.size)
    }
}
