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

    /** Makes lyrics from what the user typed or pasted. Null if there are no words. */
    fun enter(text: String): Lyrics? = Lyrics.parse(text, keepUntimed = true)?.takeIf { it.hasWords }

    /** The lines of what the user typed for one place in the lyrics. A line without words is a gap in the song. */
    fun words(text: String): List<String> = enter(text)?.lines?.map { it.text } ?: listOf("")

    private val lineBreaks = Regex("[\r\n]+")
}

/** Whether someone sings the line. Headings such as "[Chorus]" and empty lines need no time. */
val LyricLine.isSung: Boolean get() = text.isNotBlank() && !(text.startsWith('[') && text.endsWith(']'))

val Lyrics.hasWords: Boolean get() = lines.any { it.text.isNotBlank() }

/** The first line that's sung but has no time yet, from [from] on. */
fun Lyrics.firstUntimed(from: Int = 0): Int? = (from until lines.size).firstOrNull { lines[it].isSung && lines[it].timeMs == null }

/** How many lines are sung but have no time yet. */
val Lyrics.untimed: Int get() = lines.count { it.isSung && it.timeMs == null }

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


/** Changes a line's words. It keeps its time, and any further lines go after it without one. Does nothing if the line has gone. */
fun Lyrics.withWords(index: Int, words: List<String>) =
    if (index !in lines.indices) this
    else Lyrics(lines.take(index) + lines[index].copy(text = words.first()) + words.drop(1).map { LyricLine(null, it) } + lines.drop(index + 1))

/** Puts lines in before the one at [index]. They have no times, and every other line keeps its own. */
fun Lyrics.withLines(index: Int, words: List<String>) = Lyrics(lines.take(index) + words.map { LyricLine(null, it) } + lines.drop(index))

fun Lyrics.without(index: Int) = Lyrics(lines.filterIndexed { i, _ -> i != index })

/** Takes the times away from lines [from] to [to]. */
fun Lyrics.withoutTimes(from: Int, to: Int = lines.lastIndex) =
    Lyrics(lines.mapIndexed { i, line -> if (i in from..to) line.copy(timeMs = null) else line })
