package io.github.varunvf.player.score

import kotlin.math.roundToInt

/**
 * Turns a tab typed as text into one that alphaTab can read. Text tabs don't say how long notes last, so that's worked
 * out from how far apart they're written, with every bar taken to be four beats.
 */
object TextTab {
    /** The tab in alphaTab's own language, or null if there isn't one in [text]. */
    fun toAlphaTex(text: String, title: String, bpm: Int): String? {
        val bars = systems(text.lines()).flatMap(::bars)
        if (bars.isEmpty()) return null
        val strings = bars.first().size
        val tuning = if (strings == 4) "(G2 D2 A1 E1)" else "(E4 B3 G3 D3 A2 E2)"
        val instrument = if (strings == 4) "electricbassfinger" else "acousticguitarsteel"
        val name = title.replace("\\", "").replace("\"", "'")
        return buildString {
            append("\\title \"$name\"\n\\tempo $bpm\n\\track \"${if (strings == 4) "Bass" else "Guitar"}\" { instrument $instrument }\n\\staff { tabs }\n\\tuning $tuning\n")
            append(bars.filter { it.size == strings }.joinToString(" |\n") { beats(it) })
        }
    }

    /** Runs of lines that each show a string, as many as the instrument has. */
    private fun systems(lines: List<String>): List<List<String>> {
        val systems = ArrayList<List<String>>()
        var run = ArrayList<String>()
        for (line in lines + "") {
            val string = STRING.matchEntire(line.trimEnd())?.groupValues?.get(1)
            if (string != null) {
                run += string
                continue
            }
            if (run.size == 6 || run.size == 4) systems += run
            run = ArrayList()
        }
        return systems
    }

    /** Each bar's strings, cut where they all have a bar line. */
    private fun bars(system: List<String>): List<List<String>> {
        val width = system.maxOf { it.length }
        val strings = system.map { it.padEnd(width, '-') }
        val lines = listOf(-1) + (0 until width).filter { at -> strings.all { it[at] == '|' } } + width
        return lines.zipWithNext { from, to -> strings.map { it.substring(from + 1, to) } }
            .filter { bar -> bar.first().length >= NARROWEST }
    }

    private class Note(val string: Int, val fret: String)

    private fun beats(bar: List<String>): String {
        val at = sortedMapOf<Int, MutableList<Note>>()
        bar.forEachIndexed { string, line ->
            for (fret in FRET.findAll(line)) at.getOrPut(fret.range.first) { ArrayList() } += Note(string + 1, fret.value)
        }
        if (at.isEmpty()) return ":1 r"
        // Most tabs leave a gap after the bar line.
        val margin = at.firstKey().coerceAtMost(WIDEST_MARGIN)
        val width = (bar.first().length - margin).coerceAtLeast(1)
        val slots = sortedMapOf<Int, MutableList<Note>>()
        for ((column, notes) in at) {
            var slot = ((column - margin) * SLOTS / width.toDouble()).roundToInt().coerceAtMost(SLOTS - 1)
            while (slot in slots && slot < SLOTS - 1) slot++
            slots.getOrPut(slot) { ArrayList() } += notes
        }
        val out = ArrayList<String>()
        if (slots.firstKey() > 0) out += rests(slots.firstKey())
        val starts = slots.keys.toList()
        starts.forEachIndexed { i, start ->
            val length = (starts.getOrNull(i + 1) ?: SLOTS) - start
            val lasts = LENGTHS.first { it.first <= length }
            val notes = slots.getValue(start).distinctBy { it.string }
            val sound = notes.joinToString(" ") { "${if (it.fret == "x") "x" else it.fret}.${it.string}" }
            out += "(${sound}).${lasts.second}"
            if (length > lasts.first) out += rests(length - lasts.first)
        }
        return out.joinToString(" ")
    }

    private fun rests(slots: Int): List<String> {
        var left = slots
        return buildList {
            while (left > 0) {
                val rest = LENGTHS.first { it.first <= left }
                add("r.${rest.second}")
                left -= rest.first
            }
        }
    }

    private operator fun ArrayList<String>.plusAssign(more: List<String>) { addAll(more) }

    /** Sixteenth notes in a bar. */
    private const val SLOTS = 16
    private val LENGTHS = listOf(16 to "1", 8 to "2", 4 to "4", 2 to "8", 1 to "16")
    private const val NARROWEST = 4
    private const val WIDEST_MARGIN = 2

    /** A string's name if it has one, then mostly dashes. */
    private val STRING = Regex("""\s*(?:[A-Ga-g][#b]?)?\s*[|:]?((?=[^-]*-[^-]*-)[-0-9hpbrxXtsv/\\~|.()<>^=* ]{6,})""")
    private val FRET = Regex("""\d{1,2}|x""", RegexOption.IGNORE_CASE)
}
