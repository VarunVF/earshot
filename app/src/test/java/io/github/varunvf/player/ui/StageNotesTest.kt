package io.github.varunvf.player.ui

import io.github.varunvf.player.data.Note
import org.junit.Assert.assertEquals
import org.junit.Test

class StageNotesTest {
    private fun note(positionMs: Long?, text: String) = Note(trackId = 1, positionMs = positionMs, text = text, createdAt = 0)
    private val notes = listOf(note(null, "Capo 2"), note(10_000, "Bass"), note(60_000, "Solo"))

    @Test
    fun showsEachNoteFromItsMomentUntilTheNext() {
        val shown = listOf(0L, 9_999, 10_000, 59_999, 60_000, 200_000).map { notes.reachedAt(it)?.text }
        assertEquals(listOf(null, null, "Bass", "Bass", "Solo", "Solo"), shown)
    }

    @Test
    fun leavesOutNotesOnTheWholeSong() = assertEquals(null, listOf(note(null, "Capo 2")).reachedAt(5_000))
}
