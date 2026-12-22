package io.github.varunvf.player.data

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.text.Normalizer
import kotlin.math.abs

data class M3uEntry(
    val location: String,
    /** The label after the comma in an #EXTINF line, usually "Artist - Title". */
    val label: String?,
    val durationSec: Int?,
)

data class M3uPlaylist(val name: String?, val entries: List<M3uEntry>)

/**
 * Reads and writes M3U playlists, the plain-text format most music players share.
 * An M3U lists file locations, so reading one means finding those files in the library.
 */
object M3u {
    private val extInf = Regex("""^#EXTINF:\s*(-?\d+)?[^,]*,(.*)$""", RegexOption.IGNORE_CASE)
    private const val DURATION_SLACK_SEC = 3

    fun parse(bytes: ByteArray): M3uPlaylist {
        var name: String? = null
        var label: String? = null
        var duration: Int? = null
        val entries = ArrayList<M3uEntry>()
        for (raw in decode(bytes).lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#PLAYLIST:", ignoreCase = true) ->
                    name = line.substringAfter(':').trim().ifEmpty { null }
                line.startsWith("#") -> extInf.find(line)?.let { m ->
                    duration = m.groupValues[1].toIntOrNull()?.takeIf { it > 0 }
                    label = m.groupValues[2].trim().ifEmpty { null }
                }
                else -> {
                    entries += M3uEntry(line, label, duration)
                    label = null
                    duration = null
                }
            }
        }
        return M3uPlaylist(name, entries)
    }

    fun write(name: String, tracks: List<Track>): String = buildString {
        append("#EXTM3U\n")
        append("#PLAYLIST:").append(name.oneLine()).append('\n')
        for (t in tracks) {
            append("#EXTINF:").append(if (t.durationMs > 0) (t.durationMs + 500) / 1000 else -1).append(',')
            append(listOfNotNull(t.artist, t.title).joinToString(" - ").oneLine()).append('\n')
            // Picked files have no path other apps could use, but the name still helps find them.
            val location = (t.path ?: t.title).oneLine()
            append(if (location.startsWith("#")) "./$location" else location).append('\n')
        }
    }

    /** Finds each entry's song in the library, or null if it isn't there. */
    fun match(entries: List<M3uEntry>, library: List<Track>): List<Track?> {
        val byFileName = library.filter { it.path != null }.groupBy { segments(it.path!!).lastOrNull() }
        val byTitle = library.groupBy { it.title.normalised() }
        return entries.map { entry ->
            matchByLocation(entry, entry.location, byFileName)
                ?: percentDecode(entry.location)?.let { matchByLocation(entry, it, byFileName) }
                ?: matchByLabel(entry, byTitle)
        }
    }

    /** The file name must be the same; the more parent folders agree, the better the match. */
    private fun matchByLocation(entry: M3uEntry, location: String, byFileName: Map<String?, List<Track>>): Track? {
        val wanted = segments(location)
        val candidates = byFileName[wanted.lastOrNull() ?: return null] ?: return null
        val scores = candidates.associateWith { track ->
            segments(track.path!!).asReversed().zip(wanted.asReversed()).takeWhile { (a, b) -> a == b }.size
        }
        val best = scores.values.max()
        val closest = candidates.filter { scores[it] == best }
        val confirmed = closest.firstOrNull { entry.agreesWith(it) }
        if (confirmed != null) return confirmed
        // Names like "01 Intro.mp3" repeat between albums. If only the name matches, and the
        // playlist describes a different song, this isn't it.
        val onlyNameMatches = best == 1 && wanted.size > 1 && closest.all { segments(it.path!!).size > 1 }
        val described = entry.label != null || entry.durationSec != null
        return if (onlyNameMatches && described) null else closest.first()
    }

    private fun matchByLabel(entry: M3uEntry, byTitle: Map<String, List<Track>>): Track? {
        val label = entry.label ?: return null
        // Either part can contain " - ", so try every way of splitting "Artist - Title".
        val dashes = Regex(" - ").findAll(label).map { it.range }
        val splits = dashes.map { label.take(it.first) to label.substring(it.last + 1) }
        for ((artist, title) in splits) {
            byTitle[title.normalised()]
                ?.firstOrNull { it.artist?.normalised() == artist.normalised() && entry.durationFits(it) }
                ?.let { return it }
        }
        // Without an artist, a title alone is only enough if nothing else shares it.
        return byTitle[label.normalised()]?.singleOrNull()?.takeIf { entry.durationFits(it) }
    }

    private fun M3uEntry.agreesWith(track: Track): Boolean {
        val titleFits = label?.normalised()?.endsWith(track.title.normalised())
        return when {
            durationSec != null && track.durationMs > 0 -> durationFits(track)
            else -> titleFits ?: false
        }
    }

    private fun M3uEntry.durationFits(track: Track): Boolean =
        durationSec == null || track.durationMs <= 0 || abs(durationSec - track.durationMs / 1000) <= DURATION_SLACK_SEC

    private fun segments(location: String): List<String> =
        location.normalised().removePrefix("file://").split('/', '\\').filter { it.isNotEmpty() && it != "." && it != ".." }

    /** File names can store "é" as one character or two, depending on where they came from. */
    private fun String.normalised() = Normalizer.normalize(this, Normalizer.Form.NFC).trim().lowercase()

    private fun String.oneLine() = replace(Regex("[\\r\\n]+"), " ").trim()

    /** Turns "My%20Song.mp3" into "My Song.mp3". Null if there's nothing to decode. */
    private fun percentDecode(text: String): String? {
        if (!text.contains('%')) return null
        val out = java.io.ByteArrayOutputStream(text.length)
        var i = 0
        while (i < text.length) {
            val code = if (text[i] == '%' && i + 2 < text.length) text.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (code != null) {
                out.write(code)
                i += 3
            } else {
                val end = text.offsetByCodePoints(i, 1)
                out.write(text.substring(i, end).toByteArray())
                i = end
            }
        }
        return out.toString("UTF-8")
    }

    /** .m3u8 files are UTF-8. Older .m3u files often use the Windows Western encoding. */
    private fun decode(bytes: ByteArray): String {
        val text = when {
            bytes.startsWith(0xFF, 0xFE) || bytes.startsWith(0xFE, 0xFF) -> String(bytes, Charsets.UTF_16)
            else -> try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                String(bytes, charset("windows-1252"))
            }
        }
        return text.removePrefix("\uFEFF")
    }

    private fun ByteArray.startsWith(a: Int, b: Int) = size >= 2 && this[0] == a.toByte() && this[1] == b.toByte()
}
