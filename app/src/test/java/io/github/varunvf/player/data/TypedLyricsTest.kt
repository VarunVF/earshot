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

    private fun enter(text: String) = TypedLyrics.enter(text)!!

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
    fun changingALineKeepsTheTimesOfTheOthers() {
        val before = lyrics(1000L to "One", 2000L to "", 3000L to "Three")
        assertEquals(lyrics(1000L to "Uno", null to "dos", 2000L to "", 3000L to "Three"), before.withWords(0, TypedLyrics.words("Uno\ndos")))
        assertEquals(lyrics(null to "Zero", 1000L to "One", 2000L to "", 3000L to "Three"), before.withLines(0, listOf("Zero")))
        assertEquals(lyrics(1000L to "One", 2000L to "", 3000L to "Three", null to "Four"), before.withLines(3, listOf("Four")))
        assertEquals(lyrics(1000L to "One", 3000L to "Three"), before.without(1))
        assertEquals(lyrics(1000L to "One", null to "", null to "Three"), before.withoutTimes(1))
        assertEquals(lyrics(1000L to "One", null to "", 3000L to "Three"), before.withoutTimes(1, 1))
        // Nothing typed is a gap, and times don't count as words.
        assertEquals(listOf(""), TypedLyrics.words(" "))
        assertEquals(listOf("One"), TypedLyrics.words("[00:01.234]One"))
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
        assertEquals(words, timed.withoutTimes(0))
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

    @Test
    fun `songs with the same file name get the lyrics from their own album's folder`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = FolderProvider(File(context.filesDir, "Albums")).apply { register(context) }
        for (album in listOf("One", "Two")) File(storage.folder, album).apply { mkdirs() }.resolve("01.lrc").writeText("[00:01]From $album")
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        db.trackDao().insertAll(listOf("One", "Two", "Three").mapIndexed { i, album -> track(i + 1L, "Song", path = "/x/$album/01.mp3") })
        val notes = NotesRepository(context, db)
        assertEquals(2, notes.addLyricsFolder(FolderProvider.TREE))
        assertEquals(lyrics(1000L to "From One"), notes.savedLyrics(1).first())
        assertEquals(lyrics(1000L to "From Two"), notes.savedLyrics(2).first())
        assertNull(notes.savedLyrics(3).first())
        db.close()
    }

    @Test
    fun `lyrics go to the right album with a picked folder, or with folders for each disc`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = FolderProvider(File(context.filesDir, "Discs")).apply { register(context) }
        val albums = listOf("One", "Two", "Three/CD1", "Four/CD1")
        for (album in albums) File(storage.folder, album).apply { mkdirs() }.resolve("01.lrc").writeText("[00:01]From $album")
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        // A song from a picked folder only has its file's name as its path.
        db.trackDao().insertAll(albums.mapIndexed { i, album -> track(i + 1L, "Song", folder = "Music/$album", path = if (i < 2) "01.mp3" else "/x/$album/01.mp3") })
        val notes = NotesRepository(context, db)
        assertEquals(4, notes.addLyricsFolder(FolderProvider.TREE))
        albums.forEachIndexed { i, album -> assertEquals(lyrics(1000L to "From $album"), notes.savedLyrics(i + 1L).first()) }
        db.close()
    }
}
