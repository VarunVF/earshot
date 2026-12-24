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
}
