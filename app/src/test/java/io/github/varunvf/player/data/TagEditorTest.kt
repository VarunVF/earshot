package io.github.varunvf.player.data

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Edits real files, and checks the music in them comes through untouched. */
@RunWith(AndroidJUnit4::class)
class TagEditorTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val editor = TagEditor(context, db.trackDao())

    @After
    fun close() = db.close()

    private fun song(ending: String): Pair<File, Track> {
        val file = File(context.cacheDir, "song.$ending")
        file.writeBytes(javaClass.getResourceAsStream("/audio/tone.$ending")!!.readBytes())
        val track = track(1, "Old", uri = Uri.fromFile(file).toString(), path = file.path, trackNumber = 2003)
        runBlocking { db.trackDao().insertAll(listOf(track)) }
        return file to track
    }

    /** The encoded sound, without any of the tags around it. */
    private fun sound(ending: String, bytes: ByteArray): ByteArray {
        fun number(at: Int, size: Int) = (0 until size).fold(0) { n, i -> (n shl 8) or (bytes[at + i].toInt() and 0xFF) }
        when (ending) {
            "mp3" -> {
                val size = (0 until 4).fold(0) { n, i -> (n shl 7) or bytes[6 + i].toInt() }
                val hasOldTag = String(bytes, bytes.size - 128, 3, Charsets.ISO_8859_1) == "TAG"
                // Padding between the tag and the sound can change.
                val start = (size + 10 until bytes.size).first { bytes[it].toInt() != 0 }
                return bytes.copyOfRange(start, bytes.size - if (hasOldTag) 128 else 0)
            }
            "flac" -> {
                var at = 4
                while (true) {
                    val last = bytes[at].toInt() and 0x80 != 0
                    at += 4 + number(at + 1, 3)
                    if (last) return bytes.copyOfRange(at, bytes.size)
                }
            }
            else -> {
                var at = 0
                while (String(bytes, at + 4, 4, Charsets.ISO_8859_1) != "mdat") at += number(at, 4)
                return bytes.copyOfRange(at + 8, at + number(at, 4))
            }
        }
    }

    @Test
    fun changesTagsAndNothingElse() = runBlocking {
        val wanted = Tags("Été à Paris", "Mira", "Night Bus", "Various", "7", "2021", "Jazz")
        for (ending in listOf("mp3", "flac", "m4a")) {
            val (file, track) = song(ending)
            val before = file.readBytes()

            val updated = editor.write(track, wanted.copy(title = " ${wanted.title} "))
            assertEquals(ending, wanted, editor.read(track))
            assertArrayEquals("the sound in $ending", sound(ending, before), sound(ending, file.readBytes()))
            assertEquals(updated, db.trackDao().get(1))
            assertEquals(Triple("Été à Paris", 2007, file.length()), Triple(updated.title, updated.trackNumber, updated.sizeBytes))

            // Making the tag much bigger means moving the sound along.
            editor.write(track, wanted.copy(album = "x".repeat(20_000)))
            assertArrayEquals("the sound in a longer $ending", sound(ending, before), sound(ending, file.readBytes()))

            // Empty takes a tag out.
            editor.write(track, wanted.copy(album = "", genre = ""))
            assertEquals(wanted.copy(album = "", genre = ""), editor.read(track))
            db.trackDao().deleteIds(listOf(1))
        }
        assertTrue("copies are cleaned up", context.cacheDir.listFiles()!!.none { it.name.startsWith("tags-") })
    }

    @Test
    fun leavesFilesItCannotReadAlone() {
        val (file, track) = song("mp3")
        file.writeText("not music at all, whatever its name says")
        assertThrows(CannotEditException::class.java) { runBlocking { editor.write(track, Tags(title = "New")) } }
        assertEquals("not music at all, whatever its name says", file.readText())
        assertThrows(CannotEditException::class.java) {
            runBlocking { editor.read(track.copy(path = "/x/a.wma", mimeType = "audio/x-ms-wma")) }
        }
    }
}
