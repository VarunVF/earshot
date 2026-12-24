package io.github.varunvf.player.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTurnsTest {
    private fun turns(vararg turns: Pair<Int, Long>) = PageTurns(turns.map { (page, at) -> PageTurn(page, at) })

    /** Three pages, with the first two played twice. */
    private val song = turns(0 to 0, 1 to 30_000, 0 to 60_000, 1 to 90_000, 2 to 120_000)

    private fun page(turns: PageTurns, at: Long, ahead: Long = 0, vararg parts: LongRange) =
        turns.shown(at, ahead, parts.toList(), 150_000)?.let { it.page to it.next }

    @Test
    fun `follows the song, and shows a page again for a repeat`() {
        assertEquals(0 to 1, page(song, 0))
        assertEquals(0 to 1, page(song, 29_999))
        assertEquals(1 to 0, page(song, 30_000))
        assertEquals(0 to 1, page(song, 60_000))
        assertEquals(1 to 2, page(song, 119_000))
        assertEquals(2 to null, page(song, 149_000))
        assertNull(PageTurns().shown(5_000, 0, emptyList(), 150_000))
    }

    @Test
    fun `turns early`() {
        assertEquals(0 to 1, page(song, 28_900, ahead = 1000))
        assertEquals(1 to 0, page(song, 29_000, ahead = 1000))
    }

    @Test
    fun `stays on a page whose loop ends before the next one`() {
        // Reading ahead must not show page 2, which won't be played.
        for (at in 5_000L..29_999L step 500) assertEquals(0 to null, page(song, at, 2000, 0L..30_000L))
        // Nor should a loop that ends just after the page does make the next one flash up.
        for (at in 5_000L..30_400L step 100) assertEquals(0 to null, page(song, at, 1000, 0L..30_500L))
    }

    @Test
    fun `turns back early when a loop goes back`() {
        val loop = 20_000L..40_000L
        assertEquals(0 to 1, page(song, 25_000, 1000, loop))
        assertEquals(1 to 0, page(song, 35_000, 1000, loop))
        assertEquals(0 to 1, page(song, 39_000, 1000, loop))
        // Past the loop, the song plays on as usual.
        assertEquals(0 to 1, page(song, 70_000, 1000, loop))
    }

    @Test
    fun `goes from part to part`() {
        val parts = arrayOf(5_000L..20_000L, 125_000L..140_000L)
        assertEquals(0 to 2, page(song, 10_000, 1000, *parts))
        assertEquals(2 to 0, page(song, 19_500, 1000, *parts))
        assertEquals(0 to 2, page(song, 139_500, 1000, *parts))
    }

    @Test
    fun `a loop shorter than the time to read ahead still ends`() {
        assertEquals(0 to null, page(song, 10_200, 3000, 10_000L..10_500L))
    }

    @Test
    fun `always has a page from the start`() {
        assertEquals(turns(0 to 0, 1 to 30_000), PageTurns().with(1, 30_000))
        assertEquals(turns(4 to 0, 5 to 30_000), turns(4 to 0).with(5, 30_000))
        assertEquals(turns(3 to 0, 1 to 30_000), PageTurns().with(1, 30_000).changed(0, PageTurn(3, 0)))
    }

    @Test
    fun `tapping again nearby puts a turn right`() {
        assertEquals(turns(0 to 0, 1 to 30_600), turns(0 to 0, 1 to 30_000).with(1, 30_600))
        assertEquals(turns(0 to 0, 1 to 30_000, 2 to 32_000), turns(0 to 0, 1 to 30_000).with(2, 32_000))
        // Even right after the start.
        assertEquals(turns(0 to 0, 2 to 400), turns(0 to 0).with(2, 400))
    }

    @Test
    fun `is kept as text`() {
        assertEquals(song, PageTurns.read(song.toString()))
        assertEquals(turns(0 to 0, 1 to 9), PageTurns.read("0 0\nnonsense\n1 9\n-1 20\n3"))
        assertTrue(PageTurns.read("").isEmpty)
        assertEquals("", PageTurns().toString())
    }

    @Test
    fun `the page being played stays on its side`() {
        val first = Spread(null, null).turn(0, 1)
        assertEquals(Spread(0, 1), first)
        val second = first.turn(1, 2)
        assertEquals(Spread(2, 1, onLeft = false), second)
        assertEquals(Spread(2, 3), second.turn(2, 3))
        assertEquals(Spread(0, 1, onLeft = false), first.turn(1, 0))
        assertEquals(Spread(0, 1, onLeft = false), first.turn(1, null))
        assertEquals(Spread(7, 8), second.turn(7, 8))
    }

    @Test
    fun `finds when a page is played, the nearest time if it repeats`() {
        val turns = PageTurns(listOf(PageTurn(0, 0), PageTurn(1, 10_000), PageTurn(0, 20_000)))
        assertEquals(PageTurn(0, 0), turns.nearest(0, 9_000))
        assertEquals(PageTurn(0, 20_000), turns.nearest(0, 11_000))
        assertEquals(null, turns.nearest(2, 0))
    }

    @Test
    fun `turns stay with their pages in a new order`() {
        val turns = PageTurns(listOf(PageTurn(0, 0), PageTurn(1, 10_000), PageTurn(2, 20_000), PageTurn(1, 30_000)))
        assertEquals(PageTurns(listOf(PageTurn(2, 0), PageTurn(0, 10_000), PageTurn(1, 20_000), PageTurn(0, 30_000))), turns.reordered(listOf(1, 2, 0)))
        // Page 2 is gone, and so are its turns.
        assertEquals(PageTurns(listOf(PageTurn(0, 0), PageTurn(1, 20_000))), turns.reordered(listOf(0, 2)))
    }
}
