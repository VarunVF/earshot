package io.github.varunvf.player.score

import io.github.varunvf.player.data.Practice
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The metronome for PDFs and pictures that have no song. */
class ClicksTest {
    /** Half a second to a beat, so 2 seconds to a bar. */
    private val clicks = Clicks(120, 4, listOf(2, 2, 3))

    @Test
    fun `turns each page after its bars`() {
        assertEquals(PageTurns(listOf(PageTurn(0, 0), PageTurn(1, 4_000), PageTurn(2, 8_000))), clicks.turns)
        assertEquals(14_000L, clicks.lengthMs)
        assertEquals(listOf(0, 0, 1, 3, 0), listOf(0L, 499, 500, 1_999, 2_000).map(clicks::beatAt))
        assertEquals(2, clicks.usualBars)
    }

    @Test
    fun `moves things to the same beat`() {
        val slower = clicks.copy(bpm = 60)
        assertEquals(listOf(0L, 2_000L, 9_000L, 28_000L), listOf(0L, 1_000, 4_500, 14_000).map { clicks.moved(it, slower) })
        assertEquals(8_000L..16_000L, clicks.moved(4_000L..8_000L, slower))
        // A loop of a whole page still is one when the page has more bars or fewer.
        assertEquals(6_000L..8_000L, clicks.moved(4_000L..8_000L, clicks.copy(bars = listOf(3, 1, 3))))
        // The last of three pages is first now, and the first one has gone.
        val order = listOf(2, 1)
        val now = clicks.reordered(order, 3)
        assertEquals(listOf(3, 2, 2), now.bars)
        assertEquals(0L..6_000L, clicks.moved(8_000L..14_000L, now, order))
        assertEquals(7_000L, clicks.moved(5_000, now, order))
        assertEquals("the first page has gone, so to the one after it", 6_000L, clicks.moved(1_000, now, order))
    }

    @Test
    fun `what was on a page that has gone goes to the nearest one`() {
        val four = Clicks(120, 4, listOf(1, 2, 3, 4)) // They start at 0, 2, 6 and 12 seconds, and end at 20.
        val order = listOf(0, 3)
        val now = four.reordered(order, 2)
        assertEquals(listOf(1, 4), now.bars)
        assertEquals("a note", 2_000L, four.moved(7_000, now, order))
        assertEquals("a loop that ends there", 0L..2_000L, four.moved(0L..12_000L, now, order))
        assertEquals("a loop that starts there", 2_000L..10_000L, four.moved(6_000L..20_000L, now, order))
        assertEquals("a loop of only what has gone", true, four.moved(2_000L..12_000L, now, order).run { first == last })
        // Even if the pages on either side have changed places.
        assertEquals(true, four.moved(2_000L..12_000L, four.reordered(listOf(3, 0), 2), listOf(3, 0)).run { first == last })
        assertEquals("the last page", 0L, four.moved(15_000, four.reordered(listOf(0), 1), listOf(0)))
        assertEquals("none are left", 0L, four.moved(15_000, four.reordered(emptyList(), 1), emptyList()))
    }

    @Test
    fun `a page's start stays its start at a much slower tempo`() {
        val fast = Clicks(290, 4, listOf(3, 3, 3))
        val slow = fast.copy(bpm = 30)
        for ((from, to) in fast.turns.turns zip slow.turns.turns) assertEquals(to.songMs, fast.moved(from.songMs, slow))
        for ((from, to) in fast.turns.turns zip slow.turns.turns) if (from.songMs > 0) assertEquals(to.songMs, fast.moved(from.songMs - 1, slow))
    }

    @Test
    fun `moves a loop that has only a start or an end`() {
        val slower = clicks.copy(bpm = 60)
        fun loop(start: Long?, end: Long?) = Practice(1, loopStartMs = start, loopEndMs = end).moved(clicks, slower).run { loopStartMs to loopEndMs }
        assertEquals(8_000L to null, loop(4_000, null))
        assertEquals(null to 8_000L, loop(null, 4_000))
        assertEquals(null to null, loop(null, null))
        val several = Practice(1).withParts(listOf(0L..4_000L, 8_000L..14_000L)).moved(clicks, slower)
        assertEquals(listOf(0L..8_000L, 16_000L..28_000L), several.partList)
        assertEquals(60, several.bpm)
    }

    @Test
    fun `is written down and read back`() {
        assertEquals("120 4 2,2,3", clicks.write())
        assertEquals(clicks, Clicks.read("120 4 2,2,3"))
        for (wrong in listOf(null, "", "120 4", "120 4 ", "120 4 2,x", "5 4 2", "120 0 2", "120 4 0")) assertNull(wrong, Clicks.read(wrong))
        // One that's too long to play can still be put right.
        val long = clicks.copy(bars = List(2_000) { 16 })
        assertFalse(long.fits)
        assertEquals(long, Clicks.read(long.write()))
    }

    @Test
    fun `clicks on every beat, and louder on the first`() {
        val wav = File.createTempFile("clicks", ".wav")
        clicks.play(wav)
        val sound = java.nio.ByteBuffer.wrap(wav.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply { position(44) }.asShortBuffer()
        assertEquals(14 * 22_050, sound.limit())
        fun loudness(ms: Int) = (0 until 200).maxOf { abs(sound[ms * 22_050 / 1000 + it].toInt()) }
        for (beat in 0 until 28) {
            assertTrue("Beat $beat", if (beat % 4 == 0) loudness(beat * 500) > 25_000 else loudness(beat * 500) in 15_000..25_000)
            assertEquals(0, loudness(beat * 500 + 250))
        }
        wav.delete()
    }
}
