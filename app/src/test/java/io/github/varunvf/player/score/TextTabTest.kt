package io.github.varunvf.player.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTabTest {
    private fun bars(text: String) = checkNotNull(TextTab.toAlphaTex(text, "Riff", 120)).substringAfter("(E4 B3 G3 D3 A2 E2)\n").split(" |\n")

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
}
