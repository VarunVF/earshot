package io.github.varunvf.player.chords

import io.github.varunvf.player.tuner.Tuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChordShapesTest {
    private fun tuning(name: String) = Tuning.presets.first { it.name == name }.tuning

    private fun first(name: String, tuning: String = "Standard") = ChordShapes(tuning(tuning)).of(name).firstOrNull()?.toString()?.replace("-", "")

    @Test
    fun `tells chords from words`() {
        for (chord in listOf("G", "Am", "F#m7", "Bbmaj7", "D/F#", "Csus4", "C6/9", "C6/9/G", "E7(#9)", "Am7b5", "Cadd9", "Gm(maj7)", "B♭", "Dm7-5", "N.C.", "CM7", "A+", "D°")) {
            assertTrue(chord, Chord.isName(chord))
        }
        for (word in listOf("Emma", "Add", "Bad", "Go", "Be", "Dad", "Cab", "a", "am", "Face", "Edge", "H", "")) assertFalse(word, Chord.isName(word))
    }

    @Test
    fun `reads the same chord however it's written`() {
        fun same(vararg names: String) = assertEquals(1, names.map { assertNotNull(it, Chord.read(it)); Chord.read(it) }.toSet().size)
        same("C", "Cmaj", "CM")
        same("Cm", "Cmin", "C-")
        same("Cmaj7", "CM7", "CΔ", "CMaj7")
        same("F#m7b5", "Gbø", "F♯m7♭5", "Gbm7(b5)")
        same("Csus", "Csus4", "C4")
        same("Caug", "C+")
        same("Cm(maj7)", "CmM7")
        assertEquals("F♯m7♭5", Chord.pretty("F#m7b5"))
        assertEquals("B♭/A♭", Chord.pretty("Bb/Ab"))
        assertNull(Chord.read("C7alt"))
        assertNull(Chord.read("N.C."))
    }

    @Test
    fun `every stored shape plays its chord`() {
        val shapes = ChordShapes(null)
        for ((key, stored) in ChordShapes.common) {
            @Suppress("UNCHECKED_CAST")
            val chord = Chord(key[0] as Int, key[1] as Set<Int>, key[2] as Set<Int>, key[3] as Int?)
            for (shape in stored) assertTrue("$chord $shape", with(shapes) { shape.plays(chord) })
            assertEquals(stored.first(), shapes.of(chord).first())
        }
    }

    @Test
    fun `every movable shape plays its chord`() {
        val shapes = ChordShapes(null)
        for ((key, movable) in ChordShapes.movable) for (shape in movable) {
            @Suppress("UNCHECKED_CAST")
            val chord = Chord((listOf(4, 9, 2)[shape.indexOfFirst { it != null }] + 5) % 12, key[0] as Set<Int>, key[1] as Set<Int>)
            assertTrue("$chord $shape", with(shapes) { ChordShape(shape.map { it?.plus(5) }).plays(chord) })
        }
    }

    @Test
    fun `slides shapes up the neck for the rest`() {
        assertEquals("242222", first("F#m7"))
        assertEquals("x13231", first("Bbmaj7"))
        assertEquals("x46654", first("C#m"))
        assertEquals("466444", first("G#m"))
        assertEquals("x13331", first("Bb"))
        assertEquals("x13331", first("A#"))
        assertEquals("x32333", first("C9"))
    }

    @Test
    fun `finds something in reach for every kind of chord it knows`() {
        val shapes = ChordShapes(null)
        val kinds = listOf("", "m", "5", "6", "m6", "69", "7", "m7", "maj7", "m(maj7)", "dim", "dim7", "m7b5", "7b5", "7#5", "aug", "sus2", "sus4", "7sus4", "add9", "madd9", "9", "m9", "maj9", "7b9", "7#9", "11", "m11", "13", "maj13")
        for (root in listOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")) for (kind in kinds) {
            val found = shapes.of(root + kind)
            assertTrue(root + kind, found.isNotEmpty())
            for (shape in found) {
                assertTrue("$root$kind $shape", shape.highestFret - shape.lowestFret <= 4)
                assertTrue("$root$kind $shape", with(shapes) { shape.plays(Chord.read(root + kind)!!) })
            }
        }
        for (name in listOf("D/C", "F/G", "Bm/A", "G/F#", "C/D", "Am/F#")) assertTrue(name, shapes.of(name).isNotEmpty())
    }

    @Test
    fun `gives other shapes to pick from`() {
        val shapes = ChordShapes(null).of("G")
        assertTrue(shapes.size > 3)
        assertEquals(shapes.size, shapes.toSet().size)
        assertTrue(ChordShape(listOf(3, 5, 5, 4, 3, 3)) in shapes)
    }

    @Test
    fun `has shapes for other tunings`() {
        assertEquals("000232", first("D", "Drop D"))
        assertEquals("x32010", first("C", "Drop D"))
        // Tuned down, but played and named in the same way.
        assertEquals("320003", first("G", "Half step down"))
        assertEquals("000232", first("D", "Drop C"))
        assertTrue(ChordShape(listOf(5, 5, 5, 5, 5, 5)) in ChordShapes(tuning("Open D")).of("G"))
        assertTrue(ChordShapes(tuning("DADGAD")).of("G").isNotEmpty())
    }

    @Test
    fun `has shapes for the ukulele, and none for a bass`() {
        assertEquals("0003", first("C", "Ukulele"))
        assertEquals("0232", first("G", "Ukulele"))
        assertEquals("2000", first("Am", "Ukulele"))
        assertEquals("2010", first("F", "Ukulele"))
        assertEquals("0003", first("G", "Baritone ukulele"))
        assertNull(first("C", "Bass"))
    }

    @Test
    fun `saves a shape`() {
        val shape = ChordShape(listOf(null, 10, 12, 12, 11, 10))
        assertEquals("x-10-12-12-11-10", shape.toString())
        assertEquals(shape, ChordShape.read(shape.toString()))
        assertNull(ChordShape.read("what"))
        assertEquals(1..5, shape.barre)
        assertNull(ChordShape(listOf(3, 2, 0, 0, 0, 3)).barre)
    }
}
