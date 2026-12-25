package io.github.varunvf.player.score

import org.junit.Assert.assertEquals
import org.junit.Test

class ScoreTimingTest {
    private val bars = List(8) { PlayedBar(it, 0, it * 2000.0, (it + 1) * 2000.0) }

    @Test
    fun `without marks the score and the song start together`() {
        assertEquals(3000.0, ScoreTiming(bars, emptyList()).songMs(3000.0), 0.01)
    }

    @Test
    fun `one mark moves the whole score`() {
        val timing = ScoreTiming(bars, listOf(BarMark(1, 5000.0)))
        assertEquals(3000.0, timing.songMs(0.0), 0.01)
        assertEquals(0, timing.barAt(4999.0))
        assertEquals(1, timing.barAt(5000.0))
    }

    @Test
    fun `keeps an even tempo between marks, and the last one's after them`() {
        val timing = ScoreTiming(bars, listOf(BarMark(0, 1000.0), BarMark(2, 5000.0), BarMark(4, 10_000.0)))
        assertEquals(3000.0, timing.songMs(2000.0), 0.01)
        assertEquals(7500.0, timing.songMs(6000.0), 0.01)
        assertEquals(12_500.0, timing.songMs(10_000.0), 0.01)
        for (ms in listOf(0.0, 1234.0, 7000.0, 15_000.0)) assertEquals(ms, timing.scoreMs(timing.songMs(ms)), 0.01)
    }

    @Test
    fun `ignores a mark that would send the song backwards`() {
        val timing = ScoreTiming(bars, listOf(BarMark(0, 1000.0), BarMark(3, 500.0), BarMark(9, 90_000.0)))
        assertEquals(listOf(BarMark(0, 1000.0)), timing.marks)
    }

    @Test
    fun `finds the bars between two on the page`() {
        // Bars 0 to 2, then 1 and 2 again, then 3. Each lasts a second.
        val timing = ScoreTiming(listOf(0, 1, 2, 1, 2, 3).mapIndexed { i, bar -> PlayedBar(bar, if (i in 3..4) 1 else 0, i * 1000.0, (i + 1) * 1000.0) }, listOf(BarMark(0, 500.0)))
        assertEquals(1..2, timing.barsBetween(1, 2, nowMs = 0.0))
        assertEquals(1..2, timing.barsBetween(2, 1, nowMs = 0.0))
        // The second time through, which is the only one that goes on to the last bar without going back.
        assertEquals(3..4, timing.barsBetween(1, 2, nowMs = 4_000.0))
        assertEquals(3..5, timing.barsBetween(1, 3, nowMs = 4_000.0))
        assertEquals(0..5, timing.barsBetween(3, 0, nowMs = 0.0))
        assertEquals(null, timing.barsBetween(0, 9, nowMs = 0.0))
        assertEquals(1_500L..3_500L, timing.songRange(1..2))
    }

    @Test
    fun `keeps a loop on its bars when the score is lined up again`() {
        val before = ScoreTiming(bars, listOf(BarMark(0, 1000.0)))
        val after = ScoreTiming(bars, listOf(BarMark(0, 1500.0), BarMark(2, 6000.0)))
        assertEquals(after.songRange(1..2), before.moved(before.songRange(1..2), after))
        // One that was set by ear stays where it is.
        assertEquals(null, before.moved(1_300L..4_100L, after))
    }
}
