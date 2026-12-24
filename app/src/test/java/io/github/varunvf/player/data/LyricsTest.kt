package io.github.varunvf.player.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LyricsTest {
    private fun Lyrics.asPairs() = lines.map { it.timeMs to it.text }

    @Test
    fun readsTimedLyrics() {
        val lyrics = Lyrics.parse(
            """
            [ar:Kavi]
            [offset:+500]
            [00:12.50]Second <00:12.60>line
            [00:01.5][01:00]Chorus
            [00:05]
            a stray line
            """.trimIndent(),
        )!!
        assertTrue(lyrics.synced)
        assertEquals(
            listOf(1000L to "Chorus", 4500L to "", 12_000L to "Second line", 59_500L to "Chorus"),
            lyrics.asPairs(),
        )
        assertEquals(-1, lyrics.lineAt(999))
        assertEquals(0, lyrics.lineAt(1000))
        assertEquals(3, lyrics.lineAt(600_000))
    }

    @Test
    fun readsPlainLyrics() {
        val lyrics = Lyrics.parse("\n[Verse 1]\nOne\n\nTwo\n\n")!!
        assertFalse(lyrics.synced)
        assertEquals(listOf("[Verse 1]", "One", "", "Two"), lyrics.lines.map { it.text })
        assertNull(Lyrics.parse(" \n \n"))
    }

    @Test
    fun readsSyncedId3Frame() {
        val frame = ByteArrayOutputStream()
        frame.write(byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(2, 1, 0))
        for ((time, text) in listOf(500 to "One", 2000 to "Two")) {
            frame.write(text.toByteArray() + byteArrayOf(0))
            frame.write(ByteBuffer.allocate(4).putInt(time).array())
        }
        assertEquals(listOf(500L to "One", 2000L to "Two"), Id3Lyrics.synced(frame.toByteArray())!!.asPairs())
        assertNull(Id3Lyrics.synced(byteArrayOf(3, 1)))
        assertNull(Id3Lyrics.unsynced(byteArrayOf(1, 0, 0, 0, 0)))
    }

    @Test
    fun readsLyricsInsideFiles() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        suspend fun lyricsIn(name: String): Lyrics? {
            val file = File(context.cacheDir, name)
            javaClass.getResourceAsStream("/audio/$name")!!.use { input -> file.outputStream().use(input::copyTo) }
            return SongFile(context).lyrics(track(1, uri = Uri.fromFile(file).toString(), path = file.path))
        }
        assertEquals(listOf(null to "Première ligne", null to "Second line"), lyricsIn("tone.mp3")?.asPairs())
        assertEquals(listOf(100L to "First line", 500L to "Second line"), lyricsIn("tone.flac")?.asPairs())
        assertEquals(listOf(null to "Plain words"), lyricsIn("tone.m4a")?.asPairs())

        // A file next to the song wins over what's inside it.
        File(context.cacheDir, "tone.lrc").writeText("[00:01.00]From the file")
        assertEquals(listOf(1000L to "From the file"), lyricsIn("tone.mp3")?.asPairs())
    }

    private fun lines(vararg lines: Pair<Long?, String>) = Lyrics(lines.map { (time, text) -> LyricLine(time, text) })

    @Test
    fun `finds the long gaps in the singing`() {
        val song = lines(1_000L to "One", 5_000L to "", 9_000L to "Two", 12_000L to "", 13_000L to "", 30_000L to "Three", 40_000L to "")
        assertEquals(listOf(3..4), song.gaps(44_000))
        assertEquals(listOf(3..4, 6..6), song.gaps(60_000))
    }

    @Test
    fun `an empty line without a time isn't a gap, nor is one before words that might be sung then`() {
        assertEquals(emptyList<IntRange>(), lines(1_000L to "One", null to "", 30_000L to "Two").gaps(31_000))
        assertEquals(emptyList<IntRange>(), lines(1_000L to "One", 5_000L to "", null to "Two", 30_000L to "Three").gaps(31_000))
        assertEquals(listOf(1..1), lines(1_000L to "One", 5_000L to "", null to "[Chorus]", 30_000L to "Two").gaps(31_000))
        assertEquals(emptyList<IntRange>(), lines(null to "One", null to "", null to "Two").gaps(60_000))
    }

    @Test
    fun `a long intro is a gap too`() {
        assertEquals(listOf(0..0), lines(null to "[Verse]", 8_000L to "One").withIntro().gaps(9_000))
        for (none in listOf(lines(4_000L to "One"), lines(0L to "", 8_000L to "One"), lines(null to "One", 8_000L to "Two"), lines(null to "One"))) {
            assertEquals(none, none.withIntro())
        }
    }
}
