package io.github.varunvf.player.chords

import io.github.varunvf.player.data.LyricLine
import io.github.varunvf.player.data.Lyrics
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A chord in a line of a song. */
data class PlacedChord(
    val name: String,
    /** The word that it's above, counted from 0. One more than the last word's for after the end of the line. */
    val word: Int,
    /** How long after the line starts to change to it, if the user has said. Null to estimate it. */
    val afterMs: Long? = null,
)

/** Words with chords above them, or either without the other. */
data class ChordLine(
    /** When the line starts. Null if it has no time yet. */
    val timeMs: Long?,
    /** The words with one space between each two. */
    val text: String,
    /** In the order they're played. */
    val chords: List<PlacedChord> = emptyList(),
) {
    val words: List<String> get() = if (text.isBlank()) emptyList() else text.split(' ')

    /** Such as an intro, where only the chords go by. */
    val hasOnlyChords: Boolean get() = text.isBlank() && chords.isNotEmpty()
}

/** When the song changes to a chord, and where that is in the sheet. */
data class ChordChange(val timeMs: Long, val line: Int, val chord: Int, val name: String)

data class ChordSheet(val lines: List<ChordLine>) {
    /** The sheet as lyrics, to time it in the same way. A line that only has chords counts as sung. */
    val lyrics: Lyrics get() = Lyrics(lines.map { LyricLine(it.timeMs, if (it.hasOnlyChords) it.chords.joinToString(" ") { c -> c.name } else it.text) })

    val synced: Boolean get() = lines.any { it.timeMs != null }

    /** Each chord in the sheet once, in the order they first come. */
    val names: List<String> get() = lines.flatMap { it.chords }.map { it.name }.distinct()

    /** Takes on the times that [lyrics] was given. */
    fun withTimes(lyrics: Lyrics) = ChordSheet(lines.mapIndexed { i, line -> line.copy(timeMs = lyrics.lines[i].timeMs) })

    private fun withLine(index: Int, change: (ChordLine) -> ChordLine) = ChordSheet(lines.mapIndexed { i, line -> if (i == index) change(line) else line })

    private fun withChords(line: Int, change: (List<PlacedChord>) -> List<PlacedChord>) = withLine(line) { it.copy(chords = change(it.chords)) }

    /** Moves a chord above another word. Its time is estimated again, as the old one was for another place. */
    fun moved(line: Int, chord: Int, toLine: Int, word: Int): ChordSheet {
        val moving = lines[line].chords[chord]
        if (line == toLine && moving.word == word) return this
        val taken = withChords(line) { it.filterIndexed { i, _ -> i != chord } }
        return taken.withChords(toLine) { others ->
            // Coming from the left, it goes before any that are above the word already.
            val fromLeft = line < toLine || line == toLine && moving.word < word
            val at = others.indexOfFirst { if (fromLeft) it.word >= word else it.word > word }.let { if (it < 0) others.size else it }
            others.take(at) + PlacedChord(moving.name, word) + others.drop(at)
        }
    }

    fun renamed(line: Int, chord: Int, name: String) = withChords(line) { it.mapIndexed { i, c -> if (i == chord) c.copy(name = name) else c } }

    fun without(line: Int, chord: Int) = withChords(line) { it.filterIndexed { i, _ -> i != chord } }

    /** Adds a chord above a word, after any that are there already. */
    fun plus(line: Int, word: Int, name: String) = withChords(line) { (it + PlacedChord(name, word)).sortedBy { c -> c.word } }

    fun withAfter(line: Int, chord: Int, afterMs: Long?) = withChords(line) { it.mapIndexed { i, c -> if (i == chord) c.copy(afterMs = afterMs) else c } }

    /**
     * Every chord in the lines that have a time, in order. Inside a line, a chord comes as far along as its word is,
     * unless the user has said when. If there's a long pause after the words, the chords don't spread into it.
     */
    fun changes(songMs: Long): List<ChordChange> {
        val timed = lines.indices.filter { lines[it].timeMs != null }
        val gaps = timed.zipWithNext { a, b -> lines[b].timeMs!! - lines[a].timeMs!! }
        val msPerLetter = timed.dropLast(1).mapIndexedNotNull { i, line -> (gaps[i].toDouble() / lines[line].text.length).takeIf { lines[line].text.isNotBlank() } }
            .sorted().let { if (it.isEmpty()) USUAL_MS_PER_LETTER else it[it.size / 2] }
        val changes = ArrayList<ChordChange>()
        timed.forEachIndexed { i, index ->
            val line = lines[index]
            val start = line.timeMs!!
            val gap = gaps.getOrNull(i) ?: (songMs - start).takeIf { it > 0 } ?: Long.MAX_VALUE
            val length = line.text.length
            val wordStarts = line.words.runningFold(0) { at, word -> at + word.length + 1 }
            val guesses = line.chords.mapIndexed { n, chord ->
                if (line.hasOnlyChords) {
                    val whole = if (i < gaps.size) gap else minOf(gap, line.chords.size * USUAL_CHORD_MS)
                    whole * n / line.chords.size
                } else {
                    val sung = minOf(gap.toDouble(), length * msPerLetter * MOST_SLOWER)
                    val along = wordStarts.getOrElse(chord.word) { length }.toDouble() / length
                    (sung * minOf(along, AFTER_THE_WORDS)).toLong()
                }
            }
            var last = 0L
            line.chords.forEachIndexed { n, chord ->
                val nextSet = line.chords.drop(n + 1).firstNotNullOfOrNull { it.afterMs } ?: gap
                last = (chord.afterMs ?: minOf(guesses[n], nextSet)).coerceAtLeast(last).coerceAtMost(gap)
                changes += ChordChange(start + last, index, n, chord.name)
            }
        }
        return changes
    }

    /**
     * Takes the times of lines that [old] has too, in the same order, and of their chords if those are the same. So
     * changing a few words, or pasting chords for lyrics that follow the song, doesn't mean timing it all again.
     */
    fun keepingTimes(old: ChordSheet): ChordSheet {
        val mine = lines.map { it.likeness }
        val theirs = old.lines.map { it.likeness }
        if (mine.size.toLong() * theirs.size > MOST_COMPARED) return this
        // The longest run of lines that both have, which needn't be next to each other.
        val best = Array(mine.size + 1) { IntArray(theirs.size + 1) }
        for (i in mine.indices.reversed()) for (j in theirs.indices.reversed()) {
            best[i][j] = if (mine[i].isNotEmpty() && mine[i] == theirs[j]) best[i + 1][j + 1] + 1 else maxOf(best[i + 1][j], best[i][j + 1])
        }
        val kept = lines.toMutableList()
        var i = 0
        var j = 0
        while (i < mine.size && j < theirs.size) {
            if (mine[i].isNotEmpty() && mine[i] == theirs[j]) {
                val before = old.lines[j]
                val same = lines[i].chords.map { it.name to it.word } == before.chords.map { it.name to it.word }
                kept[i] = lines[i].copy(timeMs = before.timeMs, chords = if (same) before.chords else lines[i].chords)
                i++
                j++
            } else if (best[i + 1][j] >= best[i][j + 1]) i++ else j++
        }
        return ChordSheet(kept)
    }

    /** For the database. [read] brings it back. */
    fun write(): String = JSONArray(
        lines.map { line ->
            JSONObject().putOpt("time", line.timeMs).put("text", line.text).put(
                "chords",
                JSONArray(line.chords.map { JSONObject().put("name", it.name).put("word", it.word).putOpt("after", it.afterMs) }),
            )
        },
    ).toString()

    companion object {
        private const val USUAL_MS_PER_LETTER = 110.0
        private const val USUAL_CHORD_MS = 2_000L

        /** How much slower than the others a line can be before the rest of its time is taken to be a pause. */
        private const val MOST_SLOWER = 1.6

        /** Where a chord after the last word comes, as a part of the line's time. */
        private const val AFTER_THE_WORDS = 0.92
        private const val MOST_COMPARED = 4_000_000L

        fun of(lyrics: Lyrics) = ChordSheet(lyrics.lines.map { ChordLine(it.timeMs, it.text) })

        /** Null if it's damaged. */
        fun read(text: String): ChordSheet? = try {
            val lines = JSONArray(text)
            ChordSheet(
                List(lines.length()) { i ->
                    val line = lines.getJSONObject(i)
                    val chords = line.getJSONArray("chords")
                    ChordLine(
                        if (line.has("time")) line.getLong("time") else null,
                        line.getString("text"),
                        List(chords.length()) { n ->
                            val chord = chords.getJSONObject(n)
                            PlacedChord(chord.getString("name"), chord.getInt("word"), if (chord.has("after")) chord.getLong("after") else null)
                        },
                    )
                },
            )
        } catch (_: JSONException) {
            null
        }

        /** What makes two lines the same: their letters, or the chords if there are no words. */
        private val ChordLine.likeness: String
            get() = if (hasOnlyChords) chords.joinToString(" ", "|") { it.name } else text.filter(Char::isLetterOrDigit).lowercase()
    }
}
