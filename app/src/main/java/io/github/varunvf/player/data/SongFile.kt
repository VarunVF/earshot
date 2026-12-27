package io.github.varunvf.player.data

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.inspector.MetadataRetriever
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** How a song's file is encoded, for the info screen. Null where the file doesn't say. */
data class AudioFormat(
    val bitrate: Int?,
    val sampleRate: Int?,
    val channels: Int?,
    val genre: String?,
    val composer: String?,
)

/** Reads things from a song's file that aren't worth keeping in the library. */
@OptIn(UnstableApi::class)
class SongFile(private val context: Context) {

    suspend fun format(track: Track): AudioFormat? {
        if (track.isMissing || track.isScoreOnly) return null
        return runInterruptible(Dispatchers.IO) {
            val uri = track.uri.toUri()
            val tags = runCatching { readTags(uri) }.getOrNull()
            val stream = runCatching { readStream(uri) }.getOrNull()
            if (tags == null && stream == null) null
            else AudioFormat(tags?.bitrate, stream?.sampleRate, stream?.channels, tags?.genre, tags?.composer)
        }
    }

    private fun readTags(uri: Uri): AudioFormat {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            fun text(key: Int) = retriever.extractMetadata(key)?.takeIf { it.isNotBlank() }
            AudioFormat(
                bitrate = text(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull(),
                sampleRate = null,
                channels = null,
                genre = text(MediaMetadataRetriever.METADATA_KEY_GENRE),
                composer = text(MediaMetadataRetriever.METADATA_KEY_COMPOSER),
            )
        } finally {
            retriever.release()
        }
    }

    private fun readStream(uri: Uri): AudioFormat? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            (0 until extractor.trackCount).map(extractor::getTrackFormat)
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?.let {
                    fun number(key: String) = if (it.containsKey(key)) it.getInteger(key) else null
                    AudioFormat(null, number(MediaFormat.KEY_SAMPLE_RATE), number(MediaFormat.KEY_CHANNEL_COUNT), null, null)
                }
        } finally {
            extractor.release()
        }
    }

    /** Lyrics from an .lrc file next to the song if Android allows it, or else from inside the song. */
    suspend fun lyrics(track: Track): Lyrics? {
        if (track.isMissing || track.isScoreOnly) return null
        val beside = withContext(Dispatchers.IO) {
            // Newer Android versions only let apps see audio files here, so this often finds nothing.
            runCatching {
                track.path?.takeIf { it.startsWith("/") }
                    ?.let { File(it.substringBeforeLast('.') + ".lrc") }
                    ?.takeIf { it.canRead() }
                    ?.let { Lyrics.parse(decodeText(it.readBytes())) }
            }.getOrNull()
        }
        return beside ?: embeddedLyrics(track.uri)
    }

    private suspend fun embeddedLyrics(uri: String): Lyrics? {
        val metadata = readMetadata(uri)
        val synced = metadata.firstNotNullOfOrNull { (it as? BinaryFrame)?.takeIf { f -> f.id == "SYLT" }?.let { f -> Id3Lyrics.synced(f.data) } }
        if (synced != null) return synced
        return metadata.mapNotNull { entry ->
            when {
                entry is BinaryFrame && entry.id == "USLT" -> Id3Lyrics.unsynced(entry.data)
                entry is TextInformationFrame && entry.id == "USLT" -> entry.values.firstOrNull()
                entry is VorbisComment && entry.key.uppercase() in vorbisLyrics -> entry.value
                else -> null
            }
        }.mapNotNull(Lyrics::parse).maxByOrNull { it.synced }
    }

    /** The tempo and key in the song's tags, which mostly DJ and practice software writes. */
    suspend fun tempoAndKey(track: Track): TempoAndKey =
        if (track.isMissing || track.isScoreOnly) TempoAndKey() else TempoAndKey.from(readMetadata(track.uri))

    private suspend fun readMetadata(uri: String): List<Metadata.Entry> = runCatching {
        MetadataRetriever.Builder(context, MediaItem.fromUri(uri)).build().use { retriever ->
            val groups = runInterruptible(Dispatchers.IO) { retriever.retrieveTrackGroups().get() }
            (0 until groups.length).flatMap { g ->
                val group = groups[g]
                (0 until group.length).flatMap { i ->
                    group.getFormat(i).metadata?.let { m -> (0 until m.length()).map(m::get) }.orEmpty()
                }
            }
        }
    }.getOrDefault(emptyList())

    private companion object {
        val vorbisLyrics = setOf("LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS", "UNSYNCED LYRICS")
    }
}
