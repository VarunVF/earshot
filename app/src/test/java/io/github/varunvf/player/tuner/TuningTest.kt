package io.github.varunvf.player.tuner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TuningTest {
    @Test
    fun namesNotes() {
        assertEquals("A4", Notes.name(69) + Notes.octave(69))
        assertEquals("C4", Notes.name(60) + Notes.octave(60))
        assertEquals("B3", Notes.name(59) + Notes.octave(59))
        assertEquals("E♭" to "D♯", Notes.name(63) to Notes.otherName(63))
        assertNull(Notes.otherName(64))
        assertEquals(82.41, Notes.toHz(40, 440), 0.01)
        assertEquals(69.0, Notes.fromHz(442.0, 442), 1e-9)
    }

    @Test
    fun knowsTuningsByName() {
        assertEquals(listOf(38, 45, 50, 55, 59, 64), Tuning.presets.first { it.name == "Drop D" }.tuning.strings)
        assertEquals("Drop D", Tuning.Standard.with(0, 38).name)
        assertEquals(listOf("E♭", "A♭", "D♭", "G♭", "B♭", "E♭"), Tuning(listOf(39, 44, 49, 54, 58, 63)).names)
        assertEquals("C G C F G E", Tuning(listOf(36, 43, 48, 53, 55, 64)).name)
        // Two with the same strings would get each other's names.
        assertEquals(Tuning.presets.size, Tuning.presets.map { it.tuning }.toSet().size)
    }

    @Test
    fun savesAndReadsTunings() {
        for (preset in Tuning.presets) assertEquals(preset.tuning, Tuning.read(preset.tuning.toString()))
        for (wrong in listOf(null, "", "Drop D", "40 45 x", "40 45 900")) assertNull(wrong, Tuning.read(wrong))
    }

    @Test
    fun picksTheNearestString() {
        assertEquals(0, Tuning.Standard.nearest(38.2))
        assertEquals(1, Tuning.Standard.nearest(43.0))
        assertEquals(5, Tuning.Standard.nearest(80.0))
    }

    @Test
    fun saysHowFarOffANoteIs() {
        assertEquals("In tune", Reading.of(69.04).words)
        assertEquals("12 cents flat", Reading.of(68.88).words)
        assertEquals("30 cents sharp", Reading.of(69.3).words)
        assertEquals("1 semitone flat", Reading.of(39.0, target = 40).words)
        assertEquals("2 semitones sharp", Reading.of(42.1, target = 40).words)
        assertTrue(Reading.of(39.96, target = 40).inTune)
        assertEquals(70, Reading.of(69.6).note)
    }

    @Test
    fun knowsWhichInstrumentATuningIsFor() {
        assertEquals(listOf("Ukulele", "Ukulele low G", "Baritone ukulele"), Instrument.Ukulele.presets.map { it.name })
        for (preset in Tuning.presets) assertEquals(preset.name, preset.instrument, preset.tuning.instrument)
        // Ones that people set themselves.
        assertEquals(Instrument.Bass, Tuning(listOf(26, 31, 36, 41)).instrument)
        assertEquals(Instrument.Ukulele, Tuning(listOf(65, 58, 62, 67)).instrument)
        assertEquals(Instrument.Guitar, Tuning(listOf(36, 43, 48, 53, 55, 64)).instrument)
    }

    @Test
    fun offersPegsOnOneSideWhereTheyExist() {
        val names = Tuning.presets.filter { it.tuning.canBeOneSided && it.tuning.strings.size == 4 }.map { it.name }
        assertEquals(listOf("Bass", "Bass drop D", "Bass half step down"), names)
        assertEquals(true, Tuning.Standard.canBeOneSided)
        assertEquals(false, Tuning(listOf(35, 40, 45, 50, 55, 59, 64)).canBeOneSided)
    }
}
