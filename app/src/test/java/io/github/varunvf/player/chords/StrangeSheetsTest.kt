package io.github.varunvf.player.chords

import io.github.varunvf.player.score.TextTab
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

    @Test
    fun `reads many spaces in curly brackets quickly`() {
        for (line in listOf("{c:" + " ".repeat(2_000) + "x", "{c" + " ".repeat(40_000) + "x")) {
            val took = measureTimeMillis { ChordText.read(line) }
            assertTrue("$took ms", took < 1_000)
        }
        assertEquals("[Play softly]", ChordText.read("{ c :  Play softly  }").sheet.lines.single().text)
    }

    @Test
    fun `reads a chord name that goes on and on as words`() {
        val name = "C" + "sus4".repeat(12_000)
        assertEquals(name, ChordText.read(name).sheet.lines.single().text)
        assertEquals(null, Chord.read(name))
    }

    @Test
    fun `looks for a tab among many spaces quickly`() {
        val took = measureTimeMillis { TextTab.toAlphaTex("a\n" + " ".repeat(100_000) + "x\nb", "Tide", 90) }
        assertTrue("$took ms", took < 1_000)
    }

    @Test
    fun `leaves out lines too long for Android to look through`() {
        val tab = List(6) { "|--3--5--|" }.joinToString("\n")
        val long = "|" + "-".repeat(200_000) + "|"
        assertTrue(TextTab.isTab("$long\n\n$tab"))
        assertEquals(false, TextTab.isTab(List(6) { long }.joinToString("\n")))
        assertEquals(emptyList<Any>(), TextTab.skipped(List(6) { long }.joinToString("\n")))
    }
}
