package io.github.varunvf.player.ui

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultCoverTest {
    private fun look(title: String) = CoverDesign.of(title, null).run { listOf(colours, pattern, quarterTurns, tiles) }

    @Test
    fun takesInitialsFromTheFirstTwoWords() {
        val expected = mapOf(
            "Good Kid - Wall (Official Video)" to "GK",
            "gemini_generated_media_1" to "GG",
            "needLe Leo need × 初音ミク" to "NL",
            "初音ミク" to "初",
            "Tide" to "T",
            "03 - élan vital" to "ÉV",
            "1999" to "19",
            "…" to "",
        )
        assertEquals(expected, expected.mapValues { CoverDesign.initials(it.key) })
    }

    @Test
    fun songsWithSimilarNamesLookDifferent() {
        val names = (1..200).map { "gemini_generated_media_$it" }
        assertTrue(names.map(::look).distinct().size > 195)
        assertEquals(look(names[0]), look(names[0]))
        // Neighbours in a list seldom share even a colour.
        assertTrue(names.map { CoverDesign.of(it, null).colours }.zipWithNext().count { (a, b) -> a == b } < 40)
    }

    @Test
    fun lettersStandOutOnEveryColour() {
        val colours = (1..500).map { CoverDesign.of("Song $it", null).colours }.distinct()
        assertEquals(12, colours.size)
        for ((from, to) in colours) for (colour in listOf(from, to)) {
            assertTrue("$colour", 1.05f / (colour.luminance() + 0.05f) >= 3.5f)
        }
    }
}
