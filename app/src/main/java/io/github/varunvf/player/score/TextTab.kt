package io.github.varunvf.player.score

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Turns a tab typed as text into one that alphaTab can read. Text tabs don't say how long notes last, so that's worked
 * out from how far apart they're written. Bars have four beats unless the text gives a time, such as 3/4.
 */
object TextTab {
    fun isTab(text: String): Boolean = toAlphaTex(text, "", 120) != null

    /** The tab in alphaTab's own language, or null if there isn't one in [text]. */
    fun toAlphaTex(text: String, title: String, bpm: Int): String? {
        val lines = text.lines()
        val systems = systems(lines)
        val count = systems.firstOrNull()?.size ?: return null
        val alike = systems.filter { it.size == count }
        val (beats, unit) = time(lines)
        val slots = SLOTS_IN_WHOLE * beats / unit
        val bars = alike.flatMap { system -> bars(system.map { it.notes }) }
        if (bars.isEmpty()) return null
        val instrument = if (count == 4) "electricbassfinger" else "acousticguitarsteel"
        val name = title.replace("\\", "").replace("\"", "'")
        return buildString {
            append("\\title \"$name\"\n\\tempo $bpm\n\\track \"${if (count == 4) "Bass" else "Guitar"}\" { instrument $instrument }\n")
            append("\\staff { tabs }\n\\tuning (${tuning(alike.first()).joinToString(" ")})\n\\ts ($beats $unit)\n")
            append(bars.joinToString(" |\n") { beats(it, slots) })
        }
    }

    /** One string in a line of tab. */
    private class TabLine(val name: String, val notes: String)

    /** Runs of lines that each show a string, as many as the instrument has. */
    private fun systems(lines: List<String>): List<List<TabLine>> {
        val systems = ArrayList<List<TabLine>>()
        var run = ArrayList<TabLine>()
        for (line in lines + "") {
            val found = STRING.matchEntire(line.trimEnd())
            if (found != null) {
                run += TabLine(found.groupValues[1], found.groupValues[2])
                continue
            }
            if (run.size == 6 || run.size == 4) systems += run
            run = ArrayList()
        }
        return systems
    }

    /** The first time signature that's written on a line of its own or near other words. */
    private fun time(lines: List<String>): Pair<Int, Int> =
        lines.filter { !STRING.matches(it.trimEnd()) }.firstNotNullOfOrNull(TIME::find)
            ?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() } ?: (4 to 4)

    /** Each string's note. The names beside the strings say if they're tuned differently, as in drop D. */
    private fun tuning(system: List<TabLine>): List<String> {
        val usual = if (system.size == 4) BASS else GUITAR
        // Some tabs leave the names out, or only name some.
        if (system.any { it.name.isEmpty() }) return usual.map(::noteName)
        return system.zip(usual) { line, note ->
            val named = NOTES.getValue(line.name[0].uppercaseChar()) + when (line.name.drop(1)) { "#" -> 1; "b" -> -1; else -> 0 }
            noteName((note - 6..note + 5).minBy { abs(it - note) + if ((it - named).mod(12) == 0) 0 else 100 })
        }
    }

    private fun noteName(note: Int) = "${NAMES[note % 12]}${note / 12 - 1}"

    /** Each bar's strings, cut where they all have a bar line. */
    private fun bars(system: List<String>): List<List<String>> {
        val width = system.maxOf { it.length }
        val strings = system.map { it.padEnd(width, '-') }
        val lines = listOf(-1) + (0 until width).filter { at -> strings.all { it[at] == '|' } } + width
        return lines.zipWithNext { from, to -> strings.map { it.substring(from + 1, to) } }
            .filter { bar -> bar.first().length >= NARROWEST }
    }

    /** A note as alphaTab writes it, with how it's played. */
    private class Note(val string: Int, val text: String)

    private fun beats(bar: List<String>, slotsInBar: Int): String {
        val at = sortedMapOf<Int, MutableList<Note>>()
        bar.forEachIndexed { string, line ->
            for (found in NOTE.findAll(line)) {
                val how = howPlayed(line, found)
                val fret = found.groupValues[2].lowercase()
                val note = Note(string + 1, "$fret.${string + 1}" + if (how.isEmpty()) "" else "{${how.joinToString(" ")}}")
                at.getOrPut(found.range.first) { ArrayList() } += note
            }
        }
        if (at.isEmpty()) return rests(slotsInBar).joinToString(" ")
        // Most tabs leave a gap after the bar line.
        val margin = at.firstKey().coerceAtMost(WIDEST_MARGIN)
        val width = (bar.first().length - margin).coerceAtLeast(1)
        val slots = sortedMapOf<Int, MutableList<Note>>()
        for ((column, notes) in at) {
            var slot = ((column - margin) * slotsInBar / width.toDouble()).roundToInt().coerceAtMost(slotsInBar - 1)
            while (slot in slots && slot < slotsInBar - 1) slot++
            slots.getOrPut(slot) { ArrayList() } += notes
        }
        val out = ArrayList<String>()
        if (slots.firstKey() > 0) out += rests(slots.firstKey())
        val starts = slots.keys.toList()
        starts.forEachIndexed { i, start ->
            val length = (starts.getOrNull(i + 1) ?: slotsInBar) - start
            val lasts = LENGTHS.first { it.first <= length }
            out += "(${slots.getValue(start).distinctBy { it.string }.joinToString(" ") { it.text }}).${lasts.second}"
            if (length > lasts.first) out += rests(length - lasts.first)
        }
        return out.joinToString(" ")
    }

    /** Hammer-ons, slides, bends and the like, from what's written around a note. */
    private fun howPlayed(line: String, note: MatchResult): List<String> = buildList {
        val before = line.getOrNull(note.range.first - 1)
        val after = line.getOrNull(note.range.last + 1)
        val joined = line.getOrNull(note.range.last + 2)?.isDigit() == true
        val (open, fret, bend, bendTo, release, shake) = note.destructured
        when (after) {
            'h', 'H', 'p', 'P', '^' -> if (joined) add("h")
            's', 'S' -> if (joined) add("ss")
            '/', '\\' -> add(if (joined) "sl" else if (after == '/') "sou" else "sod")
        }
        // A slide from another note is written on that one.
        val from = line.getOrNull(note.range.first - 2)?.isDigit() == true
        if (before == '/' && !from) add("sib")
        if (before == '\\' && !from) add("sia")
        if (bend.isNotEmpty()) {
            // In quarter tones. A bend is a whole tone unless it says.
            val up = ((bendTo.toIntOrNull() ?: 0) - (fret.toIntOrNull() ?: 0)).takeIf { it in 1..WIDEST_BEND }?.times(2) ?: 4
            add(if (release.isEmpty()) "b (0 $up)" else "b (0 $up 0)")
        }
        if (shake.isNotEmpty()) add("v")
        if (open == "<" && fret.toIntOrNull() in HARMONICS) add("nh")
        if (open == "(") add("gh")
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

    /** Notes are placed on sixteenths. */
    private const val SLOTS_IN_WHOLE = 16
    private val LENGTHS = listOf(16 to "1", 12 to "2{d}", 8 to "2", 6 to "4{d}", 4 to "4", 3 to "8{d}", 2 to "8", 1 to "16")
    private const val NARROWEST = 4
    private const val WIDEST_MARGIN = 2

    /** In frets. */
    private const val WIDEST_BEND = 5
    private val HARMONICS = setOf(3, 4, 5, 7, 9, 12, 16, 17, 19, 24)

    private val GUITAR = listOf(64, 59, 55, 50, 45, 40)
    private val BASS = listOf(43, 38, 33, 28)
    private val NOTES = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)
    private val NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    /** A string's name if it has one, then mostly dashes. */
    private val STRING = Regex("""\s*([A-Ga-g][#b]?)?\s*[|:]?((?=[^-]*-[^-]*-)[-0-9hHpPbrxXtTsSvV/\\~|.()<>^=* ]{6,})""")
    private val TIME = Regex("""(?<![\d/])(2|3|4|5|6|7|9|12)/(4|8)(?![\d/])""")

    /** A fret, with the bend and vibrato that go with it: 7, x, (5), <12>, 7b9, 7b9r7 or 5~~. */
    private val NOTE = Regex("""([(<])?(\d{1,2}|[xX])[)>]?(b\(?(\d{1,2})?\)?(r\(?(?:\d{1,2})?\)?)?)?([~vV]+)?""")
}
