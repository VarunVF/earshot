package io.github.varunvf.player.score

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.OnsetBuilder
import io.github.varunvf.player.data.Onsets
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** Reads, draws, plays and lines up two songs written for these tests. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SheetTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val guitarPro = Sheet.read(file("Harbour Steps.gp"))
    private val musicXml = Sheet.read(file("Paper Boats.musicxml"))

    private fun file(name: String) = checkNotNull(javaClass.getResourceAsStream("/scores/$name")).use { it.readBytes() }

    private fun Sheet.layOut(part: Int, notation: Notation) = layOut(context, part, notation, 1080, 2.75f, SheetColours(-1, -1, -1))

    /** A recording that starts late and whose tempo wanders. */
    private fun performance(sheet: Sheet): ScoreTiming {
        var at = 3000.0
        return ScoreTiming(sheet.bars, sheet.bars.mapIndexed { i, bar ->
            BarMark(i, at).also { at += (bar.endMs - bar.startMs) * (1.02 + 0.02 * sin(i / 3.0)) }
        })
    }

    private fun record(sheet: Sheet, timing: ScoreTiming, part: Int = -1, others: Boolean = true): ShortArray {
        val wav = File(context.cacheDir, "take.wav")
        sheet.play(context, part, others, timing, wav)
        val bytes = ByteBuffer.wrap(wav.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(bytes.capacity() - 44, bytes.getInt(40))
        return ShortArray((bytes.capacity() - 44) / 2) { bytes.getShort(44 + it * 2) }
    }

    private fun listen(sound: ShortArray): Onsets {
        fun us(frame: Int) = frame * 1_000_000L / Sheet.SAMPLE_RATE
        return OnsetBuilder(us(sound.size)).apply { sound.forEachIndexed { i, level -> add(us(i), level / 32768f, Sheet.SAMPLE_RATE) } }.build()
    }

    @Test
    fun `reads the parts of both kinds of file`() {
        assertEquals(listOf("Guitar", "Bass", "Drums"), guitarPro.parts.map { it.name })
        assertEquals(listOf(true, true, false), guitarPro.parts.map { it.hasTab })
        assertEquals(29, guitarPro.bars.size)
        assertEquals(listOf("Violin", "Piano"), musicXml.parts.map { it.name })
        assertTrue(musicXml.parts.none { it.hasTab })
        assertEquals(3 * 60_000 / 108.0, musicXml.bars[1].startMs, 0.1)
        assertThrows(Throwable::class.java) { Sheet.read("not a score".toByteArray()) }
    }

    @Test
    fun `draws every part, with a line that moves along each bar`() {
        for (sheet in listOf(guitarPro, musicXml)) for (part in sheet.parts) for (notation in Notation.entries) {
            val layout = sheet.layOut(part.index, notation)
            assertNotNull(layout.draw(layout.pieces.first()))
            for (bar in sheet.bars) {
                val box = checkNotNull(layout.boxes[bar.bar])
                val places = (0..9).map { checkNotNull(layout.cursor(bar.startMs + 0.1 + (bar.endMs - bar.startMs) * it / 10)) }
                assertTrue(places.all { it.x >= box.left && it.top == box.top.toFloat() && it.played == bar.bar })
                assertEquals(places.map { it.x }.sorted(), places.map { it.x })
                assertEquals(bar.bar, layout.barAt(places[0].x, places[0].top + 1))
            }
        }
    }

    @Test
    fun `finds the score in a recording that drifts`() {
        for (sheet in listOf(guitarPro, musicXml)) {
            val timing = performance(sheet)
            val onsets = listen(record(sheet, timing))
            val found = ScoreTiming(sheet.bars, checkNotNull(LineUp.find(sheet.bars, sheet.noteStartsMs, onsets, sheet.bpm, onsets.tempo())))
            val off = sheet.noteStartsMs.map { abs(found.songMs(it) - timing.songMs(it)) }
            assertTrue("Off by up to ${off.max()} ms", off.max() < 80)
        }
    }

    @Test
    fun `doesn't match a score to silence`() {
        assertNull(LineUp.find(guitarPro.bars, guitarPro.noteStartsMs, Onsets(ByteArray(6000)), guitarPro.bpm, null))
    }

    @Test
    fun `plays one part alone, in time with the recording`() {
        val timing = performance(guitarPro)
        val guitar = record(guitarPro, timing, part = 0, others = false)
        val rest = record(guitarPro, timing, part = 0, others = true)
        fun loudest(sound: ShortArray, fromMs: Double, toMs: Double) =
            ((fromMs * 44.1).toInt() until (toMs * 44.1).toInt()).maxOf { abs(sound[it].toInt()) }
        // Silent until the first bar, which starts with a guitar note.
        assertTrue(loudest(guitar, 0.0, 2990.0) < 30)
        assertTrue(loudest(guitar, 3000.0, 3100.0) > 1000)
        // The guitar's part on its own still falls on its own notes, right to the end.
        val onsets = listen(guitar)
        val last = timing.songMs(guitarPro.bars.last().startMs)
        assertTrue(((last / 10).toInt() - 3..(last / 10).toInt() + 5).maxOf { onsets.strengths[it].toInt() } > 40)
        assertTrue(rest.indices.any { it < guitar.size && rest[it] != guitar[it] })
    }

    @Test
    fun `turns a text tab into the same notes as the Guitar Pro file`() {
        val text = String(file("Harbour Steps.txt"))
        val sheet = Sheet.read(text.toByteArray()) { TextTab.toAlphaTex(text, "Harbour Steps", 116) }
        assertEquals(guitarPro.bars.size, sheet.bars.size)
        val timing = performance(guitarPro)
        val onsets = listen(record(guitarPro, timing))
        val found = ScoreTiming(sheet.bars, checkNotNull(LineUp.find(sheet.bars, sheet.noteStartsMs, onsets, sheet.bpm, onsets.tempo())))
        for (i in sheet.bars.indices) assertEquals(timing.songMs(guitarPro.bars[i].startMs), found.songMs(sheet.bars[i].startMs), 60.0)
    }
}
