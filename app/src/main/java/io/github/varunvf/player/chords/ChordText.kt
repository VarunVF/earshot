package io.github.varunvf.player.chords

/**
 * Reads chord sheets as people share them: with the chords in a line above the words, or in square brackets among
 * them. Positions are counted in characters, so it doesn't matter which font the sheet was copied from.
 */
object ChordText {
    class Read(
        val sheet: ChordSheet,
        /** How many lines of tab were left out. Those belong in a score. */
        val tabLines: Int,
    ) {
        val hasChords: Boolean get() = sheet.lines.any { it.chords.isNotEmpty() }
    }

    private class Found(val name: String, val at: Int)

    private val inBrackets = Regex("""\[([^\[\]]+)]""")
    private val siteTags = Regex("""\[/?(?:ch|tab)]""", RegexOption.IGNORE_CASE)
    /** The spaces around the value stay in, as looking for them here takes very long if there are many. */
    private val directive = Regex("""^\{\s*([a-zA-Z_]+)\s*(?::(.*))?\}$""")
    private const val PART = "(?:pre-?\\s?chorus|intro|verse|chorus|bridge|outro|solo|interlude|instrumental|refrain|coda|ending)(?:\\s*\\d+)?"
    private val heading = Regex("^(?:$PART)\\s*:?$", RegexOption.IGNORE_CASE)
    private val headingFirst = Regex("""^\s*(?:\[([^\[\]]+)]\s*:?|($PART)\s*:)(?=\s+\S)""", RegexOption.IGNORE_CASE)
    /** How to sing the words, not words to sing. */
    private val note = Regex("""^\((spoken|whispered|shouted|softly|quietly|hummed|humming|clapping)\)$""", RegexOption.IGNORE_CASE)
    /** Such as "(hold)" after the chords. */
    private val remark = Regex("""\s\(([^()]*)\)$""")
    private val word = Regex("[a-zA-Z]{2}")
    private val token = Regex("""[^\s|]+""")
    /** What people put between chords to show beats and repeats. */
    private val filler = Regex("""^(?:[-–—/.:%*~,]+|\(?[xX]\s?\d{1,2}\)?|\(?\d{1,2}\s?[xX]\)?)$""")
    private val times = Regex("""\(?(?:[xX]\s?(\d{1,2})|(\d{1,2})\s?[xX])\)?\s*$""")
    private val space = Regex("""\s+""")

    fun read(text: String): Read {
        val lines = ArrayList<ChordLine>()
        var tabLines = 0
        /** Chords that are waiting to see if the next line has the words that go under them. */
        var waiting: List<Found>? = null
        var waitingTimes = 1

        fun letGo() {
            waiting?.let { chords -> lines += ChordLine(null, "", List(waitingTimes) { chords }.flatten().map { PlacedChord(it.name, 0) }) }
            waiting = null
        }

        val all = unspaced(text.replace(siteTags, "").replace("\u200B", "").replace('\u00A0', ' ').lines()).map(::expandTabs)
        val startsWithCapitals = startWithCapitals(all)
        /** Whether the last line of words had a space after it. */
        var spaceAfter = false

        fun add(words: String, chords: List<Found>, raw: String) {
            val line = place(words, chords)
            val before = lines.lastOrNull()
            if (startsWithCapitals && before != null && (spaceAfter || words.startsWith(' ')) && goesOn(before.text, line.text)) {
                val moved = line.chords.map { it.copy(word = it.word + before.words.size) }
                lines[lines.lastIndex] = ChordLine(null, "${before.text} ${line.text}", before.chords + moved)
            } else {
                lines += line
            }
            spaceAfter = raw.endsWith(' ')
        }

        all.forEachIndexed { index, raw ->
            var line = raw.trimEnd()
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                letGo()
                if (lines.isNotEmpty() && lines.last() != blank) lines += blank
                return@forEachIndexed
            }
            val told = directive.find(trimmed)
            if (told != null) {
                letGo()
                nameOf(told.groupValues[1].lowercase(), told.groupValues[2].trim())?.let { lines += ChordLine(null, "[$it]") }
                return@forEachIndexed
            }
            if (isTab(trimmed)) {
                letGo()
                tabLines++
                return@forEachIndexed
            }
            val part = inBrackets.matchEntire(trimmed)?.groupValues?.get(1)?.trim()?.takeUnless(Chord::isName)
                ?: note.matchEntire(trimmed)?.groupValues?.get(1)
                ?: trimmed.takeIf(heading::matches)
            if (part != null) {
                letGo()
                lines += ChordLine(null, "[${part.trim().removeSuffix(":").trim()}]")
                return@forEachIndexed
            }
            // Such as "Intro: G D Em C". The chords keep their places, as there can be words below.
            headingFirst.find(line)?.let { found ->
                val name = found.groupValues[1].ifEmpty { found.groupValues[2] }
                val rest = " ".repeat(found.value.length) + line.substring(found.value.length)
                if (!Chord.isName(name) && chordsAlone(rest) != null) {
                    letGo()
                    lines += ChordLine(null, "[${name.trim()}]")
                    line = rest
                }
            }
            remark.find(line)?.takeIf { word.containsMatchIn(it.groupValues[1]) }?.let { found ->
                val rest = line.take(found.range.first).trimEnd()
                if (!Chord.isName(found.groupValues[1]) && chordsAlone(rest) != null) {
                    letGo()
                    lines += ChordLine(null, "[${found.groupValues[1].trim()}]")
                    line = rest
                }
            }
            val alone = chordsAlone(line)
            if (alone != null) {
                letGo()
                waiting = alone
                waitingTimes = times.find(line)?.let { (it.groupValues[1] + it.groupValues[2]).toInt().coerceIn(1, MOST_TIMES) } ?: 1
                // Bar lines mean that nobody sings, unless the words below are set in from the edge to go under them.
                if (line.trimStart().startsWith("|") && indent(all.getOrElse(index + 1) { "" }) < indent(line) + 2) letGo()
                return@forEachIndexed
            }
            val (words, among) = takeOut(line)
            val above = waiting
            if (among.isEmpty() && above != null) {
                waiting = null
                add(words, above, raw)
            } else {
                letGo()
                add(words, among, raw)
            }
        }
        letGo()
        return Read(ChordSheet(lines.dropLastWhile { it == blank }), tabLines)
    }

    private fun indent(line: String) = line.length - line.trimStart().length

    /** Whether at least half the lines of words start with a capital, so that one that doesn't may belong to the line before. */
    private fun startWithCapitals(lines: List<String>): Boolean {
        val words = lines.filter { line -> chordsAlone(line) == null && !isTab(line.trim()) && !note.matches(line.trim()) }.mapNotNull { line -> takeOut(line).first.firstOrNull { it.isLetter() } }
        return words.count { it.isUpperCase() } * 2 >= words.size
    }

    /** Whether [next] is the rest of a line that was too long for the screen it was copied from. */
    private fun goesOn(before: String, next: String) = before.isNotEmpty() && !before.startsWith('[') && before.last() !in ".!?" && next.firstOrNull()?.isLowerCase() == true

    /** Writes a sheet with the chords above the words, so that [read] gives the same again. */
    fun write(sheet: ChordSheet): String = sheet.lines.joinToString("\n") { line ->
        when {
            line.chords.isEmpty() -> line.text
            line.hasOnlyChords -> line.chords.joinToString(" ", "| ", " |") { it.name }
            else -> above(line) ?: among(line)
        }
    }

    /** Null if two chords belong to a word that's too short to have both above it. */
    private fun above(line: ChordLine): String? {
        val chords = StringBuilder()
        val words = StringBuilder()
        val all = line.words + ""
        all.forEachIndexed { i, word ->
            val here = line.chords.filter { it.word == i }
            // The chord before may be longer than its word, so the words move apart to make room.
            if (here.isNotEmpty()) while (words.length < chords.length + 1 && chords.isNotEmpty()) words.append(' ')
            val start = words.length
            here.forEachIndexed { n, chord ->
                val at = if (n == 0) start else chords.length + 1
                if (n > 0 && i < all.lastIndex && at >= start + word.length) return null
                chords.append(" ".repeat(at - chords.length)).append(chord.name)
            }
            words.append(word)
            if (i < all.lastIndex) words.append(' ')
        }
        return "$chords\n${words.trimEnd()}"
    }

    private fun among(line: ChordLine): String = (line.words + "").mapIndexed { i, word ->
        line.chords.filter { it.word == i }.joinToString("") { "[${it.name}]" } + word
    }.joinToString(" ").trimEnd()

    /** The chords in a line that has nothing else, or null if it has words too. */
    private fun chordsAlone(line: String): List<Found>? {
        val found = ArrayList<Found>()
        // Such as "[ Em ]". The spaces move out of the brackets, so that the chord keeps its place.
        val tight = inBrackets.replace(line) { match ->
            val inside = match.groupValues[1]
            if (Chord.isName(inside.trim())) " ".repeat(indent(inside)) + "[${inside.trim()}]" + " ".repeat(inside.length - inside.trimEnd().length) else match.value
        }
        for (part in token.findAll(tight)) {
            val name = bare(part.value)
            when {
                Chord.isName(name) -> found += Found(name, part.range.first)
                filler.matches(part.value) -> Unit
                else -> {
                    // Chords in brackets may have no space between them.
                    val inside = inBrackets.findAll(part.value).toList()
                    if (inside.isEmpty() || inside.sumOf { it.value.length } != part.value.length || inside.any { !Chord.isName(it.groupValues[1].trim()) }) return null
                    inside.mapTo(found) { Found(it.groupValues[1].trim(), part.range.first + it.range.first) }
                }
            }
        }
        return found.ifEmpty { null }
    }

    /** Without the brackets, stars or such that some sheets put around a chord. Those in the chord's own name stay. */
    private fun bare(text: String): String {
        val plain = text.trimStart('*').trimEnd('*', ',', '!')
        return when {
            Chord.isName(plain) -> plain
            plain.startsWith('(') && plain.endsWith(')') || plain.startsWith('[') && plain.endsWith(']') -> plain.substring(1, plain.length - 1)
            else -> plain
        }
    }

    /** Takes the chords in brackets out from among the words. */
    private fun takeOut(line: String): Pair<String, List<Found>> {
        val words = StringBuilder()
        val found = ArrayList<Found>()
        var from = 0
        for (match in inBrackets.findAll(line)) {
            val name = match.groupValues[1].trim()
            if (!Chord.isName(name)) continue
            words.append(line, from, match.range.first)
            found += Found(name, words.length)
            from = match.range.last + 1
        }
        words.append(line, from, line.length)
        return words.toString() to found
    }

    /** Gives each chord the word that it's above, or the one after if it's above a space. */
    private fun place(line: String, chords: List<Found>): ChordLine {
        val ends = token(line)
        return ChordLine(null, line.trim().replace(space, " "), chords.map { chord -> PlacedChord(chord.name, ends.indexOfFirst { it > chord.at }.let { if (it < 0) ends.size else it }) })
    }

    /** Where each word ends. */
    private fun token(line: String): List<Int> = Regex("""\S+""").findAll(line).map { it.range.last + 1 }.toList()

    private fun expandTabs(line: String): String {
        if ('\t' !in line) return line
        val out = StringBuilder()
        for (c in line) if (c == '\t') out.append(" ".repeat(TAB - out.length % TAB)) else out.append(c)
        return out.toString()
    }

    /** Some websites copy with an empty line after every line. */
    private fun unspaced(lines: List<String>): List<String> {
        val start = lines.dropWhile { it.isBlank() }
        val isSpaced = start.size > 4 && start.filterIndexed { i, _ -> i % 2 == 1 }.all { it.isBlank() } && start.filterIndexed { i, _ -> i % 2 == 0 }.count { it.isBlank() } <= start.size / 4
        return if (isSpaced) start.filterIndexed { i, _ -> i % 2 == 0 } else start
    }

    private fun isTab(line: String) = "--" in line && line.count { it in "-|0123456789hpbrxs/\\~ " } >= line.length * 0.8 && line.count { it == '-' } >= 4

    /** What ChordPro files say about the words below. The rest, such as the title, Earshot knows already. */
    private fun nameOf(directive: String, value: String): String? = when (directive) {
        "c", "comment", "ci", "comment_italic", "cb", "comment_box" -> value.ifBlank { null }
        "soc", "start_of_chorus", "chorus" -> value.ifBlank { "Chorus" }
        "sov", "start_of_verse" -> value.ifBlank { "Verse" }
        "sob", "start_of_bridge" -> value.ifBlank { "Bridge" }
        else -> null
    }

    private val blank = ChordLine(null, "")
    private const val TAB = 8
    private const val MOST_TIMES = 8
}
