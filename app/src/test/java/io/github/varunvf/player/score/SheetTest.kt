package io.github.varunvf.player.score

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.OnsetBuilder
import io.github.varunvf.player.data.Onsets
import io.github.varunvf.player.data.PitchBuilder
import io.github.varunvf.player.data.Pitches
import io.github.varunvf.player.data.Section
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

    private fun record(sheet: Sheet, timing: ScoreTiming, parts: Set<Int> = sheet.parts.indices.toSet()): ShortArray {
        val wav = File(context.cacheDir, "take.wav")
        sheet.play(context, parts, timing, wav)
        val bytes = ByteBuffer.wrap(wav.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(bytes.capacity() - 44, bytes.getInt(40))
        return ShortArray((bytes.capacity() - 44) / 2) { bytes.getShort(44 + it * 2) }
    }

    private fun listen(sound: ShortArray): Onsets {
        fun us(frame: Int) = frame * 1_000_000L / Sheet.SAMPLE_RATE
        return OnsetBuilder(us(sound.size)).apply { sound.forEachIndexed { i, level -> add(us(i), level / 32768f, Sheet.SAMPLE_RATE) } }.build()
    }

    private fun pitches(sound: ShortArray): Pitches {
        fun us(frame: Int) = frame * 1_000_000L / Sheet.SAMPLE_RATE
        return PitchBuilder(us(sound.size)).apply { sound.forEachIndexed { i, level -> add(us(i), level / 32768f, Sheet.SAMPLE_RATE) } }.build()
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
    fun `leaves room for bar numbers`() {
        val strings = listOf("e", "B", "G", "D", "A", "E").joinToString("\n") { "$it|" + "0---0---0---0---|".repeat(120) }
        val long = Sheet.read(strings.toByteArray()) { TextTab.toAlphaTex(strings, "Long", 100) }
        assertEquals(120, long.bars.size)
        val layout = long.layOut(0, Notation.Tab)
        for (piece in layout.pieces.takeLast(4)) {
            val drawn = checkNotNull(layout.draw(piece))
            assertTrue((0 until drawn.height).all { drawn.getPixel(0, it) == 0 })
        }
    }

    @Test
    fun `finds the score in a recording that drifts`() {
        for (sheet in listOf(guitarPro, musicXml)) {
            val timing = performance(sheet)
            val recording = record(sheet, timing)
            val onsets = listen(recording)
            val found = ScoreTiming(sheet.bars, checkNotNull(LineUp.find(sheet.bars, sheet.notes, onsets, pitches(recording), sheet.bpm, onsets.tempo())))
            val off = sheet.notes.map { abs(found.songMs(it.startMs) - timing.songMs(it.startMs)) }
            assertTrue("Off by up to ${off.max()} ms", off.max() < 80)
        }
    }

    @Test
    fun `finds a tab of only the guitar, tuned differently, and turns down another song`() {
        val timing = performance(guitarPro)
        val recording = record(guitarPro, timing)
        val onsets = listen(recording)
        val pitches = pitches(recording)
        val guitar = guitarPro.notes.filter { it.part == 0 }.map { it.copy(key = it.key?.plus(1)) }
        val found = ScoreTiming(guitarPro.bars, checkNotNull(LineUp.find(guitarPro.bars, guitar, onsets, pitches, guitarPro.bpm, onsets.tempo())))
        for (bar in guitarPro.bars) assertEquals(timing.songMs(bar.startMs), found.songMs(bar.startMs), 80.0)
        assertNull(LineUp.find(musicXml.bars, musicXml.notes, onsets, pitches, musicXml.bpm, onsets.tempo()))
    }

    @Test
    fun `doesn't match a score to silence`() {
        assertNull(LineUp.find(guitarPro.bars, guitarPro.notes, Onsets(ByteArray(6000)), Pitches(ByteArray(18_000)), guitarPro.bpm, null))
    }

    @Test
    fun `plays one part alone, in time with the recording`() {
        val timing = performance(guitarPro)
        val guitar = record(guitarPro, timing, setOf(0))
        val rest = record(guitarPro, timing, setOf(1, 2))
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
        val recording = record(guitarPro, timing)
        val onsets = listen(recording)
        val found = ScoreTiming(sheet.bars, checkNotNull(LineUp.find(sheet.bars, sheet.notes, onsets, pitches(recording), sheet.bpm, onsets.tempo())))
        for (i in sheet.bars.indices) assertEquals(timing.songMs(guitarPro.bars[i].startMs), found.songMs(sheet.bars[i].startMs), 60.0)
    }

    @Test
    fun `reads slides, bends and hammer-ons from a text tab`() {
        val rest = "-".repeat(24)
        val text = listOf("e", "B", "G", "D", "A", "D").joinToString("\n") { "$it|" + (if (it == "G") "5h7p5--7b9r7--5/7~~-<12>-" else rest) + "|" }
        val sheet = Sheet.read(text.toByteArray()) { TextTab.toAlphaTex(text, "Tricks", 100) }
        assertEquals(1, sheet.bars.size)
        // Seven frets, but the second end of a slide isn't picked again.
        assertEquals(6, sheet.notes.size)
        assertNotNull(sheet.layOut(0, Notation.Tab).run { draw(pieces.first()) })
    }

    @Test
    fun `puts the names of sections over their bars`() {
        val timing = ScoreTiming(guitarPro.bars, listOf(BarMark(0, 3000.0)))
        val layout = guitarPro.layOut(context, 0, Notation.Tab, 1080, 2.75f, SheetColours(-1, -1, -1), labelled = true)
        fun section(name: String, startMs: Double, endMs: Double) = Section(0, 1, name, startMs.toLong(), endMs.toLong())
        fun start(bar: Int) = timing.songMs(guitarPro.bars[bar].startMs)
        val labels = layout.labels(
            listOf(
                section("Talking", 0.0, 2000.0),
                section("Hard bit", start(2) + 150, start(4)),
                section("Same bit", start(2) - 150, start(3)),
                section("Middle of a bar", (start(5) + start(6)) / 2, start(8)),
                section("verse", start(8), start(12)), // The file has a heading for this.
                section("Applause", start(28) + 60_000, start(28) + 90_000),
            ),
            timing,
        )
        // The score says the last one itself, but it can still be tapped.
        assertEquals(listOf("Hard bit · Same bit", "Middle of a bar", ""), labels.map { it.text })
        assertEquals(listOf(listOf("Hard bit", "Same bit"), listOf("Middle of a bar"), listOf("verse")), labels.map { l -> l.sections.map { it.name } })
        val box = checkNotNull(layout.boxes[2])
        assertEquals(box.left.toFloat() to box.top.toFloat(), labels[0].x to labels[0].top)
        assertTrue(labels[1].x > checkNotNull(layout.boxes[5]).left + 100)
        // There's room for them.
        assertTrue(layout.boxes.filterNotNull().minOf { it.top } >= Sheet.LABEL_ROOM * 2.75)
        assertTrue(layout.boxes[3]!!.top - layout.boxes[2]!!.bottom >= Sheet.LABEL_ROOM * 2.75)
    }
}
