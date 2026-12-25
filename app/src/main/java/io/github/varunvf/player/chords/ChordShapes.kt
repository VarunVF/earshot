package io.github.varunvf.player.chords

import io.github.varunvf.player.tuner.Instrument
import io.github.varunvf.player.tuner.Tuning
import kotlin.math.abs

/** Where the fingers go for a chord: the fret for each string from the lowest, 0 if it's open, or null if it isn't played. */
data class ChordShape(val frets: List<Int?>) {
    /** For saving. [read] brings it back. */
    override fun toString() = frets.joinToString("-") { it?.toString() ?: "x" }

    /** The lowest fret with a finger on it, or 0 if there's none. */
    val lowestFret: Int get() = frets.filter { it != null && it > 0 }.minOfOrNull { it!! } ?: 0
    val highestFret: Int get() = frets.maxOf { it ?: 0 }

    /** The strings that one finger lies across, at the lowest fret. Null if each finger can have a string of its own. */
    val barre: IntRange?
        get() {
            val at = frets.indices.filter { frets[it] == lowestFret }
            if (lowestFret == 0 || at.size < 2) return null
            val across = at.first()..at.last()
            // Strings side by side are easy to play with a finger each, if there are fingers enough.
            val dots = frets.count { it != null && it > 0 }
            return across.takeIf { strings -> strings.none { frets[it] == 0 || frets[it] == null } && (dots > MOST_FINGERS || lowestFret > 1 && at.size > 2 || across.count() > 3) }
        }

    val fingers: Int get() = frets.count { it != null && it > 0 } - (barre?.count { frets[it] == lowestFret }?.minus(1) ?: 0)

    companion object {
        const val MOST_FINGERS = 4

        fun read(text: String): ChordShape? =
            ChordShape(text.split('-').map { if (it == "x") null else it.toIntOrNull() ?: return null })
    }
}

/**
 * Finds ways to play chords. On a guitar in standard tuning, the first is the one that most people use. Others, and
 * those for other tunings and the ukulele, are found by trying what's in reach.
 */
class ChordShapes(tuning: Tuning?) {
    // A chord sheet for a guitar that's tuned down a step still names the chords by their usual shapes.
    private val strings: List<Int> = (tuning ?: Tuning.Standard).let { wanted -> namedByShape.firstOrNull { it.isMovedTo(wanted) } ?: wanted }.strings
    private val instrument = (tuning ?: Tuning.Standard).instrument
    private val isUkulele = instrument == Instrument.Ukulele

    /** The one to show first, and then others. Empty for a bass, or if Earshot doesn't know any. */
    fun of(chord: Chord): List<ChordShape> {
        if (instrument == Instrument.Bass || strings.size !in STRING_COUNTS) return emptyList()
        val known = (common[chord.key].orEmpty() + movable(chord).sortedBy { it.highestFret }).filter { it.frets.size == strings.size && it.plays(chord) }
        val all = (known + search(chord)).distinct()
        // The usual shapes come first in standard tuning. In others, there may be a better one, such as all six strings for D in Drop D.
        return (if (strings == Tuning.Standard.strings) all else all.sortedBy { it.effort }).take(MOST_SHAPES)
    }

    fun of(name: String): List<ChordShape> = Chord.read(name)?.let(::of).orEmpty()

    private fun note(string: Int, fret: Int) = (strings[string] + fret).mod(12)

    /** Whether it has every note that the chord needs, no others, and the right one at the bottom. */
    internal fun ChordShape.plays(chord: Chord): Boolean {
        val played = frets.indices.filter { frets[it] != null }
        val notes = played.map { note(it, frets[it]!!) }
        // A ukulele's lowest string is in the middle, so nobody minds which note is lowest.
        val lowest = played.minByOrNull { strings[it] + frets[it]!! } ?: return false
        return chord.notes.containsAll(notes) && notes.containsAll(chord.neededNotes) && (isUkulele || note(lowest, frets[lowest]!!) == chord.lowest)
    }

    /** Slides the shapes of open chords up the neck, with a finger across the strings in place of the nut. */
    private fun movable(chord: Chord): List<ChordShape> {
        if (chord.bass != null) return emptyList()
        return movable[chord.copy(root = 0).key.drop(1)].orEmpty().mapNotNull { shape ->
            val root = shape.indexOfFirst { it != null }
            val up = (chord.root - note(root, 0)).mod(12)
            ChordShape(shape.map { it?.plus(up) }).takeIf { moved -> moved.frets.none { it != null && it < 0 } }
        }
    }

    private fun search(chord: Chord): List<ChordShape> {
        val notes = chord.notes
        val least = if (isUkulele) strings.size else minOf(strings.size, if (chord.neededNotes.size < 3) 3 else 4)
        val found = ArrayList<ChordShape>()
        for (lowest in 0..HIGHEST_START) {
            val frets = if (lowest == 0) listOf(0) else listOf(0) + (lowest until lowest + REACH)
            val choices = strings.indices.map { string -> frets.filter { note(string, it) in notes } }
            for (first in 0..strings.size - least) for (last in strings.lastIndex downTo maxOf(strings.lastIndex - if (isUkulele) 0 else 1, first + least - 1)) {
                val shape = arrayOfNulls<Int>(strings.size)
                fun fill(string: Int) {
                    if (string > last) {
                        ChordShape(shape.toList()).takeIf { it.lowestFret == lowest && it.fingers <= ChordShape.MOST_FINGERS && it.plays(chord) }?.let(found::add)
                        return
                    }
                    for (fret in choices[string]) {
                        shape[string] = fret
                        fill(string + 1)
                    }
                }
                fill(first)
            }
        }
        return found.sortedBy { it.effort }.take(MOST_SHAPES)
    }

    /** Low on the neck, with few fingers and many strings, is what people reach for first. */
    private val ChordShape.effort: Double
        get() {
            val open = frets.count { it == 0 }
            val unplayed = frets.count { it == null }
            val farFromOpen = if (open > 0 && highestFret > 5) 5.0 else 0.0
            val topUnplayed = if (frets.last() == null) 1.5 else 0.0
            return highestFret + (highestFret - lowestFret) * 0.6 + fingers * 0.5 - open * 0.3 + unplayed * 0.8 + topUnplayed + farFromOpen
        }

    companion object {
        private val STRING_COUNTS = 4..7
        private const val MOST_SHAPES = 8
        private const val REACH = 4
        private const val HIGHEST_START = 10

        /** In semitones. Further than this, it's an instrument of its own, such as the baritone ukulele. */
        private const val MOST_MOVED = 4

        private val namedByShape = listOf("Standard", "Drop D", "Ukulele", "Ukulele low G").map { name -> Tuning.presets.first { it.name == name }.tuning }

        private fun Tuning.isMovedTo(other: Tuning) =
            strings.size == other.strings.size && strings.indices.map { other.strings[it] - strings[it] }.distinct().singleOrNull()?.let { abs(it) <= MOST_MOVED } == true

        /** The same for chords with other names but the same notes, such as F♯ and G♭. */
        private val Chord.key: List<Any?> get() = listOf(root, needed, optional, bass)

        private fun shape(text: String) = text.map { if (it == 'x') null else it.digitToInt() }

        /** The usual shapes near the nut, for standard tuning. */
        internal val common: Map<List<Any?>, List<ChordShape>> = """
            C x32010, D xx0232, E 022100, F 133211, G 320003, A x02220, B x24442
            Cm x35543, Dm xx0231, Em 022000, Fm 133111, Gm 355333, Am x02210, Bm x24432
            C7 x32310, D7 xx0212, E7 020100, F7 131211, G7 320001, A7 x02020, B7 x21202
            Cmaj7 x32000, Dmaj7 xx0222, Emaj7 021100, Fmaj7 xx3210, Gmaj7 320002, Amaj7 x02120
            Dm7 xx0211, Em7 020000, Em7 022030, Am7 x02010, Bm7 x20202
            Dsus2 xx0230, Asus2 x02200, Dsus4 xx0233, Esus4 022200, Asus4 x02230, Gsus4 330013
            Cadd9 x32030, Em9 020002, D7sus4 xx0213, E7sus4 020200, A7sus4 x02030
            D6 xx0202, E6 022120, A6 x02222, G6 320000, Am6 x02212, Dm6 xx0201
            G/B x20003, G/B x20033, D/F# 200232, C/G 332010, C/E 032010, C/B x22010, Am/G 302210, Am/E 002210
            D/A x00232, E/G# 422100, A/E 002220, A/C# x42220, F/C x33211, F/A x03211, Em/D xx0000, Am/C x32210
        """.trim().split(Regex("[,\n]\\s*")).map { it.trim().split(' ') }
            .groupBy({ (name) -> Chord.read(name)!!.key }, { (_, frets) -> ChordShape(shape(frets)) })

        /** Shapes that slide, by the kind of chord. They're written as they would be at the nut, so a few reach behind it. */
        internal val movable: Map<List<Any?>, List<List<Int?>>> = mapOf(
            "" to listOf("0 2 2 1 0 0", "x 0 2 2 2 0"),
            "m" to listOf("0 2 2 0 0 0", "x 0 2 2 1 0"),
            "5" to listOf("0 2 2 x x x", "x 0 2 2 x x"),
            "7" to listOf("0 2 0 1 0 0", "x 0 2 0 2 0"),
            "m7" to listOf("0 2 0 0 0 0", "x 0 2 0 1 0"),
            "maj7" to listOf("0 2 1 1 0 0", "x 0 2 1 2 0"),
            "sus2" to listOf("x 0 2 2 0 0"),
            "sus4" to listOf("0 2 2 2 0 0", "x 0 2 2 3 0"),
            "7sus4" to listOf("0 2 0 2 0 0", "x 0 2 0 3 0"),
            "6" to listOf("x 0 2 2 2 2"),
            "m6" to listOf("x 0 2 2 1 2"),
            "dim" to listOf("x 0 1 2 1 x"),
            "dim7" to listOf("x 0 1 2 1 2"),
            "m7b5" to listOf("x 0 1 0 1 x"),
            "aug" to listOf("x 0 3 2 2 1"),
            "9" to listOf("x 0 -1 0 0 0"),
            "m9" to listOf("x 0 -2 0 0 x"),
            "maj9" to listOf("x 0 -1 1 0 x"),
            "7b9" to listOf("x 0 -1 0 -1 x"),
            "7#9" to listOf("x 0 -1 0 1 x"),
        ).entries.associate { (kind, shapes) -> Chord.read("C$kind")!!.key.drop(1) to shapes.map { it.split(' ').map(String::toIntOrNull) } }
    }
}
