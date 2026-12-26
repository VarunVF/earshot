package io.github.varunvf.player.score

import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.track
import io.github.varunvf.player.ui.ScoreViewModel
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** Files and tabs that aren't what Earshot hoped for. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StrangeScoresTest {
    private val app = ApplicationProvider.getApplicationContext<EarshotApp>()
    private val song = track(1, "Harbour Steps", "Earshot")
    private val scores by lazy { ScoreViewModel(app) }
    private var closedBy: Throwable? = null
    private val before = Thread.getDefaultUncaughtExceptionHandler()

    @Before
    fun openSong() {
        Thread.setDefaultUncaughtExceptionHandler { _, e -> closedBy = e }
        runBlocking { app.database.trackDao().insertAll(listOf(song)) }
        scores.open(song)
        settle()
    }

    @After
    fun handBack() = Thread.setDefaultUncaughtExceptionHandler(before)

    /** Lining up long songs is real work, which a busy computer can take far longer over. */
    private fun settle(done: () -> Boolean = { !scores.adding }) {
        val until = System.currentTimeMillis() + 60_000
        do {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        } while (!done() && System.currentTimeMillis() < until)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun pick(name: String, bytes: ByteArray) {
        val file = File(app.cacheDir, name).apply { writeBytes(bytes) }
        scores.add(listOf(Uri.fromFile(file)), inOrder = true)
        settle()
    }

    private fun guitarPro() = checkNotNull(javaClass.getResourceAsStream("/scores/Harbour Steps.gp")).use { it.readBytes() }

    private fun assertRefused() {
        assertNull("The app would have closed", closedBy)
        assertEquals("Earshot can't read that. Try a PDF, picture, Guitar Pro, MusicXML or a text tab", scores.message)
    }

    @Test
    fun `says that it can't read a file that isn't a score`() {
        pick("holiday.zip", Random(1).nextBytes(5_000))
        assertRefused()
    }

    @Test
    fun `says that it can't read half a Guitar Pro file`() {
        pick("half.gp", guitarPro().let { it.copyOf(it.size / 2) })
        assertRefused()
    }

    @Test
    fun `says so when pasted text has no tab`() {
        scores.add("just some words")
        settle()
        assertNull("The app would have closed", closedBy)
        assertEquals("There's no tab in that. It needs a line of dashes for each string", scores.message)
    }

    @Test
    fun `reads a tab with a quiet note in brackets`() {
        scores.add(
            """
            e|--3--(5)--7--|
            B|-------------|
            G|-------------|
            D|-------------|
            A|-------------|
            E|-------------|
            """.trimIndent(),
        )
        settle()
        assertNull("The app would have closed", closedBy)
        assertNotNull(scores.message, scores.sheet)
    }

    @Test
    fun `keeps saying that it's listening when songs change twice`() {
        // The last one is longest, so the first would be done before it if both were being lined up at once.
        val songs = listOf(5, 5, 10).mapIndexed { i, minutes -> track(2L + i, artist = "Earshot", durationMs = minutes * 60_000L) }
        runBlocking { app.database.trackDao().insertAll(songs) }
        // As if they'd been decoded before.
        for (song in songs) for ((folder, size) in listOf("onsets" to song.durationMs / 10, "pitches" to song.durationMs / 40 * 12)) {
            val random = Random(1)
            val heard = ByteArray(size.toInt()) { random.nextInt(128).toByte() }
            File(File(app.cacheDir, folder).apply { mkdirs() }, "${song.id}-${song.sizeBytes}-${song.durationMs}").writeBytes(heard)
        }
        for (song in songs) {
            scores.open(song)
            settle { scores.opened }
            pick("song.gp", guitarPro())
            assertTrue("Not listening to ${song.title}", scores.listening)
        }
        assertNull(scores.message)
        settle { !scores.listening }
        assertFalse("It took too long", scores.listening)
        assertNotNull("It stopped listening without saying what it found", scores.message)
    }
}
