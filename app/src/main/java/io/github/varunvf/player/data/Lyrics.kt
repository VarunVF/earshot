package io.github.varunvf.player.data

import java.nio.ByteBuffer

data class LyricLine(
    /** When the line is sung. Null if the lyrics have no timing. */
    val timeMs: Long?,
    val text: String,
)

data class Lyrics(val lines: List<LyricLine>) {
    val synced: Boolean get() = lines.any { it.timeMs != null }

    /** The line being sung at [positionMs], or -1 before the first one. */
    fun lineAt(positionMs: Long): Int = lines.indexOfLast { it.timeMs != null && it.timeMs <= positionMs }

    /**
     * Parts of the song that nobody sings in, if they're long enough to be worth showing, such as a solo. Each goes
     * from the empty line that it starts at to the last one before the singing goes on, or the song ends.
     */
    fun gaps(songMs: Long): List<IntRange> {
        val gaps = ArrayList<IntRange>()
        var start: Int? = null
        var last = 0
        fun endAt(ms: Long) {
            start?.let { if (ms - lines[it].timeMs!! >= LEAST_GAP_MS) gaps += it..last }
            start = null
        }
        lines.forEachIndexed { i, line ->
            when {
                line.timeMs == null -> if (line.isSung) start = null // Someone sings, but there's no saying when.
                line.text.isNotBlank() -> endAt(line.timeMs)
                else -> {
                    if (start == null) start = i
                    last = i
                }
            }
        }
        endAt(songMs)
        return gaps
    }

    /** With an empty line for the intro, if it's long enough to be a gap and doesn't have one. */
    fun withIntro(): Lyrics {
        val first = lines.indexOfFirst { it.timeMs != null }
        val hasIntro = first >= 0 && lines[first].timeMs!! >= LEAST_GAP_MS && lines.take(first).none { it.isSung }
        return if (hasIntro) Lyrics(listOf(LyricLine(0, "")) + lines) else this
    }

    companion object {
        private const val LEAST_GAP_MS = 5_000L
        private val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
        private val infoTag = Regex("""^\[([a-zA-Z#]+):(.*)]$""")
        private val infoNames = setOf("ar", "ti", "al", "au", "by", "re", "ve", "offset", "length", "la", "lr", "tool", "encoding", "id", "#")
        private val wordTag = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")

        /**
         * Reads an .lrc file or plain lyrics. Null if there's no text in it. If only some lines have times, the
         * others are left out, unless [keepUntimed] says to leave them where they are.
         */
        fun parse(text: String, keepUntimed: Boolean = false): Lyrics? {
            val timed = ArrayList<LyricLine>()
            val plain = ArrayList<LyricLine>()
            /** Every line, with its time. One without goes by the line before it. */
            val all = ArrayList<Pair<Long, LyricLine>>()
            var after = -1L
            var offset = 0L
            // In plain lyrics, something like "[Chorus: both]" is a heading and not information about the file.
            val hasTimes = !keepUntimed || text.lineSequence().any { timeTag.matchesAt(it.trimStart(), 0) }
            for (raw in text.lineSequence()) {
                var line = raw.trim()
                val info = if (hasTimes) infoTag.find(line)?.takeIf { !keepUntimed || it.groupValues[1].lowercase() in infoNames } else null
                if (info != null) {
                    // A positive offset means the lyrics should come up sooner.
                    if (info.groupValues[1].equals("offset", ignoreCase = true)) {
                        offset = info.groupValues[2].trim().removePrefix("+").toLongOrNull() ?: 0
                    }
                    continue
                }
                val times = ArrayList<Long>()
                while (true) {
                    val tag = timeTag.matchAt(line, 0) ?: break
                    val (min, sec, fraction) = tag.destructured
                    times += min.toLong() * 60_000 + sec.toLong() * 1000 + fraction.padEnd(3, '0').toLong()
                    line = line.substring(tag.value.length).trimStart()
                }
                val words = line.replace(wordTag, "").replace(Regex(" {2,}"), " ").trim()
                if (times.isEmpty()) {
                    plain += LyricLine(null, words)
                    all += after to plain.last()
                } else {
                    times.mapTo(timed) { LyricLine(it, words) }
                    times.mapTo(all) { it to LyricLine(it, words) }
                    after = times.first()
                }
            }
            if (timed.any { it.text.isNotEmpty() }) {
                val lines = if (keepUntimed) all.sortedBy { it.first }.map { it.second }.trimmed() else timed.sortedBy { it.timeMs }
                return Lyrics(lines.map { line -> line.copy(timeMs = line.timeMs?.let { (it - offset).coerceAtLeast(0) }) })
            }
            val trimmed = plain.trimmed()
            return if (trimmed.isEmpty()) null else Lyrics(trimmed)
        }

        private fun List<LyricLine>.trimmed(): List<LyricLine> {
            fun LyricLine.isBlank() = timeMs == null && text.isEmpty()
            return dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
        }
    }
}

/** Reads the lyrics frames of an ID3 tag, which Media3 passes on undecoded. */
object Id3Lyrics {
    /** USLT: plain lyrics, which often hold .lrc text. */
    fun unsynced(data: ByteArray): String? {
        if (data.size < 5) return null
        val encoding = Encoding.of(data[0]) ?: return null
        val textStart = encoding.skipText(data, 4) // Past the encoding, language and description.
        return if (textStart >= data.size) null else encoding.decode(data, textStart, data.size).ifBlank { null }
    }

    /** SYLT: lines with a time in milliseconds after each. */
    fun synced(data: ByteArray): Lyrics? {
        if (data.size < 7 || data[4].toInt() != 2) return null // Times counted in MPEG frames aren't supported.
        val encoding = Encoding.of(data[0]) ?: return null
        var at = encoding.skipText(data, 6)
        val lines = ArrayList<LyricLine>()
        while (at < data.size) {
            val end = encoding.endOfText(data, at)
            val timeAt = end + encoding.width
            if (timeAt + 4 > data.size) break
            val time = ByteBuffer.wrap(data, timeAt, 4).int.toLong() and 0xFFFFFFFFL
            val text = encoding.decode(data, at, end)
            // Some files time every word. A new line there starts with a line break.
            if (lines.isEmpty() || text.startsWith("\n") || text.startsWith("\r") || !wordByWord(lines)) {
                lines += LyricLine(time, text)
            } else {
                lines[lines.lastIndex] = lines.last().let { it.copy(text = it.text + text) }
            }
            at = timeAt + 4
        }
        val clean = lines.map { it.copy(text = it.text.trim()) }
        return if (clean.any { it.text.isNotEmpty() }) Lyrics(clean) else null
    }

    private fun wordByWord(lines: List<LyricLine>) = lines.first().text.let { it.startsWith("\n") || it.endsWith(" ") }

    private enum class Encoding(val charset: java.nio.charset.Charset, val width: Int) {
        Latin1(Charsets.ISO_8859_1, 1),
        Utf16(Charsets.UTF_16, 2),
        Utf16Be(Charsets.UTF_16BE, 2),
        Utf8(Charsets.UTF_8, 1),
        ;

        fun endOfText(data: ByteArray, from: Int): Int {
            var i = from
            while (i + width <= data.size) {
                if ((0 until width).all { data[i + it].toInt() == 0 }) return i
                i += width
            }
            return data.size
        }

        fun skipText(data: ByteArray, from: Int) = endOfText(data, from) + width

        fun decode(data: ByteArray, from: Int, to: Int): String {
            // Without a byte order mark, ID3 tags are little-endian in practice.
            val hasMark = to - from >= 2 && ((data[from].toInt() and 0xFF) + (data[from + 1].toInt() and 0xFF)) == 0xFF + 0xFE
            val actual = if (this == Utf16 && !hasMark) Charsets.UTF_16LE else charset
            return String(data, from, (to - from).coerceAtLeast(0), actual).trimEnd('\u0000')
        }

        companion object {
            fun of(code: Byte) = entries.getOrNull(code.toInt())
        }
    }
}
