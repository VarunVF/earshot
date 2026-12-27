package io.github.varunvf.player.score

import io.github.varunvf.player.data.SongTuning
import io.github.varunvf.player.tuner.Instrument
import io.github.varunvf.player.tuner.Tuning
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Turns a tab typed as text into one that alphaTab can read. Text tabs don't say how long notes last, so that's worked
 * out from how far apart they're written. Bars have four beats unless the text gives a time, such as 3/4.
 */
object TextTab {
    fun isTab(text: String): Boolean = toAlphaTex(text, "", 120) != null

    /** The tab in alphaTab's own language, or null if there isn't one in [text]. [tuning] is as [tuning] gives it. */
    fun toAlphaTex(text: String, title: String, bpm: Int, tuning: TabTuning? = tuning(text, null, false)): String? {
        val lines = text.lines()
        val systems = systems(lines)
        val count = systems.firstOrNull()?.size ?: return null
        val alike = systems.filter { it.size == count }
        val (beats, unit) = time(lines)
        val slots = SLOTS_IN_WHOLE * beats / unit
        val bars = alike.flatMap { system -> bars(system.map { it.notes }) }
        if (bars.isEmpty()) return null
        val instrument = tuning?.instrument ?: return null
        val sound = when (instrument) {
            Instrument.Bass -> "electricbassfinger"
            Instrument.Guitar -> "acousticguitarsteel"
            Instrument.Ukulele -> "acousticguitarnylon"
        }
        val strings = tuning.used ?: if (count == 4) BASS else Tuning.Standard
        val name = title.replace("\\", "").replace("\"", "'")
        return buildString {
            append("\\title \"$name\"\n\\tempo $bpm\n\\track \"$instrument\" { instrument $sound }\n")
            append("\\staff { tabs }\n\\tuning (${strings.strings.asReversed().joinToString(" ", transform = ::noteName)})\n${if (tuning.capo > 0) "\\capo ${tuning.capo}\n" else ""}\\ts ($beats $unit)\n")
            append(bars.joinToString(" |\n") { beats(it, slots) })
        }
    }

    /** Lines that look like strings, but aren't in the tab because something's wrong with them. */
    data class Skipped(
        /** Counted from 1. */
        val lines: IntRange,
        /** The line that can't be read, and the part of it with the problem. Null if there are too many or too few strings instead. */
        val typo: Pair<Int, String>?,
        /** How many strings there should be, or null if it could be 6 or 4. */
        val wanted: Int?,
    ) {
        override fun toString(): String {
            val which = if (lines.first == lines.last) "line ${lines.first}" else "lines ${lines.first} to ${lines.last}"
            val count = lines.count()
            return "Left out $which. " + when {
                typo == null -> "That's $count strings together, not ${wanted ?: "6, or 4 for bass"}"
                else -> "Check line ${typo.first}: ${typo.second}"
            }
        }
    }

    /** What had to be left out of the tab in [text]. Words around the strings aren't part of it, so they don't count. */
    fun skipped(text: String): List<Skipped> {
        val lines = text.lines()
        val systems = systems(lines)
        val count = systems.firstOrNull()?.size
        val used = systems.filter { it.size == count }.flatMap { system -> system.map { it.at } }.toSet()
        val left = ArrayList<Skipped>()
        for (block in blocks(lines)) {
            for (run in block.filter { it !in used }.runs()) {
                if (run.count() < FEWEST_STRINGS) continue
                val typo = run.firstOrNull { !isString(lines[it]) }?.let { it + 1 to quote(lines[it].trim()) }
                left += Skipped(run.first + 1..run.last + 1, typo, count)
            }
        }
        return left
    }

    /** The part of a line around the first thing that doesn't belong in a tab, or its start if it's hard to say. */
    private fun quote(line: String): String {
        val notes = PREFIX.find(line)!!.range.last + 1
        val odd = (notes until line.length).firstOrNull { !NOTATION.matches(line.substring(it, it + 1)) } ?: 0
        val from = if (odd < QUOTED * 2 / 3) 0 else odd - QUOTED / 2
        val to = (from + QUOTED).coerceAtMost(line.length)
        return (if (from > 0) "…" else "") + line.substring(from, to) + if (to < line.length) "…" else ""
    }

    /** One string in a line of tab. [at] is where the line is in the text. */
    private class TabLine(val at: Int, val name: String, val notes: String)

    /** Runs of lines that each show a string, as many as the instrument has. */
    private fun systems(lines: List<String>): List<List<TabLine>> = blocks(lines).flatMap { block ->
        val runs = block.filter { isString(lines[it]) }.runs()
        val whole = runs.singleOrNull()?.count() == block.count()
        // Four good strings beside one that can't be read are most likely part of a guitar's six, and not a bass.
        runs.filter { it.count() == 6 || it.count() == 4 && whole }.map { run ->
            run.map { at ->
                val found = STRING.matchEntire(lines[at].trimEnd())!!
                TabLine(at, found.groupValues[1], found.groupValues[2])
            }
        }
    }

    /** Lines next to each other that are strings, or look as if they're meant to be. */
    private fun blocks(lines: List<String>): List<IntRange> = lines.indices.filter { isString(lines[it]) || isMeantAsString(lines[it]) }.runs()

    private fun isString(line: String) = line.length <= LONGEST_LINE && STRING.matches(line.trimEnd())

    private fun isMeantAsString(line: String): Boolean {
        if (line.length > LONGEST_LINE) return false
        if (NAMED.containsMatchIn(line)) return true
        val dashes = line.count { it == '-' }
        if (BARRED.containsMatchIn(line)) return dashes >= 2
        return DASHED.containsMatchIn(line) && !WORD.containsMatchIn(line) && dashes * 2 >= line.count { !it.isWhitespace() }
    }

    /** Splits numbers in order wherever one's missing. */
    private fun List<Int>.runs(): List<IntRange> = buildList {
        for (n in this@runs) if (lastOrNull()?.last == n - 1) add(removeAt(lastIndex).first..n) else add(n..n)
    }

    /** The first time signature that's written on a line of its own or near other words. */
    private fun time(lines: List<String>): Pair<Int, Int> =
        lines.filter { !isString(it) }.firstNotNullOfOrNull(TIME::find)
            ?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() } ?: (4 to 4)

    /** What the letters beside the strings say, as in drop D. Null if some are missing, as they are in some tabs. */
    private fun written(system: List<TabLine>, song: SongTuning?): Tuning? {
        if (system.any { it.name.isEmpty() }) return null
        val songs = song?.tuning?.takeIf { it.instrument == Instrument.Ukulele && it.strings.size == system.size }
        val usual = songs ?: if (system.size == 4) BASS else Tuning.Standard
        // Tabs have the highest string at the top.
        return Tuning(
            system.asReversed().zip(usual.strings) { line, note ->
                val named = NOTES.getValue(line.name[0].uppercaseChar()) + when (line.name.drop(1)) { "#" -> 1; "b" -> -1; else -> 0 }
                (note - 6..note + 5).minBy { abs(it - note) + if ((it - named).mod(12) == 0) 0 else 100 }
            },
        )
    }

    /** How the tab in [text] is tuned, for a song that's set to [song]. Null if there isn't a tab in it. */
    fun tuning(text: String, song: SongTuning?, prefersSong: Boolean): TabTuning? =
        systems(text.lines()).firstOrNull()?.let { TabTuning(it.size, written(it, song), song, prefersSong) }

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
        if (open == "(") add("g")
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

    private val BASS = Instrument.Bass.presets.first().tuning
    private val NOTES = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)
    private val NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    /** Everything that can be written on a string. */
    private val NOTATION = Regex("""[-0-9hHpPbrxXtTsSvV/\\~|.()<>^=* ]""")

    /** A string's name if it has one, then mostly dashes. The *+ keeps a line of mostly spaces from being tried in every way. */
    private val STRING = Regex("""\s*+(?:([A-Ga-g][#b]?)\s*+)?[|:]?((?=[^-]*-[^-]*-)$NOTATION{6,})""")

    private val PREFIX = Regex("""^\s*+([A-Ga-g][#b]?\d?)?\s*+[|:]?""")

    /** The beginnings of lines that are probably strings, with something in them that isn't: "G|--l--", "H|--3--" or "B--1..2--". */
    private val NAMED = Regex("""^\s*+[A-Ga-g][#b]?\d?\s*+\|""")
    private val BARRED = Regex("""^\s*+[A-Za-z]?[#b]?\d?\s*+\|""")
    private val DASHED = Regex("""^\s*+([A-Ga-g][#b]?\d?)?\s*+:?-""")
    private val WORD = Regex("""\p{L}{3}""")

    /** Fewer lines than this are more likely to be a divider, or something else that's drawn with dashes. */
    private const val FEWEST_STRINGS = 3
    private const val QUOTED = 24

    /** Android's patterns run out of room, and throw, on a line somewhat longer than this. No tab has one. */
    private const val LONGEST_LINE = 100_000
    private val TIME = Regex("""(?<![\d/])(2|3|4|5|6|7|9|12)/(4|8)(?![\d/])""")

    /** A fret, with the bend and vibrato that go with it: 7, x, (5), <12>, 7b9, 7b9r7 or 5~~. */
    private val NOTE = Regex("""([(<])?(\d{1,2}|[xX])[)>]?(b\(?(\d{1,2})?\)?(r\(?(?:\d{1,2})?\)?)?)?([~vV]+)?""")
}
