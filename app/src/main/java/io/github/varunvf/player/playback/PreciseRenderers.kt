package io.github.varunvf.player.playback

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/**
 * To save power, the player sleeps for as long as it has sound ready, often for a few tenths of a second. Its
 * position stands still meanwhile, and the end of a loop goes by unnoticed. While [isPrecise], it wakes up often
 * enough to keep time. That's asked from the player's own thread.
 */
@OptIn(UnstableApi::class)
open class PreciseRenderers(context: Context, private val isPrecise: () -> Boolean) : DefaultRenderersFactory(context) {
    /** Where the sound goes, once the player has been built. */
    var loopSink: LoopSink? = null
        private set

    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        val loopSink = LoopSink(audioSink)
        this.loopSink = loopSink
        out += object : MediaCodecAudioRenderer(
            context, codecAdapterFactory, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, loopSink,
        ) {
            override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long, isOnBufferAvailableListenerRegistered: Boolean): Long {
                val usual = super.getDurationToProgressUs(positionUs, elapsedRealtimeUs, isOnBufferAvailableListenerRegistered)
                return if (isPrecise()) usual.coerceAtMost(PRECISE_US) else usual
            }
        }
    }

    private companion object {
        const val PRECISE_US = 10_000L
    }
}
