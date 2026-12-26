package io.github.varunvf.player.chords

/** A chord, read from a name such as "F#m7" or "G/B". Notes are numbered from C, which is 0. */
data class Chord(
    val root: Int,
    /** The notes that it can't do without, counted in semitones from the root. */
    val needed: Set<Int>,
    /** Notes that belong to it too, but that people often leave out, such as the fifth of a seventh chord. */
    val optional: Set<Int>,
    /** The lowest note, if it isn't the root. */
    val bass: Int? = null,
) {
    val lowest: Int get() = bass ?: root

    val neededNotes: Set<Int> get() = needed.mapTo(HashSet()) { (root + it).mod(12) } + listOfNotNull(bass)

    val notes: Set<Int> get() = neededNotes + optional.map { (root + it).mod(12) }

    companion object {
        /** For a part of a song without chords. */
        const val NONE = "N.C."
        private val none = setOf("N.C.", "NC", "N.C", "n.c.")
        private val letters = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)

        private const val NOTE = "[A-G][#♯b♭]?"
        private const val KIND = "maj|Maj|ma|M|min|mi|m|-|dim|°|º|aug|\\+|ø|Δ"
        private const val EXTRA = "\\(?(?:(?:maj|Maj|M)7|sus[24]?|add(?:2|4|9|11|13)|no[35]|[#♯b♭+-](?:5|9|11|13)|alt)\\)?"
        // The order matters: "6/9" isn't a chord over another note.
        private val name = Regex("^($NOTE)((?:$KIND)?(?:6/9|69|13|11|9|7|6|5|4|2)?(?:$EXTRA)*)(?:/($NOTE))?$")

        /** Longer than any chord. Looking for one in thousands of letters can crash, as each part of a name takes some of the stack. */
        private const val LONGEST = 100

        /** Whether [text] is written like a chord, even if Earshot doesn't know which notes are in it. */
        fun isName(text: String): Boolean = text in none || text.length <= LONGEST && name.matches(text)

        /** Null if it isn't a chord, or if Earshot doesn't know which notes are in it. */
        fun read(text: String): Chord? {
            if (text.length > LONGEST) return null
            val (root, kind, bass) = name.find(text)?.destructured ?: return null
            val notes = kinds[usual(kind)] ?: return null
            val (optional, needed) = notes.split(' ').partition { it.startsWith("(") }
            return Chord(
                note(root),
                needed.mapTo(LinkedHashSet()) { it.toInt() },
                optional.mapTo(LinkedHashSet()) { it.trim('(', ')').toInt() },
                bass.ifEmpty { null }?.let(::note)?.takeIf { it != note(root) },
            )
        }

        /** With proper sharps and flats, such as "F♯m7♭5". */
        fun pretty(text: String): String =
            if (text in none) NONE else text.replace('#', '♯').replace(Regex("(?<=[A-G])b|b(?=\\d)"), "♭")

        private fun note(text: String) = (letters.getValue(text[0]) + if (text.length == 1) 0 else if (text[1] in "#♯") 1 else -1).mod(12)

        /** People write the same kind of chord in many ways. This is the one that [kinds] has. */
        private fun usual(kind: String): String {
            var text = kind.replace('♯', '#').replace('♭', 'b').replace("(", "").replace(")", "").replace("6/9", "69")
                .replace("Δ7", "maj7").replace("Δ", "maj7").replace("ø7", "m7b5").replace("ø", "m7b5").replace("°", "dim").replace("º", "dim")
            text = text.replace(Regex("^(min|mi|-)"), "m").replace(Regex("Maj|M|^ma(?![jd])"), "maj").replace("^\\+".toRegex(), "aug")
                .replace(Regex("[+](?=\\d)"), "#").replace(Regex("-(?=\\d)"), "b").replace(Regex("sus$"), "sus4")
            return when (text) {
                "maj" -> ""
                "2" -> "sus2"
                "4" -> "sus4"
                "aug7" -> "7#5"
                "add2" -> "add9"
                "add4" -> "add11"
                "no3" -> "5"
                else -> text
            }
        }

        /** Notes in brackets are the optional ones. */
        private val kinds = mapOf(
            "" to "0 4 7",
            "m" to "0 3 7",
            "5" to "0 7",
            "b5" to "0 4 6",
            "dim" to "0 3 6",
            "aug" to "0 4 8",
            "sus2" to "0 2 7",
            "sus4" to "0 5 7",
            "6" to "0 4 (7) 9",
            "m6" to "0 3 (7) 9",
            "69" to "0 2 4 (7) 9",
            "m69" to "0 2 3 (7) 9",
            "7" to "0 4 (7) 10",
            "m7" to "0 3 (7) 10",
            "maj7" to "0 4 (7) 11",
            "mmaj7" to "0 3 (7) 11",
            "dim7" to "0 3 6 9",
            "m7b5" to "0 3 6 10",
            "7b5" to "0 4 6 10",
            "7#5" to "0 4 8 10",
            "maj7#5" to "0 4 8 11",
            "maj7b5" to "0 4 6 11",
            "7sus4" to "0 5 (7) 10",
            "7sus2" to "0 2 (7) 10",
            "9sus4" to "0 2 5 (7) 10",
            "add9" to "0 2 4 (7)",
            "madd9" to "0 2 3 (7)",
            "add11" to "0 4 5 (7)",
            "madd11" to "0 3 5 (7)",
            "9" to "0 2 4 (7) 10",
            "m9" to "0 2 3 (7) 10",
            "maj9" to "0 2 4 (7) 11",
            "7b9" to "0 1 4 (7) 10",
            "7#9" to "0 3 4 (7) 10",
            "7#11" to "0 4 6 (7) 10",
            "maj7#11" to "0 4 6 (7) 11",
            "7b13" to "0 4 (7) 8 10",
            "11" to "0 (2) (4) 5 (7) 10",
            "m11" to "0 (2) 3 5 (7) 10",
            "13" to "0 (2) 4 (5) (7) 9 10",
            "m13" to "0 (2) 3 (5) (7) 9 10",
            "maj13" to "0 (2) 4 (7) 9 11",
        )
    }
}
