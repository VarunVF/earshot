package io.github.varunvf.player.tuner

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Notes are numbered as MIDI does: 69 is the A that's usually 440 Hz, and each semitone up is one more. */
object Notes {
    // The names musicians use most.
    private val names = listOf("C", "C♯", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")
    private val otherNames = mapOf(1 to "D♭", 3 to "D♯", 6 to "G♭", 8 to "G♯", 10 to "A♯")
    private val letters = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)

    fun name(note: Int): String = names[note.mod(12)]

    /** What else a black key is called, such as D♯ for E♭. */
    fun otherName(note: Int): String? = otherNames[note.mod(12)]

    /** The C in the middle of a piano starts octave 4. */
    fun octave(note: Int): Int = note.floorDiv(12) - 1

    /** A pitch as a note, with fractions for how far it is from the nearest. [a] is the pitch of A in Hz. */
    fun fromHz(hz: Double, a: Int): Double = 69 + 12 * ln(hz / a) / ln(2.0)

    fun toHz(note: Int, a: Int): Double = a * 2.0.pow((note - 69) / 12.0)

    /** Reads "E♭2". */
    fun parse(text: String): Int {
        val shift = if ('♭' in text) -1 else if ('♯' in text) 1 else 0
        return letters.getValue(text.first()) + shift + (text.last().digitToInt() + 1) * 12
    }
}

/** What an instrument's strings are tuned to, from the lowest on a guitar held as usual to the highest. */
data class Tuning(val strings: List<Int>) {
    private val preset: Preset? get() = presets.firstOrNull { it.tuning == this }

    /** What people call it, or its notes if it has no name. */
    val name: String get() = preset?.name ?: names.joinToString(" ")

    /** For a tuning that isn't a preset, the likeliest from how many strings there are and how low they go. */
    val instrument: Instrument
        get() = preset?.instrument ?: when {
            strings.size in 4..5 && strings.min() < LOWEST_ON_A_SMALL_GUITAR -> Instrument.Bass
            strings.size == 4 -> Instrument.Ukulele
            else -> Instrument.Guitar
        }

    /** Whether some of these instruments have all their pegs on one side. */
    val canBeOneSided: Boolean get() = strings.size == 6 || (strings.size == 4 && instrument == Instrument.Bass)

    /** Each string's note, spelled to suit the tuning. */
    val names: List<String> get() = preset?.names ?: strings.map(Notes::name)

    /** Moves one string up or down, as far as [STRING_NOTES] allows. */
    fun with(string: Int, note: Int) = Tuning(strings.toMutableList().also { it[string] = note.coerceIn(STRING_NOTES) })

    /** The string that's nearest to [note]. */
    fun nearest(note: Double): Int = strings.indices.minBy { abs(strings[it] - note) }

    /** For saving. [read] brings it back. */
    override fun toString() = strings.joinToString(" ")

    class Preset(val name: String, notes: String, val instrument: Instrument = Instrument.Guitar) {
        private val written = notes.split(' ')
        val tuning = Tuning(written.map(Notes::parse))
        val names = written.map { it.dropLast(1) }
    }

    companion object {
        val STRING_NOTES = 16..88
        private val STRING_COUNTS = 1..12
        private const val LOWEST_ON_A_SMALL_GUITAR = 36

        val Standard = Tuning(listOf(40, 45, 50, 55, 59, 64))

        val presets: List<Preset> = listOf(
            Preset("Standard", "E2 A2 D3 G3 B3 E4"),
            Preset("Drop D", "D2 A2 D3 G3 B3 E4"),
            Preset("Half step down", "E♭2 A♭2 D♭3 G♭3 B♭3 E♭4"),
            Preset("Whole step down", "D2 G2 C3 F3 A3 D4"),
            Preset("Drop C♯", "C♯2 G♯2 C♯3 F♯3 A♯3 D♯4"),
            Preset("Drop C", "C2 G2 C3 F3 A3 D4"),
            Preset("Drop B", "B1 F♯2 B2 E3 G♯3 C♯4"),
            Preset("Double drop D", "D2 A2 D3 G3 B3 D4"),
            Preset("DADGAD", "D2 A2 D3 G3 A3 D4"),
            Preset("Open G", "D2 G2 D3 G3 B3 D4"),
            Preset("Open D", "D2 A2 D3 F♯3 A3 D4"),
            Preset("Open E", "E2 B2 E3 G♯3 B3 E4"),
            Preset("7-string", "B1 E2 A2 D3 G3 B3 E4"),
            Preset("Bass", "E1 A1 D2 G2", Instrument.Bass),
            Preset("Bass drop D", "D1 A1 D2 G2", Instrument.Bass),
            Preset("Bass half step down", "E♭1 A♭1 D♭2 G♭2", Instrument.Bass),
            Preset("5-string bass", "B0 E1 A1 D2 G2", Instrument.Bass),
            Preset("Ukulele", "G4 C4 E4 A4", Instrument.Ukulele),
            Preset("Ukulele low G", "G3 C4 E4 A4", Instrument.Ukulele),
            Preset("Baritone ukulele", "D3 G3 B3 E4", Instrument.Ukulele),
        )

        /** Null if it isn't a tuning. */
        fun read(text: String?): Tuning? {
            val strings = text?.split(' ')?.map { it.toIntOrNull() ?: return null } ?: return null
            return Tuning(strings).takeIf { strings.size in STRING_COUNTS && strings.all(STRING_NOTES::contains) }
        }
    }
}

enum class Instrument {
    Guitar,
    Bass,
    Ukulele,
    ;

    val presets: List<Tuning.Preset> get() = Tuning.presets.filter { it.instrument == this }
}

/** For instruments whose players read a different note from the one that sounds. */
enum class Transposition(val label: String, val instruments: String, val semitones: Int) {
    Concert("As they sound", "Piano, guitar, violin, flute", 0),
    BFlat("B♭ instruments", "Trumpet, clarinet, tenor sax", 2),
    EFlat("E♭ instruments", "Alto and baritone sax", 9),
    F("F instruments", "French horn, cor anglais", 7),
    A("A instruments", "Clarinet in A", 3),
}

data class TunerSettings(
    /** Whether to listen for the strings in [tuning], rather than for any note. */
    val guitar: Boolean = false,
    /** Whether to find which string is played, rather than wait for the one the user picks. */
    val auto: Boolean = true,
    val tuning: Tuning = Tuning.Standard,
    val transposition: Transposition = Transposition.Concert,
    /** The numbers of strings to show with every peg on one side. */
    val oneSided: Set<Int> = emptySet(),
)

/** How a sound compares with the note it's meant to be. */
data class Reading(
    /** The note that it's nearest to, or that the string should be. */
    val note: Int,
    /** Hundredths of a semitone too high, or too low if it's below zero. */
    val cents: Double,
) {
    val inTune: Boolean get() = abs(cents) <= IN_TUNE_CENTS

    /** Such as "12 cents flat". From a semitone away, it says how many. */
    val words: String
        get() {
            val way = if (cents < 0) "flat" else "sharp"
            val semitones = (abs(cents) / 100).roundToInt()
            val whole = abs(cents).roundToInt()
            return when {
                inTune -> "In tune"
                whole >= 100 -> "$semitones ${if (semitones == 1) "semitone" else "semitones"} $way"
                else -> "$whole cents $way"
            }
        }

    companion object {
        /** Closer than most people can hear. */
        const val IN_TUNE_CENTS = 5.0

        /** Compares a [pitch], as [Notes.fromHz] gives it, with the note nearest to it, or with [target]. */
        fun of(pitch: Double, target: Int = pitch.roundToInt()) = Reading(target, (pitch - target) * 100)
    }
}
