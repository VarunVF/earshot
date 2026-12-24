package io.github.varunvf.player.data

import java.util.Locale

/**
 * Lyrics that the user typed, pasted or timed. Unlike in an .lrc file, only some of the lines may have times, as
 * timing them can be left half done. The lines stay in the order they're written, and their times go up.
 */
object TypedLyrics {
    private val time = Regex("""^\[(\d+):(\d{2})\.(\d{3})]""")

    /** For the database: a line for each, as "[01:02.345]Words", or just the words if it has no time. */
    fun write(lyrics: Lyrics): String = lyrics.lines.joinToString("\n") { line ->
        val words = line.text.replace(lineBreaks, " ")
        line.timeMs?.let { String.format(Locale.ROOT, "[%02d:%02d.%03d]", it / 60_000, it / 1000 % 60, it % 1000) + words } ?: words
    }

    /** Reads what [write] wrote. Nothing is tidied away, as [enter] has done that. */
    fun read(text: String): Lyrics? = Lyrics(
        text.split('\n').map { line ->
            val tag = time.find(line) ?: return@map LyricLine(null, line)
            val (minutes, seconds, thousandths) = tag.destructured
            LyricLine(minutes.toLong() * 60_000 + seconds.toLong() * 1000 + thousandths.toLong(), line.substring(tag.value.length))
        },
    ).takeIf { it.hasWords }

    /**
     * Makes lyrics from what the user entered. Lines that are still as they were in [before], or nearly, keep their
     * times. Null if there are no words.
     */
    fun enter(text: String, before: Lyrics? = null): Lyrics? {
        val entered = Lyrics.parse(text, keepUntimed = true) ?: return null
        val old = before?.lines ?: return entered
        val lines = entered.lines.toMutableList()
        for ((now, then) in match(old.map { it.text }, lines.map { it.text })) {
            val time = old[then].timeMs ?: continue
            if (lines[now].timeMs == null && time in Lyrics(lines).roomFor(now)) lines[now] = lines[now].copy(timeMs = time)
        }
        return Lyrics(lines)
    }

    /** Which line of [old] each line of [new] was, for those that were there. Both go up. */
    private fun match(old: List<String>, new: List<String>): List<Pair<Int, Int>> {
        // Nobody's lyrics are this long, and comparing would take too much memory.
        if (old.size.toLong() * new.size > MOST_COMPARED) return emptyList()
        // How many lines the rest of the two have in common, from each place in both.
        val common = Array(new.size + 1) { IntArray(old.size + 1) }
        for (n in new.indices.reversed()) for (o in old.indices.reversed()) {
            common[n][o] = if (new[n] == old[o]) common[n + 1][o + 1] + 1 else maxOf(common[n + 1][o], common[n][o + 1])
        }
        val found = ArrayList<Pair<Int, Int>>()
        var n = 0
        var o = 0
        var changedNew = 0
        var changedOld = 0
        /** Lines that were changed where they are, such as to put a spelling right. */
        fun changed() {
            if (n - changedNew != o - changedOld) return
            for (i in 0 until n - changedNew) if (isLike(new[changedNew + i], old[changedOld + i])) found += changedNew + i to changedOld + i
        }
        while (n < new.size && o < old.size) {
            if (new[n] == old[o]) {
                changed()
                found += n++ to o++
                changedNew = n
                changedOld = o
            } else if (common[n + 1][o] >= common[n][o + 1]) n++ else o++
        }
        n = new.size
        o = old.size
        changed()
        return found
    }

    /** Whether at least half of the longer line is the start and end of the other. */
    private fun isLike(a: String, b: String): Boolean {
        val start = a.commonPrefixWith(b, ignoreCase = true).length
        val end = a.drop(start).commonSuffixWith(b.drop(start), ignoreCase = true).length
        return (start + end) * 2 >= maxOf(a.length, b.length) && start + end > 0
    }

    private const val MOST_COMPARED = 4_000_000L
    private val lineBreaks = Regex("[\r\n]+")
}

/** Whether someone sings the line. Headings such as "[Chorus]" and empty lines need no time. */
val LyricLine.isSung: Boolean get() = text.isNotBlank() && !(text.startsWith('[') && text.endsWith(']'))

val Lyrics.hasWords: Boolean get() = lines.any { it.text.isNotBlank() }

/** The first line that's sung but has no time yet, from [from] on. */
fun Lyrics.firstUntimed(from: Int = 0): Int? = (from until lines.size).firstOrNull { lines[it].isSung && lines[it].timeMs == null }

fun Lyrics.sungAfter(index: Int): Int? = (index + 1 until lines.size).firstOrNull { lines[it].isSung }

fun Lyrics.sungBefore(index: Int): Int? = (index - 1 downTo 0).firstOrNull { lines[it].isSung }

/** The times that a line can have without changing places with another. */
fun Lyrics.roomFor(index: Int): LongRange =
    (lines.take(index).lastOrNull { it.timeMs != null }?.timeMs ?: 0)..(lines.drop(index + 1).firstOrNull { it.timeMs != null }?.timeMs ?: Long.MAX_VALUE)

/** Says that a line begins at [timeMs]. Other lines lose their times if those can't be right any more. */
fun Lyrics.withTime(index: Int, timeMs: Long) = Lyrics(
    lines.mapIndexed { i, line ->
        val at = line.timeMs
        when {
            i == index -> line.copy(timeMs = timeMs)
            at != null && (i < index && at > timeMs || i > index && at < timeMs) -> line.copy(timeMs = null)
            else -> line
        }
    },
)

/** Moves every line by the same amount, but by less if the first would come before the song's start. */
fun Lyrics.shifted(byMs: Long): Lyrics {
    val by = maxOf(byMs, -(lines.firstNotNullOfOrNull { it.timeMs } ?: 0))
    return Lyrics(lines.map { it.copy(timeMs = it.timeMs?.plus(by)) })
}

fun Lyrics.withoutTimes() = Lyrics(lines.map { it.copy(timeMs = null) })
