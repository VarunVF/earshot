package io.github.varunvf.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToLong

/** Whether both are PCM laid out in the same way. */
@OptIn(UnstableApi::class)
private fun Format.soundsLike(other: Format) = Util.isEncodingLinearPcm(pcmEncoding) &&
    sampleRate == other.sampleRate && channelCount == other.channelCount && pcmEncoding == other.pcmEncoding

/** A stretch of a song, decoded ahead of time. [firstUs] is where in the song [pcm] starts. */
@OptIn(UnstableApi::class)
class LoopHead(val format: Format, val firstUs: Long, val pcm: ByteBuffer) {
    val frameSize = Util.getPcmFrameSize(format.pcmEncoding, format.channelCount)
    val frames = pcm.limit() / frameSize

    fun fits(other: Format) = format.soundsLike(other)
}

/**
 * A jump to make without a pause: from [endUs] in the song, or from its very end if that's null, to [startUs].
 * Nothing after [untilUs] is played from [head]. [next] is the speed and pitch after the jump, or null to keep them.
 */
data class LoopSeam(val endUs: Long?, val startUs: Long, val untilUs: Long?, val head: LoopHead, val next: PlaybackParameters?)

/**
 * Seeking throws away the sound that's waiting to be played, and the speaker goes quiet until the player has read the
 * file again. This sink avoids that at each of the [seams]. It cuts the sound off exactly at the end of the loop and
 * writes the start of the loop, which was decoded earlier, right behind it. When the end is heard, the player seeks as
 * usual, but the sound carries on, and what the player then decodes joins on where the prepared sound stops.
 *
 * Runs on the player's own thread.
 */
@OptIn(UnstableApi::class)
class LoopSink(sink: AudioSink) : ForwardingAudioSink(sink) {
    /**
     * Told of a jump that should have been made by now, or whose sound can't be written, with what the log needs to
     * say about it. Until the player seeks, nothing more is heard. It's told again while that lasts, even if the music
     * is just paused.
     */
    var onMissed: (LoopSeam, report: String) -> Unit = { _, _ -> }

    private var seams = emptyList<LoopSeam>()
    private var config: AudioSink.AudioSinkConfig? = null
    private var streamOffsetUs = 0L

    /** How far the time that the real sink counts in is ahead of the player's. */
    private var shiftUs = 0L

    /** The buffer that's being written, and how much of it to write. */
    private var current: ByteBuffer? = null
    private var currentFrom = 0
    private var currentLimit = 0
    private var currentUs = 0L
    private var currentSeam: LoopSeam? = null

    /** Where the last sound written ends, by the player's time, and its last frame. */
    private var writtenToUs = C.TIME_UNSET
    private var lastFrame = FloatArray(0)

    /** The jump that has been written but not made yet. */
    private var waiting: LoopSeam? = null
    private var cutAtUs = 0L
    private var cutAtEndOfSong = false
    private var toldAtMs = C.TIME_UNSET

    /** The last jump that was made. */
    private var crossed: LoopSeam? = null

    /** Where the sound is while a jump waits, and since when. */
    private var stoodAtUs = C.TIME_UNSET
    private var stoodSinceMs = 0L
    private var clock = Clock.DEFAULT

    /**
     * What's left to write of the start of the loop, and the piece of it that's being written. Pieces the size that a
     * decoder gives are what the real sink is used to.
     */
    private var head: ByteBuffer? = null
    private var piece: ByteBuffer? = null
    private var headAtUs = 0L

    /** Set while the player makes the jump, when it mustn't stop the sound. */
    private var jumping = false
    private var held = false
    private var isPlaying = false
    private var parametersBefore: PlaybackParameters? = null
    private var join: Join? = null

    /**
     * Sets the jumps to make. Returns true if the sound that's waiting to be played doesn't suit them. The player then
     * has to seek, to get rid of it.
     */
    fun setSeams(new: List<LoopSeam>): Boolean {
        val added = new - seams.toSet()
        seams = new
        val written = waiting
        // It's too late for a jump whose end has been written, unless the music is paused and nobody hears it start over.
        if (written == null) return !isPlaying && added.any { it.isPast() }
        if (written in new) return false
        if (!held) return true
        flush()
        return false
    }

    private fun LoopSeam.isPast(): Boolean {
        val end = (endUs ?: return false) + streamOffsetUs
        return writtenToUs != C.TIME_UNSET && writtenToUs > end && getCurrentPositionUs(false) < end
    }

    /** Whether the player hasn't made the jump at [seam] yet, though it should have. */
    fun isLateFor(seam: LoopSeam) = waiting === seam && isMissing()

    /** Whether the player has jumped at [seam], but the rest of the start of the loop can't be written. */
    fun isStuckAfter(seam: LoopSeam) = waiting == null && crossed === seam && isMissing()

    override fun setClock(clock: Clock) {
        this.clock = clock
        super.setClock(clock)
    }

    /** The player is about to seek to [startUs] for a loop. Call [jumped] once it has. */
    fun jump(startUs: Long) {
        // If none of the start of the loop could be written by now, the sound has run out. An ordinary seek brings it back.
        if (waiting?.startUs == startUs && (head?.position() != 0 || piece?.position() != 0)) jumping = true
    }

    fun jumped() {
        jumping = false
    }

    /** The player is meant to be silent, even if it's in the middle of a jump. */
    fun letGo() {
        if (!held) return
        held = false
        isPlaying = false
        super.pause()
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (waiting != null) {
            // The rest of the song waits. The jump will throw it away.
            writeHead()
            checkForMiss()
            return false
        }
        if (current !== buffer && !begin(buffer, presentationTimeUs)) return true
        if (!writeHead()) {
            checkForMiss()
            return false
        }
        if (currentSeam != null && currentSeam !in seams) dropSeam(buffer)

        val limit = buffer.limit()
        buffer.limit(currentLimit)
        val done = try {
            !buffer.hasRemaining() || super.handleBuffer(buffer, currentUs + shiftUs, encodedAccessUnitCount)
        } finally {
            buffer.limit(limit)
        }
        if (!done) return false
        current = null
        currentSeam?.let {
            buffer.position(limit)
            cross(it, atEndOfSong = false)
        }
        return true
    }

    /** Works out how much of a new [buffer] to write. Returns false if that's nothing. */
    private fun begin(buffer: ByteBuffer, atUs: Long): Boolean {
        val format = config?.format
        current = buffer
        currentLimit = buffer.limit()
        currentUs = atUs
        currentSeam = null
        if (format == null || !format.isPcm()) return true
        val frameSize = Util.getPcmFrameSize(format.pcmEncoding, format.channelCount)
        join?.let {
            val skip = it.skip(buffer, atUs - streamOffsetUs)
            buffer.position(buffer.position() + skip * frameSize)
            currentUs += framesToUs(skip, format)
            if (!it.isDone) {
                current = null
                return false
            }
            join = null
        }
        val frames = buffer.remaining() / frameSize
        for (seam in seams) {
            val cut = usToFrames((seam.endUs ?: continue) + streamOffsetUs - currentUs, format)
            if (cut !in 0..frames || !seam.head.fits(format) || !seam.isWorthMaking()) continue
            currentSeam = seam
            currentLimit = buffer.position() + cut.toInt() * frameSize
        }
        currentFrom = buffer.position()
        noteEnd(buffer, format)
        return true
    }

    private fun noteEnd(buffer: ByteBuffer, format: Format) {
        val frameSize = Util.getPcmFrameSize(format.pcmEncoding, format.channelCount)
        writtenToUs = currentUs + framesToUs((currentLimit - currentFrom) / frameSize, format)
        if (currentLimit - currentFrom >= frameSize) lastFrame = readFrame(buffer, currentLimit - frameSize, format)
    }

    /** The loop changed while [buffer] waited for room, so all of it is to be heard. */
    private fun dropSeam(buffer: ByteBuffer) {
        val old = currentSeam
        currentSeam = seams.find { it.endUs == old?.endUs && it.head === old?.head }
        if (currentSeam != null) return
        currentLimit = buffer.limit()
        config?.let { noteEnd(buffer, it.format) }
    }

    /** Writes the start of the loop behind the sound so far. */
    private fun cross(seam: LoopSeam, atEndOfSong: Boolean) {
        val format = seam.head.format
        waiting = seam
        toldAtMs = C.TIME_UNSET
        stoodAtUs = C.TIME_UNSET
        cutAtEndOfSong = atEndOfSong
        cutAtUs = writtenToUs + shiftUs
        headAtUs = cutAtUs
        seam.next?.takeIf { it != super.getPlaybackParameters() }?.let {
            parametersBefore = super.getPlaybackParameters()
            super.setPlaybackParameters(it)
        }
        val from = seam.from()
        val sound = seam.head.pcm.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        sound.position(from * seam.head.frameSize).limit(seam.to() * seam.head.frameSize)
        head = ByteBuffer.allocateDirect(sound.remaining()).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(sound)
            flip()
            // Silence that a file ends with is dropped, so there the last frame isn't what's heard before this.
            if (!atEndOfSong || (config?.format?.encoderPadding ?: 0) <= 0) smooth(this, format)
            if (hasRemaining()) lastFrame = readFrame(this, limit() - seam.head.frameSize, format)
        }
        writeHead()
    }

    /** Going from one part of a wave straight to another clicks, so the step is spread over a few milliseconds. */
    private fun smooth(sound: ByteBuffer, format: Format) {
        val frameSize = Util.getPcmFrameSize(format.pcmEncoding, format.channelCount)
        if (!sound.hasRemaining() || lastFrame.size != format.channelCount) return
        val first = readFrame(sound, 0, format)
        val frames = minOf(SMOOTH_MS * format.sampleRate / 1000, sound.remaining() / frameSize)
        val sampleSize = frameSize / format.channelCount
        for (frame in 0 until frames) for (channel in 0 until format.channelCount) {
            val at = frame * frameSize + channel * sampleSize
            val step = (lastFrame[channel] - first[channel]) * (1 - frame.toFloat() / frames)
            when (format.pcmEncoding) {
                C.ENCODING_PCM_16BIT -> sound.putShort(at, (sound.getShort(at) + step).toInt().coerceIn(-32768, 32767).toShort())
                C.ENCODING_PCM_FLOAT -> sound.putFloat(at, sound.getFloat(at) + step)
            }
        }
    }

    /** Returns whether all of it has been written. */
    private fun writeHead(): Boolean {
        val sound = head ?: return true
        val format = (waiting ?: crossed)?.head?.format ?: return true
        val frameSize = Util.getPcmFrameSize(format.pcmEncoding, format.channelCount)
        while (sound.hasRemaining()) {
            val next = piece ?: sound.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                .apply { limit(minOf(limit(), position() + PIECE_FRAMES * frameSize)) }
                .also { piece = it }
            if (!super.handleBuffer(next, headAtUs + framesToUs(sound.position() / frameSize, format), 1)) return false
            sound.position(next.limit())
            piece = null
        }
        head = null
        return true
    }

    private fun isMissing(): Boolean {
        if (waiting == null && head == null) return false
        val now = clock.elapsedRealtime()
        val at = super.getCurrentPositionUs(false)
        if (at != stoodAtUs || jumping) {
            stoodAtUs = at
            stoodSinceMs = now
        }
        val hasSound = head != null || super.hasPendingData()
        val isLate = waiting != null && at != AudioSink.CURRENT_POSITION_NOT_SET && at - cutAtUs > LATE_US
        return isLate || now - stoodSinceMs > if (hasSound) STUCK_MS else SILENT_MS
    }

    /** Whatever goes wrong with the sound, the loop has to go on. */
    private fun checkForMiss() {
        val seam = waiting ?: crossed ?: return
        val now = clock.elapsedRealtime()
        if (!isMissing() || toldAtMs != C.TIME_UNSET && now - toldAtMs < STUCK_MS) return
        toldAtMs = now
        val report = "jumped=${waiting == null} left=${head?.remaining()} from=${seam.from()} to=${seam.to()} of ${seam.head.frames} " +
            "headUs=${seam.head.firstUs} writtenToUs=$writtenToUs cutAtUs=$cutAtUs atUs=$stoodAtUs atEndOfSong=$cutAtEndOfSong " +
            "pending=${super.hasPendingData()} speed=${super.getPlaybackParameters().speed} format=${config?.format} head=${seam.head.format}"
        onMissed(seam, report)
    }

    override fun playToEndOfStream() {
        if (waiting != null) {
            writeHead()
            checkForMiss()
            return
        }
        val now = config
        val seam = seams.lastOrNull()?.takeIf {
            writtenToUs != C.TIME_UNSET && now != null && it.head.fits(now.format) && it.isWorthMaking() &&
                (it.endUs == null || it.endUs + streamOffsetUs >= writtenToUs)
        }
        if (seam == null || now == null || join != null || !writeHead()) {
            super.playToEndOfStream()
            return
        }
        // Said again, the format makes the sink drop the silence that some files end with, as it does between songs.
        try {
            super.configure(
                AudioSink.AudioSinkConfig.Builder(now.format.buildUpon().setEncoderDelay(0).build())
                    .setOutputChannelMapping(now.outputChannelMapping)
                    .setTimeline(now.timeline)
                    .setMediaPeriodId(now.mediaPeriodId)
                    .build(),
            )
        } catch (_: AudioSink.ConfigurationException) {
            super.playToEndOfStream()
            return
        }
        super.handleDiscontinuity()
        cross(seam, atEndOfSong = true)
    }

    override fun isEnded(): Boolean {
        if (waiting == null) return super.isEnded()
        return cutAtEndOfSong && super.getCurrentPositionUs(false) >= cutAtUs
    }

    override fun hasPendingData(): Boolean {
        // The player asks this often, even when it has nothing to write. Any error comes back in handleBuffer.
        try {
            writeHead()
        } catch (_: Exception) {
        }
        checkForMiss()
        return super.hasPendingData()
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val position = super.getCurrentPositionUs(sourceEnded)
        return if (position == AudioSink.CURRENT_POSITION_NOT_SET) position else position - shiftUs
    }

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        val same = config?.format?.soundsLike(audioSinkConfig.format) == true
        config = audioSinkConfig
        // After a jump the decoder says again what the sound is like, which would only interrupt it.
        if (join == null || !same) super.configure(audioSinkConfig)
    }

    override fun handleDiscontinuity() {
        if (join == null && waiting == null) super.handleDiscontinuity()
    }

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        if (jumping && join != null) shiftUs -= outputStreamOffsetUs - streamOffsetUs
        streamOffsetUs = outputStreamOffsetUs
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        parametersBefore = null
        // The start of the loop may have been written at this speed already.
        if (waiting == null || super.getPlaybackParameters() != playbackParameters) super.setPlaybackParameters(playbackParameters)
    }

    override fun getPlaybackParameters(): PlaybackParameters = parametersBefore ?: super.getPlaybackParameters()

    override fun play() {
        isPlaying = true
        stoodSinceMs = clock.elapsedRealtime()
        if (held) held = false else super.play()
    }

    override fun pause() {
        // At the end of the song the player stops by itself, before it's told to go back.
        if (jumping || waiting != null && isEnded()) {
            held = true
        } else {
            isPlaying = false
            super.pause()
        }
    }

    override fun flush() {
        val seam = waiting
        when {
            !jumping -> {
                letGo()
                super.flush()
                parametersBefore?.let { super.setPlaybackParameters(it) }
                forget()
            }
            seam != null -> {
                shiftUs = cutAtUs - seam.head.firstUs - framesToUs(seam.from(), seam.head.format) - streamOffsetUs
                join = Join(seam.head, seam.to())
                crossed = seam
                waiting = null
                current = null
                parametersBefore = null
            }
        }
    }

    override fun reset() {
        held = false
        super.reset()
        forget()
        config = null
    }

    private fun forget() {
        waiting = null
        head = null
        piece = null
        crossed = null
        join = null
        current = null
        currentSeam = null
        parametersBefore = null
        jumping = false
        shiftUs = 0
        writtenToUs = C.TIME_UNSET
        lastFrame = FloatArray(0)
    }

    /** The first frame of the head to play. Some files start with silence that isn't part of the song. */
    private fun LoopSeam.from(): Int {
        val padding = if (head.firstUs == 0L) head.format.encoderDelay.coerceAtLeast(0) else 0
        return usToFrames(startUs - head.firstUs, head.format).toInt().coerceAtLeast(padding).coerceAtMost(head.frames)
    }

    private fun LoopSeam.to(): Int {
        val until = untilUs?.let { usToFrames(it - head.firstUs, head.format) } ?: Long.MAX_VALUE
        return until.coerceIn(from().toLong(), head.frames.toLong()).toInt()
    }

    /** With next to nothing to play behind the end, the sound would stop there, and an ordinary seek does better. */
    private fun LoopSeam.isWorthMaking(): Boolean {
        val wanted = untilUs?.let { it - startUs }?.coerceAtMost(SHORTEST_US) ?: SHORTEST_US
        // A frame may be lost to rounding.
        return framesToUs(to() - from() + 1, head.format) >= wanted
    }

    /**
     * Skips what the player decodes after a jump until frame [end] of [head], as that much has been written. Seeking in
     * some MP3 files is only roughly right, so where the two overlap, the sound itself says how they line up.
     */
    private class Join(private val head: LoopHead, private val end: Int) {
        private var nextFrame = UNKNOWN
        private var seen = 0
        private var isAligned = false
        val isDone get() = nextFrame != UNKNOWN && nextFrame >= end

        /** Returns how many frames of [buffer], which starts [atUs] in the song, to skip. */
        fun skip(buffer: ByteBuffer, atUs: Long): Int {
            val frames = buffer.remaining() / head.frameSize
            if (nextFrame == UNKNOWN) nextFrame = usToFrames(atUs - head.firstUs, head.format).toInt()
            // Decoders need a moment after a seek before they give the same sound as before.
            if (!isAligned && seen >= WARM_UP_FRAMES && frames >= COMPARED_FRAMES) {
                isAligned = true
                nextFrame = find(buffer, nextFrame)
            }
            val skipped = (end - nextFrame).coerceIn(0, frames)
            seen += frames
            nextFrame += frames
            // The rest of this buffer comes after the end, and is where to join on.
            return skipped
        }

        /** Where in the head the start of [buffer] is, given that it should be at [expected]. */
        private fun find(buffer: ByteBuffer, expected: Int): Int {
            if (head.format.pcmEncoding != C.ENCODING_PCM_16BIT && head.format.pcmEncoding != C.ENCODING_PCM_FLOAT) return expected
            val heard = FloatArray(COMPARED_FRAMES) { sample(buffer, buffer.position() + it * head.frameSize, head.format) }
            val loudness = heard.sumOf { abs(it).toDouble() }
            fun difference(at: Int, limit: Double): Double {
                var sum = 0.0
                for (i in 0 until COMPARED_FRAMES) {
                    sum += abs(heard[i] - sample(head.pcm, (at + i) * head.frameSize, head.format))
                    if (sum > limit) break
                }
                return sum
            }
            val last = head.frames - COMPARED_FRAMES
            // Good enough to start with. Only a clearly better match is worth moving for.
            var best = expected
            var least = if (expected in 0..last) difference(expected, Double.MAX_VALUE) else Double.MAX_VALUE
            if (least <= loudness * SAME) return expected
            least = minOf(least, loudness) * CLEARLY_BETTER
            for (at in 0..last) {
                val difference = difference(at, least)
                if (difference < least) {
                    least = difference
                    best = at
                }
            }
            return best
        }
    }

    private companion object {
        const val SMOOTH_MS = 3
        const val PIECE_FRAMES = 1_024
        const val SHORTEST_US = 300_000L

        /** How far into the start of the loop the jump may be made. */
        const val LATE_US = 500_000L

        /** How long the sound may stand still, with something left to play and without. */
        const val STUCK_MS = 1_000L
        const val SILENT_MS = 100L
        const val UNKNOWN = Int.MIN_VALUE
        const val WARM_UP_FRAMES = 4_096
        const val COMPARED_FRAMES = 512
        const val SAME = 0.02
        const val CLEARLY_BETTER = 0.25

        fun Format.isPcm() = Util.isEncodingLinearPcm(pcmEncoding)
        fun framesToUs(frames: Int, format: Format): Long = (frames * 1_000_000.0 / format.sampleRate).roundToLong()
        fun usToFrames(us: Long, format: Format): Long = (us * format.sampleRate / 1_000_000.0).roundToLong()

        fun sample(buffer: ByteBuffer, at: Int, format: Format): Float = when (format.pcmEncoding) {
            C.ENCODING_PCM_16BIT -> buffer.getShort(at).toFloat()
            C.ENCODING_PCM_FLOAT -> buffer.getFloat(at)
            else -> 0f
        }

        fun readFrame(buffer: ByteBuffer, at: Int, format: Format): FloatArray {
            val sampleSize = Util.getPcmFrameSize(format.pcmEncoding, 1)
            return FloatArray(format.channelCount) { sample(buffer, at + it * sampleSize, format) }
        }
    }
}
