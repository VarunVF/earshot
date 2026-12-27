package io.github.varunvf.player.score

import io.github.varunvf.player.data.decodeText
import java.io.InputStream
import java.util.zip.ZipInputStream

/** What a score was made with, as far as its file shows. [label] is what the user calls it. */
enum class ScoreKind(val label: String) {
    GuitarPro("Guitar Pro"),
    MusicXml("MusicXML"),
    Text("Text tab"),
    Pdf("PDF"),
    Pictures("Pictures");

    companion object {
        /** For a score that Earshot can read, by how its file begins. [file] must be able to go back to its start. */
        fun of(file: InputStream): ScoreKind {
            file.mark(START)
            val start = ByteArray(START / 2)
            var size = 0
            while (size < start.size) size += file.read(start, size, start.size - size).takeIf { it > 0 } ?: break
            file.reset()
            val letters = String(start, 0, size, Charsets.ISO_8859_1)
            return when {
                // Up to version 5 and in version 6. Later ones are zip files, as compressed MusicXML is.
                "FICHIER GUITAR PRO" in letters.take(40) || letters.startsWith("BCF") -> GuitarPro
                letters.startsWith("PK") -> if (ZipInputStream(file).holds("score.gpif")) GuitarPro else MusicXml
                XML.matchesAt(decodeText(start.copyOf(size)), 0) -> MusicXml
                else -> Text
            }
        }

        private fun ZipInputStream.holds(name: String) = generateSequence { nextEntry }.any { it.name.substringAfterLast('/') == name }

        private const val START = 1024

        /** Not just any angle bracket, as a text tab can start with something like "<Verse>". */
        private val XML = Regex("\\s*<([?!]|score-)")
    }
}
