package io.github.varunvf.player.score

import io.github.varunvf.player.data.SongTuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTabTest {
    private fun bars(text: String) = checkNotNull(TextTab.toAlphaTex(text, "Riff", 120)).substringAfter("(4 4)\n").split(" |\n")

    @Test
    fun `works out how long notes last from the space between them`() {
        val tab = """
            Intro
            e|-----------------|-----------------|
            B|-----------------|-1---------------|
            G|---------0-------|-0---------------|
            D|-----2-----------|-2---------------|
            A|-------------3-2-|-3---------------|
            E|-0---------------|-----------------|
        """.trimIndent()
        assertEquals(listOf("(0.6).4 (2.4).4 (0.3).4 (3.5).8 (2.5).8", "(1.2 0.3 2.4 3.5).1"), bars(tab))
    }

    @Test
    fun `reads frets above nine and leaves the words alone`() {
        val tab = "Play it like you mean it\ne|-12--10-|\nB|-------|\nG|-------|\nD|-------|\nA|-------|\nE|-------|\n(repeat x2)"
        assertTrue(bars(tab).single().startsWith("(12.1)"))
    }

    @Test
    fun `says so when there's no tab`() {
        assertNull(TextTab.toAlphaTex("Dear diary,\n- milk\n- eggs", "List", 120))
    }

    /** A tab with [line] on the G string and nothing else. */
    private fun onG(line: String): String {
        val rest = "-".repeat(line.length)
        return listOf("e|$rest|", "B|$rest|", "G|$line|", "D|$rest|", "A|$rest|", "E|$rest|").joinToString("\n")
    }

    @Test
    fun `reads how notes are played`() {
        fun played(line: String) = Regex("""\((.*?)\)\.\d+""").findAll(bars(onG(line.padEnd(24, '-'))).single()).map { it.groupValues[1] }.toList()
        assertEquals(listOf("5.3{h}", "7.3{h}", "5.3"), played("5h7p5"))
        assertEquals(listOf("5.3{sl}", "7.3{ss}", "9.3{sod}"), played("5/7s9\\"))
        assertEquals(listOf("7.3{sib}", "12.3{nh}", "3.3{gh}", "x.3"), played("/7--<12>--(3)--x"))
        assertEquals(listOf("7.3{b (0 4)}", "7.3{b (0 2 0)}", "5.3{v}"), played("7b9---7b8r7---5~~"))
    }

    @Test
    fun `reads the time and the tuning`() {
        val tex = checkNotNull(TextTab.toAlphaTex("Waltz, 3/4 time\n" + onG("0---0---0---").replace("E|", "D|"), "Waltz", 90))
        assertTrue(tex, "\\tuning (E4 B3 G3 D3 A2 D2)" in tex && "\\ts (3 4)\n(0.3).4 (0.3).4 (0.3).4" in tex)
        val flat = checkNotNull(TextTab.toAlphaTex(onG("0---0---0---").replace("e|", "Eb|").replace("B|", "Bb|").replace("G|", "Gb|").replace("D|", "Db|").replace("A|", "Ab|").replace("E|", "Eb|"), "Flat", 90))
        assertTrue(flat, "\\tuning (D#4 A#3 F#3 C#3 G#2 D#2)" in flat)
    }

    private val good = onG("0---0---0---")

    private fun skipped(vararg blocks: String) = TextTab.skipped(blocks.joinToString("\n\n")).map { "$it" }

    @Test
    fun `says which lines were left out, and why`() {
        val typo = good.replace("G|0---0", "G|0---l")
        assertEquals(listOf("Left out lines 8 to 13. Check line 10: G|0---l---0---|"), skipped(good, typo))
        val far = onG("0---".repeat(10) + "q---")
        assertEquals(listOf("Left out lines 8 to 13. Check line 10: …0---0---0---q---|"), skipped(good, far))
        // The rest can still be used.
        assertEquals(1, bars("$good\n\n$typo").size)
        assertEquals(listOf("Left out lines 8 to 12. That's 5 strings together, not 6"), skipped(good, good.lines().drop(1).joinToString("\n")))
        assertEquals(listOf("Left out lines 8 to 11. That's 4 strings together, not 6"), skipped(good, good.lines().drop(2).joinToString("\n")))
        assertEquals(listOf("Left out lines 1 to 12. That's 12 strings together, not 6, or 4 for bass"), skipped("$good\n$good"))
        assertEquals(listOf("Left out lines 1 to 6. Check line 6: Z|------------|"), skipped(good.replace("E|", "Z|")))
    }

    @Test
    fun `doesn't take what's left of a guitar's strings for a bass`() {
        val typo = good.replace("A|------------", "A|--?---------")
        assertNull(TextTab.toAlphaTex(typo, "Riff", 120))
        assertEquals("(0.3).4", bars("$typo\n\n$good").single().substringBefore(" "))
    }

    @Test
    fun `words around the strings aren't left out of anything`() {
        val words = """
            Song: Example Riff
            Tuning: Standard (E A D G B e)
            Capo: None
            -----------------------
            jehfjdkeo: owjdudie
            - play it twice
            - then the solo
            - A-B-A-B
            | Am | G | C | F |
            | Am | G | C | F |
            | Am | G | C | F |
            ------ Verse ------
              Am        G   C
              P.M.---------|
        """.trimIndent()
        assertEquals(emptyList<String>(), skipped(words, good, "Chorus", good, words))
        assertEquals(emptyList<String>(), skipped("$words\n$good\n  1 & 2 & 3 & 4 &\n(repeat x2)"))
        assertEquals(1, bars("$words\n$good\n(repeat x2)").size)
    }

    private val dropD = good.replace("E|", "D|")
    private val standard = "40 45 50 55 59 64"

    private fun tuning(text: String, song: SongTuning?, prefersSong: Boolean = false) = checkNotNull(TextTab.tuning(text, song, prefersSong))

    @Test
    fun `goes by the letters unless the user would rather have the song's tuning`() {
        val song = SongTuning(1, standard, capo = 2)
        val tab = tuning(dropD, song)
        assertEquals(listOf(true, "Drop D", "Standard", "Drop D", 2), listOf(tab.differs, tab.used?.name, tab.songs?.name, tab.written?.name, tab.capo))
        assertEquals("Standard", tuning(dropD, song, prefersSong = true).used?.name)
        val tex = checkNotNull(TextTab.toAlphaTex(dropD, "Riff", 120, tab))
        assertTrue(tex, "\\tuning (E4 B3 G3 D3 A2 D2)\n\\capo 2\n" in tex)
        assertFalse(tuning(good, song).differs)
        // Without a tuning of its own, the song has nothing to say about it.
        assertEquals(listOf("Drop D", false), tuning(dropD, null).run { listOf(used?.name, differs) })
        assertEquals(2, tuning(dropD, SongTuning(1, null, capo = 2)).capo)
    }

    @Test
    fun `without letters, uses the song's tuning`() {
        val bare = good.lines().joinToString("\n") { it.drop(1) }
        assertEquals("Drop D", tuning(bare, SongTuning(1, "38 45 50 55 59 64")).used?.name)
        assertEquals(null, tuning(bare, null).used)
        assertTrue("\\tuning (E4 B3 G3 D3 A2 E2)" in checkNotNull(TextTab.toAlphaTex(bare, "Riff", 120)))
    }

    @Test
    fun `a bass tab keeps its own tuning when the song's is for a guitar`() {
        val bass = good.lines().drop(2).joinToString("\n")
        val tab = tuning(bass, SongTuning(1, "38 45 50 55 59 64", capo = 2))
        assertEquals(listOf("Bass", null, false, 0), listOf(tab.used?.name, tab.songs, tab.differs, tab.capo))
    }

    @Test
    fun `reads a ukulele tab once the song says that's what it is`() {
        val ukulele = listOf("A", "E", "C", "G").joinToString("\n") { "$it|0---2---|" }
        val tab = tuning(ukulele, SongTuning(1, "67 60 64 69"))
        assertFalse(tab.differs)
        assertTrue("\\tuning (A4 E4 C4 G4)" in checkNotNull(TextTab.toAlphaTex(ukulele, "Riff", 120, tab)))
    }

    @Test
    fun `a capo makes every note higher`() {
        fun keys(capo: Int) = Sheet.read(good.toByteArray()) {
            TextTab.toAlphaTex(good, "Riff", 120, tuning(good, SongTuning(1, standard, capo)))
        }.notes.map { it.key }
        assertEquals(listOf(55, 55, 55), keys(0))
        assertEquals(listOf(57, 57, 57), keys(2))
    }
}
