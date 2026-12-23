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

/** Draws a song's shape by decoding all of it once. The result is small, so it's kept in the cache. */
class WaveformLoader(private val context: Context) {
    private val recent = LruCache<String, ByteArray>(8)

    /** One at a time, because each uses one of the phone's few decoders. */
    private val lock = Mutex()

    /** Null if the song is very long, or can't be decoded here. */
    suspend fun load(track: Track): ByteArray? {
        if (track.isMissing || track.durationMs !in 1..LONGEST_MS) return null
        val name = "${track.id}-${track.sizeBytes}-${track.durationMs}"
        recent.get(name)?.let { return it }
        return withContext(Dispatchers.IO) {
            lock.withLock {
                val file = File(File(context.cacheDir, "waveforms").apply { mkdirs() }, name)
                val saved = runCatching { file.readBytes() }.getOrNull()?.takeIf { it.size == BARS }
                val waveform = saved ?: runCatching { decode(track) { ensureActive() } }
                    .onFailure { ensureActive() }
                    .getOrNull()
                    ?.also { runCatching { file.writeBytes(it) } }
                waveform?.also { recent.put(name, it) }
            }
        }
    }

    private fun decode(track: Track, checkActive: () -> Unit): ByteArray? {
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
            val builder = WaveformBuilder(BARS, durationUs)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            decoder.configure(format, null, null, 0)
            decoder.start()

            var float = false
            var samplesPerMs = 0.0
            fun readOutputFormat(out: MediaFormat) {
                float = out.containsKey(MediaFormat.KEY_PCM_ENCODING) && out.getInteger(MediaFormat.KEY_PCM_ENCODING) == PcmFormat.ENCODING_PCM_FLOAT
                samplesPerMs = out.getInteger(MediaFormat.KEY_SAMPLE_RATE) * out.getInteger(MediaFormat.KEY_CHANNEL_COUNT) / 1000.0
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
                    MediaCodec.INFO_TRY_AGAIN_LATER -> if (inputDone && ++idle > 200) return builder.build()
                    else -> if (slot >= 0) {
                        idle = 0
                        decoder.getOutputBuffer(slot)?.let { measure(it, info, float, samplesPerMs, builder) }
                        decoder.releaseOutputBuffer(slot, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return builder.build()
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }

    /** Looks at some of the samples, which is plenty for a picture. */
    private fun measure(buffer: ByteBuffer, info: MediaCodec.BufferInfo, float: Boolean, samplesPerMs: Double, into: WaveformBuilder) {
        buffer.position(info.offset).limit(info.offset + info.size)
        val pcm = buffer.slice().order(ByteOrder.nativeOrder())
        val count = info.size / if (float) 4 else 2
        var i = 0
        while (i < count) {
            val level = if (float) pcm.getFloat(i * 4) else pcm.getShort(i * 2) / 32768f
            into.add(info.presentationTimeUs + (i / samplesPerMs * 1000).toLong(), level.takeIf { abs(it) <= 1f } ?: 1f)
            i += SAMPLE_STEP
        }
    }

    companion object {
        const val BARS = 400
        private const val LONGEST_MS = 20 * 60_000L
        private const val WAIT_US = 5_000L

        /** Not a multiple of two, so it looks at both sides of a stereo song. */
        private const val SAMPLE_STEP = 17
    }
}
