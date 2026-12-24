package io.github.varunvf.player.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TypedLyricsTest {
    private fun lyrics(vararg lines: Pair<Long?, String>) = Lyrics(lines.map { (time, text) -> LyricLine(time, text) })

    private fun enter(text: String, before: Lyrics? = null) = TypedLyrics.enter(text, before)!!

    @Test
    fun keepsPlainWordsAsTheyAre() {
        val typed = enter("\n[Verse: both]\nOne\n\n[by: the river]\nTwo\n\n")
        assertEquals(lyrics(null to "[Verse: both]", null to "One", null to "", null to "[by: the river]", null to "Two"), typed)
        assertEquals(typed, TypedLyrics.read(TypedLyrics.write(typed)))
        assertNull(TypedLyrics.enter(" \n\n"))
        assertNull(TypedLyrics.read(""))
    }

    @Test
    fun usesTimesThatWerePasted() {
        val pasted = enter("[ar:Kavi]\n[offset:500]\n[00:01.50]One\n[Bridge]\n\n[00:03]Two\nnot timed")
        assertEquals(lyrics(1000L to "One", null to "[Bridge]", null to "", 2500L to "Two", null to "not timed"), pasted)
        assertEquals(pasted, TypedLyrics.read(TypedLyrics.write(pasted)))
        // A chorus that's written once, with all of its times.
        assertEquals(
            lyrics(1000L to "Chorus", null to "", 2000L to "Verse", 3000L to "Chorus"),
            enter("[00:01][00:03]Chorus\n\n[00:02]Verse"),
        )
    }

    @Test
    fun keepsHalfTimedAndLongSongs() {
        val half = lyrics(null to "[Intro]", 1234L to "One", null to "Two", 7_260_005L to "Three")
        assertEquals("[Intro]\n[00:01.234]One\nTwo\n[121:00.005]Three", TypedLyrics.write(half))
        assertEquals(half, SavedLyrics(1, TypedLyrics.write(half), typed = true).read())
    }

    @Test
    fun editingKeepsTheTimesOfOtherLines() {
        val before = lyrics(1000L to "Down by the harbor", 2000L to "Lights go out", null to "", 3000L to "We wait", 4000L to "Lights go out")
        // One put right, one added, one taken out and one that's something else now.
        assertEquals(
            lyrics(1000L to "Down by the harbour", 2000L to "Lights go out", null to "Oh", null to "", 4000L to "Lights go out"),
            enter("Down by the harbour\nLights go out\nOh\n\nLights go out", before),
        )
        assertEquals(lyrics(null to "Another", null to "song", null to "", null to "entirely", null to "here"), enter("Another\nsong\n\nentirely\nhere", before))
        // Times that were typed win over ones that can't be right any more.
        assertEquals(
            lyrics(1000L to "Down by the harbor", 3500L to "Lights go out", null to "", null to "We wait", 4000L to "Lights go out"),
            enter("Down by the harbor\n[00:03.5]Lights go out\n\nWe wait\nLights go out", before),
        )
    }

    @Test
    fun timesLinesInOrder() {
        val words = lyrics(null to "[Verse]", null to "One", null to "", null to "Two", null to "Three")
        assertEquals(1, words.firstUntimed())
        assertEquals(3, words.sungAfter(1))
        assertNull(words.sungBefore(1))
        assertNull(words.sungAfter(4))
        val timed = words.withTime(1, 1000).withTime(3, 2000).withTime(4, 3000)
        assertNull(timed.firstUntimed())
        assertEquals(1000L..3000L, timed.roomFor(3))
        assertEquals(3000L..Long.MAX_VALUE, timed.withTime(4, 5000).withTime(3, 3000).roomFor(4))
        // Tapping the first line late means that the ones after it have to be tapped again.
        assertEquals(lyrics(null to "[Verse]", 2500L to "One", null to "", null to "Two", 3000L to "Three"), timed.withTime(1, 2500))
        assertEquals(lyrics(null to "[Verse]", 1000L to "One", null to "", null to "Two", 1500L to "Three"), timed.withTime(4, 1500))
        assertEquals(listOf(null, 0L, null, 1000L, 2000L), timed.shifted(-5000).lines.map { it.timeMs })
        assertEquals(words, timed.withoutTimes())
    }

    @Test
    fun aFolderOfFilesLeavesTypedLyricsAlone() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = FolderProvider(File(context.filesDir, "Earshot")).apply { register(context) }
        for (name in listOf("Tide", "Lune")) File(storage.folder, "$name.lrc").writeText("[00:01]From the file")
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        db.trackDao().insertAll(listOf(track(1, "Tide", path = "/x/Tide.mp3"), track(2, "Lune", path = "/x/Lune.mp3")))
        val notes = NotesRepository(context, db)
        notes.saveTypedLyrics(1, lyrics(null to "Typed"))
        assertEquals(1, notes.addLyricsFolder(FolderProvider.TREE))
        assertEquals(lyrics(null to "Typed"), notes.savedLyrics(1).first())
        assertEquals(lyrics(1000L to "From the file"), notes.savedLyrics(2).first())

        // What was taken away can be put back.
        val before = notes.removeLyrics(1)!!
        assertNull(notes.savedLyrics(1).first())
        notes.putBackLyrics(before)
        assertEquals(lyrics(null to "Typed"), notes.savedLyrics(1).first())
        db.close()
    }
}
