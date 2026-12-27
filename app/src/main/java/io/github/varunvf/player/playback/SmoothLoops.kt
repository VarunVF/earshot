package io.github.varunvf.player.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import io.github.varunvf.player.EarshotApp
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Has the sound for the jumps in a loop ready before they come, so that [sink] can play straight through them. Until
 * it's ready, and if it can't be had, a jump is an ordinary seek with a short pause. Use it on the main thread.
 */
@OptIn(UnstableApi::class)
class SmoothLoops(
    private val player: ExoPlayer,
    private val sink: LoopSink,
    private val scope: CoroutineScope,
    /** Decodes the sound around a place in a song. Null if that doesn't work. */
    private val record: suspend (item: MediaItem, startMs: Long) -> LoopHead?,
) {
    /** From [endMs], or the end of the song if that's null, to [startMs], which plays on until [untilMs]. */
    data class Jump(val endMs: Long?, val startMs: Long, val untilMs: Long?, val next: PlaybackParameters? = null)

    /** Makes a jump that the player didn't make by itself, for whatever reason. */
    var onMissed: (Jump) -> Unit = {}

    private var item: MediaItem? = null
    private var jumps = emptyList<Jump>()
    private val heads = HashMap<Long, LoopHead?>()
    private var recording: Job? = null
    private var wanted = emptySet<Long>()

    /** Set once a jump has been missed. The rest of them are ordinary seeks then. */
    private var hasFailed = false

    /** Whether the music was paused when the sink last reported a miss. */
    private var wasPaused = false

    /** Goes up with each jump. */
    private var made = 0

    init {
        sink.onMissed = { seam, report -> scope.launch { checkMissed(seam, report) } }
    }

    fun set(jumps: List<Jump>) {
        val current = player.currentMediaItem
        if (current?.mediaId != item?.mediaId || jumps.isEmpty()) hasFailed = false
        val new = if (hasFailed) emptyList() else jumps
        if (current?.mediaId != item?.mediaId || new.isEmpty()) {
            heads.clear()
            recording?.cancel()
        }
        item = current
        if (new != this.jumps) {
            this.jumps = new
            heads.keys.retainAll(new.map { it.startMs }.toSet())
        }
        send()
        val missing = new.map { it.startMs }.toSet() - heads.keys
        if (missing == wanted && recording?.isActive == true) return
        recording?.cancel()
        wanted = missing
        if (current == null || missing.isEmpty()) return
        recording = scope.launch {
            // The user may still be moving the start.
            delay(SETTLE_MS)
            for (start in missing) {
                heads[start] = record(current, start)
                send()
            }
        }
    }

    private fun send() {
        val seams = jumps.mapNotNull { jump ->
            heads[jump.startMs]?.let { LoopSeam(jump.endMs?.times(1000), jump.startMs * 1000, jump.untilMs?.times(1000), it, jump.next) }
        }
        val item = item
        onPlayerThread {
            if (sink.setSeams(seams)) scope.launch {
                if (player.currentMediaItem?.mediaId != item?.mediaId) return@launch
                // Seeking to where the player is already does nothing, so this goes a little to the side.
                player.seekTo((player.currentPosition + if (player.isPlaying) -STEP_BACK_MS else 1).coerceAtLeast(0))
            }
        }
    }

    /** Seeks to the start of a loop, without a pause if the sound for it has been written. */
    fun jumpTo(positionMs: Long) {
        made++
        if (hasFailed) {
            player.seekTo(positionMs)
            return
        }
        onPlayerThread { sink.jump(positionMs * 1000) }
        player.seekTo(positionMs)
        onPlayerThread { sink.jumped() }
    }

    /** The jump may be on its way after all, so this only acts if it hasn't been made by the time the player looks. */
    private fun checkMissed(seam: LoopSeam, report: String) {
        val isPaused = !player.playWhenReady || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
        // Music that was paused gets a moment to start.
        val waits = isPaused || wasPaused
        wasPaused = isPaused
        if (waits) return
        val before = made
        val jump = jumps.find { it.endMs?.times(1000) == seam.endUs && it.startMs * 1000 == seam.startUs }
        onPlayerThread {
            val isLate = jump != null && sink.isLateFor(seam)
            if (isLate || sink.isStuckAfter(seam)) scope.launch {
                if (made != before) return@launch
                Log.w("SmoothLoops", "Going back to ordinary seeks: $report")
                hasFailed = true
                // The player thinks it's at the start by then, and seeking to where it is already does nothing.
                if (isLate) onMissed(jump) else player.seekTo(seam.startUs / 1000 + 1)
                jumps = emptyList()
                send()
            }
        }
    }

    /** The music has to stop now. */
    fun letGo() = onPlayerThread { sink.letGo() }

    /** In turn with everything else the player is asked to do. */
    private fun onPlayerThread(action: () -> Unit) {
        player.createMessage { _, _ -> action() }.setLooper(player.playbackLooper).send()
    }

    private companion object {
        const val SETTLE_MS = 150L
        const val STEP_BACK_MS = 20
    }
}

/** Decodes a piece of a song with a player of its own, so that it comes out just as it does when the song plays. */
@OptIn(UnstableApi::class)
class HeadRecorder(private val context: Context) {
    suspend fun record(item: MediaItem, startMs: Long): LoopHead? {
        val sounds = (context.applicationContext as? EarshotApp)?.scoreSounds
        try {
            // A score's sound can take longer to make than a song takes to open.
            item.localConfiguration?.uri?.let { sounds?.find(it) }
        } catch (_: IOException) {
            return null
        }
        val result = CompletableDeferred<LoopHead?>()
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? =
                super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams)
                    ?.let { RecordingSink(it, (startMs + LENGTH_MS) * 1000, result::complete) }
        }
        val player = ExoPlayer.Builder(context, renderers).apply {
            sounds?.let { setMediaSourceFactory(it.sources(context)) }
        }.build()
        try {
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    result.complete(null)
                }
            })
            // Starting early gives the decoder time to settle.
            player.setMediaItem(item, (startMs - EARLY_MS).coerceAtLeast(0))
            player.prepare()
            player.play()
            return withContext(Dispatchers.Default) { withTimeoutOrNull(TIMEOUT_MS) { result.await() } }
        } finally {
            player.release()
        }
    }

    /** Keeps the sound up to [untilUs] instead of playing it. */
    private class RecordingSink(sink: AudioSink, private val untilUs: Long, private val onDone: (LoopHead?) -> Unit) : ForwardingAudioSink(sink) {
        private val sound = ByteArrayOutputStream()
        private var format: Format? = null
        private var offsetUs = 0L
        private var firstUs = C.TIME_UNSET
        private var isDone = false

        override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
            // Half of it in one format and half in another is no use.
            if (firstUs != C.TIME_UNSET && audioSinkConfig.format != format) finish(null)
            format = audioSinkConfig.format
        }

        override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
            offsetUs = outputStreamOffsetUs
        }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            if (isDone) return false
            if (firstUs == C.TIME_UNSET) firstUs = presentationTimeUs - offsetUs
            if (presentationTimeUs - offsetUs >= untilUs) {
                finish()
                return false
            }
            sound.write(ByteArray(buffer.remaining()).also { buffer.get(it) })
            return true
        }

        override fun playToEndOfStream() = finish()

        private fun finish() {
            val format = format
            val isPcm = format != null && format.pcmEncoding != Format.NO_VALUE && format.channelCount > 0
            finish(if (isPcm && sound.size() > 0) LoopHead(format!!, firstUs, ByteBuffer.wrap(sound.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)) else null)
        }

        private fun finish(head: LoopHead?) {
            if (isDone) return
            isDone = true
            onDone(head)
        }

        override fun play() = Unit
        override fun pause() = Unit
        override fun flush() = Unit
        override fun handleDiscontinuity() = Unit
        override fun isEnded() = isDone
        override fun hasPendingData() = false
        override fun getCurrentPositionUs(sourceEnded: Boolean) = AudioSink.CURRENT_POSITION_NOT_SET
    }

    private companion object {
        const val LENGTH_MS = 1_500L
        const val EARLY_MS = 100L
        const val TIMEOUT_MS = 10_000L
    }
}
