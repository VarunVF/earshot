package io.github.varunvf.player.data

import android.content.Context
import android.media.AudioFormat as PcmFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.LruCache
import androidx.core.net.toUri
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Adds up how loud a song is over its length, in [bars] steps. */
class WaveformBuilder(private val bars: Int, private val durationUs: Long) {
    private val squares = DoubleArray(bars)
    private val counts = LongArray(bars)

    /** The bar that's being added to. */
    private var newest = 0

    /** [level] is one sample, from -1 to 1. */
    fun add(timeUs: Long, level: Float) {
        val bar = (timeUs * bars / durationUs.coerceAtLeast(1)).toInt()
        if (bar !in 0 until bars) return
        newest = maxOf(newest, bar)
        squares[bar] += (level * level).toDouble()
        counts[bar]++
    }

    /** From 0 to 100, where the loudest bar is 100. */
    fun build(): ByteArray = levels(bars, loudest = 0.0)

    /**
     * The bars that are finished, while the song is being read in order. The loudest part may be yet to come, so
     * a quiet start is drawn small, and louder parts seldom shrink what's there already.
     */
    fun soFar(): ByteArray = levels(newest, USUALLY_LOUDEST)

    private fun levels(count: Int, loudest: Double): ByteArray {
        val levels = DoubleArray(count) { if (counts[it] == 0L) 0.0 else sqrt(squares[it] / counts[it]) }
        val most = maxOf(levels.maxOrNull() ?: 0.0, loudest)
        return ByteArray(count) { if (most <= 0) 0 else (levels[it] / most * 100).toInt().toByte() }
    }

    private companion object {
        const val USUALLY_LOUDEST = 0.2
    }
}

/** What there is to draw of a song's shape. Levels are from 0 to 100. */
sealed interface SongShape {
    /** The song is being read, and [levels] are the first of [WaveformLoader.BARS]. */
    class Reading(val levels: ByteArray) : SongShape

    class Whole(val levels: ByteArray) : SongShape

    /** Longer than [WaveformLoader.LONGEST_MS]. */
    data object TooLong : SongShape

    data object Unreadable : SongShape
}

/**
 * Draws a song's shape and finds where its sounds start, by decoding all of it once. The results are
 * small, so they're kept in the cache.
 */
open class WaveformLoader(
    private val context: Context,
    /** Where to find the sound of a score that has no recording. */
    private val soundOf: suspend (Track) -> File = { throw FileNotFoundException() },
) {
    private val recentShapes = LruCache<String, ByteArray>(8)
    private val recentOnsets = LruCache<String, ByteArray>(2)
    private val recentPitches = LruCache<String, ByteArray>(1)

    /** One at a time, because each uses one of the phone's few decoders. */
    private val lock = Mutex()

    /** The song that's being decoded, and its shape so far, whichever of [shape] and [onsets] asked for it. */
    private val reading = MutableStateFlow<Pair<String, ByteArray>?>(null)

    /** How loud the song is along its length, as it's being read and then all of it. */
    fun shape(track: Track): Flow<SongShape> = channelFlow {
        if (track.durationMs > LONGEST_MS) return@channelFlow send(SongShape.TooLong)
        saved(track, SHAPES, recentShapes)?.let { return@channelFlow send(SongShape.Whole(it)) }
        send(SongShape.Reading(ByteArray(0)))
        val watching = launch {
            reading.collect { now -> if (now?.first == nameOf(track)) send(SongShape.Reading(now.second)) }
        }
        val levels = read(track, SHAPES, recentShapes)
        watching.cancelAndJoin()
        send(if (levels == null) SongShape.Unreadable else SongShape.Whole(levels))
    }.conflate()

    /** Null if the song is very long, or can't be decoded here. */
    suspend fun onsets(track: Track): Onsets? = read(track, ONSETS, recentOnsets)?.let(::Onsets)

    /** Only for following scores, so it isn't worked out along with the rest. Null as for [onsets]. */
    suspend fun pitches(track: Track): Pitches? = read(track, PITCHES, recentPitches)?.let(::Pitches)

    private fun nameOf(track: Track) = "${track.id}-${track.sizeBytes}-${track.durationMs}"

    private fun file(track: Track, folder: String) = File(File(context.cacheDir, folder).apply { mkdirs() }, nameOf(track))

    private suspend fun saved(track: Track, folder: String, recent: LruCache<String, ByteArray>): ByteArray? =
        recent.get(nameOf(track)) ?: withContext(Dispatchers.IO) {
            runCatching { file(track, folder).readBytes() }.getOrNull()
                ?.takeIf { if (folder == SHAPES) it.size == BARS else it.isNotEmpty() }
                ?.also { recent.put(nameOf(track), it) }
        }

    private suspend fun read(track: Track, folder: String, recent: LruCache<String, ByteArray>): ByteArray? {
        if (track.isMissing || track.durationMs !in 1..LONGEST_MS) return null
        saved(track, folder, recent)?.let { return it }
        return withContext(Dispatchers.IO) {
            lock.withLock {
                // It may have been read while waiting.
                saved(track, folder, recent) ?: try {
                    runCatching {
                        val source = if (track.isScoreOnly) track.copy(uri = soundOf(track).toUri().toString()) else track
                        decode(source, folder == PITCHES, { reading.value = nameOf(track) to it }) { ensureActive() }
                    }
                        .onFailure { ensureActive() }
                        .getOrNull()
                        ?.also { made -> made.forEach { (kind, bytes) -> runCatching { file(track, kind).writeBytes(bytes) } } }
                        ?.get(folder)
                        ?.also { recent.put(nameOf(track), it) }
                } finally {
                    reading.value = null
                }
            }
        }
    }

    /** What to keep about the song, by the folder it goes in. */
    protected open fun decode(track: Track, withPitches: Boolean, onProgress: (ByteArray) -> Unit, checkActive: () -> Unit): Map<String, ByteArray>? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, track.uri.toUri(), null)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(index)
            val format = extractor.getTrackFormat(index)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else track.durationMs * 1000
            val waveform = WaveformBuilder(BARS, durationUs)
            val onsets = OnsetBuilder(durationUs)
            val pitches = if (withPitches) PitchBuilder(durationUs) else null
            fun result() = buildMap {
                put(SHAPES, waveform.build())
                put(ONSETS, onsets.build().strengths)
                pitches?.let { put(PITCHES, it.build().strengths) }
            }
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            decoder.configure(format, null, null, 0)
            decoder.start()

            var float = false
            var rate = 0
            var channels = 0
            fun readOutputFormat(out: MediaFormat) {
                float = out.containsKey(MediaFormat.KEY_PCM_ENCODING) && out.getInteger(MediaFormat.KEY_PCM_ENCODING) == PcmFormat.ENCODING_PCM_FLOAT
                rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }
            readOutputFormat(format)

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var idle = 0
            var shownAt = 0L
            while (true) {
                checkActive()
                if (!inputDone) {
                    val slot = decoder.dequeueInputBuffer(WAIT_US)
                    if (slot >= 0) {
                        val size = extractor.readSampleData(decoder.getInputBuffer(slot)!!, 0)
                        inputDone = size < 0
                        if (inputDone) decoder.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        else decoder.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
                when (val slot = decoder.dequeueOutputBuffer(info, WAIT_US)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> readOutputFormat(decoder.outputFormat)
                    // Some decoders never say they've finished.
                    MediaCodec.INFO_TRY_AGAIN_LATER -> if (inputDone && ++idle > 200) return result()
                    else -> if (slot >= 0) {
                        idle = 0
                        decoder.getOutputBuffer(slot)?.let { measure(it, info, float, rate, channels, waveform, onsets, pitches) }
                        decoder.releaseOutputBuffer(slot, false)
                        val now = SystemClock.elapsedRealtime()
                        if (now - shownAt >= SHOW_EVERY_MS) {
                            shownAt = now
                            onProgress(waveform.soFar())
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return result()
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }

    private fun measure(
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
        float: Boolean,
        rate: Int,
        channels: Int,
        waveform: WaveformBuilder,
        onsets: OnsetBuilder,
        pitches: PitchBuilder?,
    ) {
        buffer.position(info.offset).limit(info.offset + info.size)
        val pcm = buffer.slice().order(ByteOrder.nativeOrder())
        val count = info.size / if (float) 4 else 2
        fun level(i: Int) = (if (float) pcm.getFloat(i * 4) else pcm.getShort(i * 2) / 32768f).takeIf { abs(it) <= 1f } ?: 1f
        // Some of the samples are plenty for a picture.
        for (i in 0 until count step SAMPLE_STEP) {
            waveform.add(info.presentationTimeUs + i / channels * 1_000_000L / rate, level(i))
        }
        for (moment in 0 until count / channels) {
            var sum = 0f
            for (channel in 0 until channels) sum += level(moment * channels + channel)
            val timeUs = info.presentationTimeUs + moment * 1_000_000L / rate
            onsets.add(timeUs, sum / channels, rate)
            pitches?.add(timeUs, sum / channels, rate)
        }
    }

    companion object {
        const val BARS = 400
        const val LONGEST_MS = 20 * 60_000L
        const val SHAPES = "waveforms"
        const val ONSETS = "onsets"
        const val PITCHES = "pitches"
        private const val SHOW_EVERY_MS = 100L
        private const val WAIT_US = 5_000L

        /** Not a multiple of two, so it looks at both sides of a stereo song. */
        private const val SAMPLE_STEP = 17
    }
}
