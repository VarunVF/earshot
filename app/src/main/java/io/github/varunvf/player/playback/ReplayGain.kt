package io.github.varunvf.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.Metadata
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import kotlin.math.log10
import kotlin.math.pow

enum class GainMode(val label: String) {
    Off("Off"),
    Track("Every song equally loud"),
    Album("Keep the differences within an album"),
}

/** The loudness a song's tags say it has, as the change in decibels that evens it out. */
data class GainTags(
    val trackDb: Float? = null,
    val albumDb: Float? = null,
    /** The loudest sample, where 1 is the most a file can hold. */
    val trackPeak: Float? = null,
    val albumPeak: Float? = null,
)

/** How to play a song: turned down with [volume], or up with [boostMillibels]. */
data class Gain(val volume: Float = 1f, val boostMillibels: Int = 0) {
    /** The same, but [db] louder or quieter. */
    fun trimmed(db: Int): Gain {
        if (db == 0) return this
        val total = 20 * log10(volume) + boostMillibels / 100f + db
        return if (total <= 0) Gain(volume = 10f.pow(total / 20)) else Gain(boostMillibels = (total * 100).toInt())
    }
}

@OptIn(UnstableApi::class)
object ReplayGain {
    /** Beyond this the tags are more likely wrong than the song that quiet. */
    private const val MAX_BOOST_DB = 12f

    fun gainFor(tags: GainTags, mode: GainMode): Gain {
        val (wanted, peak) = when (mode) {
            GainMode.Off -> return Gain()
            GainMode.Track -> (tags.trackDb ?: tags.albumDb) to (tags.trackPeak ?: tags.albumPeak)
            GainMode.Album -> (tags.albumDb ?: tags.trackDb) to (tags.albumPeak ?: tags.trackPeak)
        }
        if (wanted == null) return Gain()
        if (wanted <= 0) return Gain(volume = 10f.pow(wanted / 20))
        // Don't turn it up so far that the loudest part distorts.
        val room = if (peak != null && peak > 0) (-20 * log10(peak)).coerceAtLeast(0f) else MAX_BOOST_DB
        return Gain(boostMillibels = (minOf(wanted, room, MAX_BOOST_DB) * 100).toInt())
    }

    fun read(tracks: Tracks): GainTags = parse(
        tracks.groups.filter { it.isSelected }.flatMap { group ->
            (0 until group.length).flatMap { i ->
                group.getTrackFormat(i).metadata?.let { m -> (0 until m.length()).map(m::get) }.orEmpty()
            }
        },
    )

    fun parse(entries: List<Metadata.Entry>): GainTags {
        val tags = HashMap<String, String>()
        for (entry in entries) {
            when (entry) {
                is TextInformationFrame -> entry.description?.let { tags[it.uppercase()] = entry.values.firstOrNull().orEmpty() }
                is VorbisComment -> tags[entry.key.uppercase()] = entry.value
                is InternalFrame -> tags[entry.description.uppercase()] = entry.text
            }
        }
        fun number(name: String) = tags[name]?.trim()?.substringBefore(' ')?.removeSuffix("dB")?.replace(',', '.')?.toFloatOrNull()

        // Opus counts in 256ths of a decibel, and aims 5 dB lower than ReplayGain does.
        fun opus(name: String) = tags[name]?.trim()?.toIntOrNull()?.let { it / 256f + 5f }
        return GainTags(
            trackDb = number("REPLAYGAIN_TRACK_GAIN") ?: opus("R128_TRACK_GAIN"),
            albumDb = number("REPLAYGAIN_ALBUM_GAIN") ?: opus("R128_ALBUM_GAIN"),
            trackPeak = number("REPLAYGAIN_TRACK_PEAK"),
            albumPeak = number("REPLAYGAIN_ALBUM_PEAK"),
        )
    }
}
