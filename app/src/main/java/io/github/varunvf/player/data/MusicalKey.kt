package io.github.varunvf.player.data

import androidx.annotation.OptIn
import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import kotlin.math.roundToInt

/** A key such as E♭ or F♯ minor. [tonic] counts semitones up from C. */
data class MusicalKey(val tonic: Int, val minor: Boolean) {
    fun shifted(semitones: Int) = copy(tonic = (tonic + semitones).mod(12))

    override fun toString() = if (minor) "${minorNames[tonic]} minor" else majorNames[tonic]

    companion object {
        // The names musicians use most, which differ between major and minor.
        private val majorNames = listOf("C", "D♭", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")
        private val minorNames = listOf("C", "C♯", "D", "E♭", "E", "F", "F♯", "G", "G♯", "A", "B♭", "B")
        private val letters = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)
        private val named = Regex("([A-Ga-g])\\s*([#♯b♭]|sharp|flat)?\\s*(m|min|minor|maj|major)?", RegexOption.IGNORE_CASE)

        /** The wheel DJs number keys on: 8B is C, and each step up is a fifth. */
        private val camelot = Regex("(1[0-2]|[1-9])([ABab])")

        /** Reads "Am", "Eb", "F# minor" or "8A". Null if it isn't a key. */
        fun parse(text: String): MusicalKey? {
            camelot.matchEntire(text.trim())?.let {
                val minor = it.groupValues[2].equals("A", ignoreCase = true)
                val fifths = it.groupValues[1].toInt() - 8
                return MusicalKey(((if (minor) 9 else 0) + fifths * 7).mod(12), minor)
            }
            val match = named.matchEntire(text.trim()) ?: return null
            val (letter, accidental, mode) = match.destructured
            val shift = when (accidental.lowercase()) {
                "#", "♯", "sharp" -> 1
                "b", "♭", "flat" -> -1
                else -> 0
            }
            // A capital M alone can mean major.
            val minor = mode == "m" || mode.lowercase().startsWith("min")
            return MusicalKey((letters.getValue(letter.uppercase().single()) + shift).mod(12), minor)
        }
    }
}

data class TempoAndKey(val bpm: Int? = null, val key: MusicalKey? = null) {
    @OptIn(UnstableApi::class)
    companion object {
        private val tempoTags = setOf("TBPM", "BPM", "TEMPO", "TMPO")
        private val keyTags = setOf("TKEY", "KEY", "INITIALKEY", "INITIAL KEY")

        fun from(entries: List<Metadata.Entry>): TempoAndKey {
            var bpm: Int? = null
            var key: MusicalKey? = null
            for (entry in entries) {
                val (name, value) = when (entry) {
                    is TextInformationFrame -> (if (entry.id == "TXXX") entry.description.orEmpty() else entry.id) to entry.values.firstOrNull()
                    is VorbisComment -> entry.key to entry.value
                    is InternalFrame -> entry.description to entry.text
                    else -> continue
                }
                if (value == null) continue
                when (name.uppercase()) {
                    in tempoTags -> bpm = bpm ?: value.trim().replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() }?.roundToInt()?.takeIf { it in 30..300 }
                    in keyTags -> key = key ?: MusicalKey.parse(value)
                }
            }
            return TempoAndKey(bpm, key)
        }
    }
}
