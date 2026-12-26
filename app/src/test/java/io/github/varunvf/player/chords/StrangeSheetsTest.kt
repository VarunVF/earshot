package io.github.varunvf.player.chords

import kotlin.system.measureTimeMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text that people may paste by mistake. It's read again after each letter typed, on the main thread. */
class StrangeSheetsTest {
    @Test
    fun `reads a long line with an open bracket quickly`() {
        val line = "Words (" + "la".repeat(500)
        val took = measureTimeMillis { ChordText.read(line) }
        assertTrue("$took ms", took < 1_000)
    }

    @Test
    fun `reads chords with a wide space before them`() {
        val read = ChordText.read("Out on the water \n\u3000[Em]")
        assertEquals(listOf("Em"), read.sheet.lines.flatMap { it.chords }.map { it.name })
    }
}
