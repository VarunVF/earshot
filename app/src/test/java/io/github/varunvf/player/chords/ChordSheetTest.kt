package io.github.varunvf.player.chords

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.LyricLine
import io.github.varunvf.player.data.Lyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChordSheetTest {
    /** Such as "G:0 D:2 | Fold the morning", with the word that each chord is above. */
    private fun ChordLine.shown() = chords.joinToString(" ") { "${it.name}:${it.word}" } + " | " + text

    private fun read(text: String) = ChordText.read(text).sheet.lines.map { it.shown() }

    private fun line(timeMs: Long?, text: String, vararg chords: Pair<String, Int>) = ChordLine(timeMs, text, chords.map { (name, word) -> PlacedChord(name, word) })

    @Test
    fun `reads chords above the words`() {
        assertEquals(
            listOf(" | [Verse 1]", "G:0 D:3 | Fold the morning into sails", "Em:1 C:4 | And let the river go"),
            read("[Verse 1]\nG                D\nFold the morning into sails\n    Em           C\nAnd let the river go"),
        )
    }

    @Test
    fun `reads chords among the words`() {
        assertEquals(listOf("G:0 D:3 | Fold the morning into sails", "Am:1 C:3 | Oh morning light"), read("[G]Fold the morning [D]into sails\nOh morn[Am]ing light [C]"))
        assertEquals(listOf(" | [Chorus]", "G:0 | Sail"), read("{title: Paper Boats}\n{soc}\n[G]Sail\n{eoc}"))
    }

    @Test
    fun `reads what websites add`() {
        assertEquals(listOf("G:0 D:1 | One two"), read("[ch]G[/ch]   [ch]D[/ch]\nOne two"))
        assertEquals(listOf("G:0 D:1 | One two", " | Three"), read("G\u00A0\u00A0\u00A0D\r\nOne two\r\nThree"))
        // Tabs, and an empty line after every line.
        assertEquals(listOf("G:0 D:2 | One two three"), read("G\tD\nOne two three"))
        assertEquals(listOf("G:0 | One", "D:0 | Two"), read("G\n\nOne\n\nD\n\nTwo\n"))
    }

    @Test
    fun `reads parts with only chords`() {
        assertEquals(listOf(" | [Intro]", "G:0 D:0 Em:0 | ", " | ", "G:0 | One"), read("Intro: G  D  Em\n\n\nG\nOne"))
        assertEquals(listOf("G:0 D:0 G:0 D:0 | "), read("| G | D | x2"))
        assertEquals(listOf("G:0 D:0 | ", "C:0 | "), read("G - D\nC"))
        // Bar lines aren't above anything.
        assertEquals(listOf("G:0 | ", " | One"), read("| G |\nOne"))
        assertEquals(listOf("G:0 D/F#:1 | One two"), read("(G)  D/F#*\nOne two"))
    }

    @Test
    fun `reads chords in brackets with spaces inside`() {
        assertEquals(listOf("G:0 | One two", "Em:1 | Three four"), read("G\nOne two\n    [ Em ]\nThree four"))
        assertEquals(listOf(" | One", "Em:0 | "), read("One\n\n[ Em ]").filter { it != " | " })
        assertEquals(listOf(" | [Fade-out]"), read("[ Fade-out ]"))
    }

    @Test
    fun `reads the many ways people write chords, and keeps what it can't`() {
        assertEquals(listOf(" | [hold]", "G:0 D:1 | One two"), read("G   D   (hold)\nOne two"))
        assertEquals(listOf("G:0 D:1 C#º:2 | One two three"), read("*G* D!  C#º\nOne two three"))
        assertEquals(listOf("G:0 D:1 | One two"), read("G // D //\nOne two"))
        assertEquals(listOf(" | Capo 2", " | G 320003", " | G D let ring", " | One (two)"), read("Capo 2\nG 320003\nG  D  let ring\nOne (two)"))
    }

    @Test
    fun `puts wrapped lines back together`() {
        val sheet = "D\n Paper boats in every single \n       [ Em ]\nharbour now\nA\nI said: \"Hello!\", and \nwaved\n (whispered)\nBm\nThe tide went out with\n all of them"
        assertEquals(
            listOf("D:0 Em:6 | Paper boats in every single harbour now", "A:0 | I said: \"Hello!\", and waved", " | [whispered]", "Bm:0 | The tide went out with all of them"),
            read(sheet),
        )
        // Lines that end where they should stay as they are.
        assertEquals(listOf(" | One two", " | three four", " | Five six"), read("One two\nthree four\nFive six"))
        assertEquals(listOf(" | One two.", " | three four", " | Five six"), read("One two. \nthree four\nFive six"))
        // Nor does it mean anything in a sheet without capitals.
        assertEquals(listOf(" | one two", " | three four"), read("one two \nthree four"))
    }

    @Test
    fun `reads words set in to go under bar lines`() {
        assertEquals(listOf("D:0 Bm:1 | Sailing! Slowly ..."), read("|  D  |  %  | Bm | % |\n   Sailing!    Slowly ..."))
        assertEquals(listOf("D:0 Bm:0 | ", " | Sailing"), read("| D | % | Bm | % |\n Sailing"))
    }

    @Test
    fun `puts chords past the end after the last word`() {
        assertEquals(listOf("G:0 C:2 D:2 | One two"), read("G         C  D\nOne two"))
    }

    @Test
    fun `leaves out tab, and says so`() {
        val read = ChordText.read("e|--0--2--3--|\nB|-----------|\nG\nOne")
        assertEquals(2, read.tabLines)
        assertEquals(listOf("G:0 | One"), read.sheet.lines.map { it.shown() })
        assertFalse(ChordText.read("Just words\nA line").hasChords)
    }

    @Test
    fun `writes a sheet that reads the same`() {
        val sheet = ChordSheet(
            listOf(
                line(null, "[Intro]"),
                line(null, "", "G" to 0, "D" to 0, "G" to 0),
                line(null, "One without chords"),
                line(null, ""),
                line(null, "I am so tired", "F#m7b5" to 0, "Bbmaj7" to 1, "C" to 3, "D" to 4, "E" to 4),
                line(null, "I am", "C" to 0, "D" to 0, "E" to 1),
                line(null, "Wonderful", "C" to 0, "D" to 0),
            ),
        )
        assertEquals(sheet, ChordText.read(ChordText.write(sheet)).sheet)
        assertEquals("C D\nWonderful", ChordText.write(sheet).lines().takeLast(2).joinToString("\n"))
        assertEquals(sheet, ChordSheet.read(sheet.write()))
        assertNull(ChordSheet.read("nonsense"))
    }

    @Test
    fun `moves chords between words and lines`() {
        val sheet = ChordSheet(listOf(line(null, "One two three", "G" to 0, "D" to 2), line(null, "Four five", "C" to 1)))
        fun moved(line: Int, chord: Int, toLine: Int, word: Int) = sheet.moved(line, chord, toLine, word).lines.map { it.shown() }
        assertEquals("G:0 D:1 | One two three", moved(0, 1, 0, 1)[0])
        assertEquals("G:2 D:2 | One two three", moved(0, 0, 0, 2)[0])
        assertEquals("G:0 D:0 | One two three", moved(0, 1, 0, 0)[0])
        assertEquals(listOf("D:2 | One two three", "G:1 C:1 | Four five"), moved(0, 0, 1, 1))
        assertEquals("G:0 Am:1 D:2 | One two three", sheet.plus(0, 1, "Am").lines[0].shown())
    }

    @Test
    fun `estimates when chords change inside a line`() {
        val sheet = ChordSheet(
            listOf(
                line(10_000, "abcd efghi", "G" to 0, "D" to 1),
                line(20_000, "abcd efghi", "G" to 0, "C" to 2),
                line(30_000, "", "Em" to 0, "D" to 0),
                line(null, "Not timed", "A" to 0),
                line(40_000, "abcd efghi", "G" to 1),
            ),
        )
        assertEquals(
            listOf(10_000L to "G", 15_000L to "D", 20_000L to "G", 29_200L to "C", 30_000L to "Em", 35_000L to "D", 45_000L to "G"),
            sheet.changes(50_000).map { it.timeMs to it.name },
        )
        // A time that the user has set moves the ones around it out of the way.
        val set = sheet.withAfter(0, 1, 2_000).withAfter(1, 0, 9_500)
        assertEquals(listOf(10_000L, 12_000L, 29_500L, 29_500L), set.changes(50_000).take(4).map { it.timeMs })
    }

    @Test
    fun `doesn't spread chords into a long pause`() {
        val lines = List(5) { line(it * 5_000L, "abcd efghi", "G" to 0, "D" to 1) } + line(60_000, "abcd efghi", "C" to 0)
        assertEquals(24_000L, ChordSheet(lines).changes(65_000)[9].timeMs)
    }

    @Test
    fun `keeps the times of lines that are still there`() {
        val old = ChordSheet(
            listOf(line(1_000, "One two", "G" to 0), line(2_000, "Three"), line(3_000, "One two", "D" to 0), line(4_000, "Four")),
        ).withAfter(0, 0, 300)
        val new = ChordSheet(listOf(line(null, "New"), line(null, "One, two!", "G" to 0), line(null, "Threee"), line(null, "one two", "C" to 0), line(null, "Four"))).keepingTimes(old)
        assertEquals(listOf(null, 1_000L, null, 3_000L, 4_000L), new.lines.map { it.timeMs })
        assertEquals(300L, new.lines[1].chords[0].afterMs)
        val lyrics = Lyrics(listOf(LyricLine(500, "Four"), LyricLine(700, "")))
        assertEquals(500L, new.keepingTimes(ChordSheet.of(lyrics)).lines.last().timeMs)
    }
}
