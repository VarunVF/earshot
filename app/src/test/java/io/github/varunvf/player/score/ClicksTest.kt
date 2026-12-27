package io.github.varunvf.player.score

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
        assertEquals(0L, clicks.moved(1_000, now, order))
    }

    @Test
    fun `is written down and read back`() {
        assertEquals("120 4 2,2,3", clicks.write())
        assertEquals(clicks, Clicks.read("120 4 2,2,3"))
        for (wrong in listOf(null, "", "120 4", "120 4 ", "120 4 2,x", "5 4 2", "120 0 2", "120 4 0", "30 12 " + List(100) { 99 }.joinToString(","))) assertNull(wrong, Clicks.read(wrong))
        assertFalse(clicks.copy(bars = List(2_000) { 16 }).fits)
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
