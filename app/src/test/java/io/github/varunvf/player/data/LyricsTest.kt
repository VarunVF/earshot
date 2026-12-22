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
}
