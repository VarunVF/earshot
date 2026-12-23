package io.github.varunvf.player.data

import android.content.Context
import android.media.AudioFormat as PcmFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.LruCache
import androidx.core.net.toUri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Adds up how loud a song is over its length, in [bars] steps. */
class WaveformBuilder(private val bars: Int, private val durationUs: Long) {
    private val squares = DoubleArray(bars)
    private val counts = LongArray(bars)

    /** [level] is one sample, from -1 to 1. */
    fun add(timeUs: Long, level: Float) {
        val bar = (timeUs * bars / durationUs.coerceAtLeast(1)).toInt()
        if (bar !in 0 until bars) return
        squares[bar] += (level * level).toDouble()
        counts[bar]++
    }

    /** From 0 to 100, where the loudest bar is 100. */
    fun build(): ByteArray {
        val levels = DoubleArray(bars) { if (counts[it] == 0L) 0.0 else sqrt(squares[it] / counts[it]) }
        val most = levels.max()
        return ByteArray(bars) { if (most <= 0) 0 else (levels[it] / most * 100).toInt().toByte() }
    }
}

/**
 * Draws a song's shape and finds where its sounds start, by decoding all of it once. The results are
 * small, so they're kept in the cache.
 */
class WaveformLoader(private val context: Context) {
    private val recentShapes = LruCache<String, ByteArray>(8)
    private val recentOnsets = LruCache<String, ByteArray>(2)

    /** One at a time, because each uses one of the phone's few decoders. */
    private val lock = Mutex()

    /** How loud the song is along its length. Null if it's very long, or can't be decoded here. */
    suspend fun load(track: Track): ByteArray? = read(track, SHAPES, recentShapes) { it.size == BARS }

    /** Null in the same cases as [load]. */
    suspend fun onsets(track: Track): Onsets? = read(track, ONSETS, recentOnsets) { it.isNotEmpty() }?.let(::Onsets)

    private suspend fun read(track: Track, folder: String, recent: LruCache<String, ByteArray>, isWhole: (ByteArray) -> Boolean): ByteArray? {
        if (track.isMissing || track.durationMs !in 1..LONGEST_MS) return null
        val name = "${track.id}-${track.sizeBytes}-${track.durationMs}"
        recent.get(name)?.let { return it }
        return withContext(Dispatchers.IO) {
            lock.withLock {
                fun file(folder: String) = File(File(context.cacheDir, folder).apply { mkdirs() }, name)
                val saved = runCatching { file(folder).readBytes() }.getOrNull()?.takeIf(isWhole)
                val found = saved ?: runCatching { decode(track) { ensureActive() } }
                    .onFailure { ensureActive() }
                    .getOrNull()
                    ?.also { made -> made.forEach { (kind, bytes) -> runCatching { file(kind).writeBytes(bytes) } } }
                    ?.get(folder)
                found?.also { recent.put(name, it) }
            }
        }
    }

    /** What to keep about the song, by the folder it goes in. */
    private fun decode(track: Track, checkActive: () -> Unit): Map<String, ByteArray>? {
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
            fun result() = mapOf(SHAPES to waveform.build(), ONSETS to onsets.build().strengths)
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
                        decoder.getOutputBuffer(slot)?.let { measure(it, info, float, rate, channels, waveform, onsets) }
                        decoder.releaseOutputBuffer(slot, false)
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
            onsets.add(info.presentationTimeUs + moment * 1_000_000L / rate, sum / channels, rate)
        }
    }

    companion object {
        const val BARS = 400
        private const val SHAPES = "waveforms"
        private const val ONSETS = "onsets"
        private const val LONGEST_MS = 20 * 60_000L
        private const val WAIT_US = 5_000L

        /** Not a multiple of two, so it looks at both sides of a stereo song. */
        private const val SAMPLE_STEP = 17
    }
}
