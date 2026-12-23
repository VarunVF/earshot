package io.github.varunvf.player.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.test.utils.CapturingAudioSink
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.media3.test.utils.robolectric.RobolectricUtil.runMainLooperUntil
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class PreciseRenderersTest {
    @get:Rule
    val decoders = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** Plays out loud in real time and holds [BUFFER_US] of sound, as a phone does. The usual one for tests does neither. */
    private class PhoneSink(sink: AudioSink, private val clock: Clock) : ForwardingAudioSink(sink) {
        private var startUs = C.TIME_UNSET
        private var playedAtMs = C.TIME_UNSET
        private var listener: AudioSink.Listener? = null

        private fun positionUs() = startUs + if (playedAtMs == C.TIME_UNSET) 0 else (clock.elapsedRealtime() - playedAtMs) * 1_000

        override fun setListener(listener: AudioSink.Listener) {
            super.setListener(listener)
            this.listener = listener
        }

        override fun play() {
            super.play()
            playedAtMs = clock.elapsedRealtime()
            listener?.onPositionAdvancing(playedAtMs)
        }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            if (startUs == C.TIME_UNSET) startUs = presentationTimeUs
            if (presentationTimeUs > positionUs() + BUFFER_US) return false
            buffer.position(buffer.limit())
            return true
        }

        override fun getCurrentPositionUs(sourceEnded: Boolean) = if (startUs == C.TIME_UNSET) AudioSink.CURRENT_POSITION_NOT_SET else positionUs()
        override fun getAudioTrackBufferSizeUs() = BUFFER_US
        override fun hasPendingData() = startUs != C.TIME_UNSET
    }

    /** When the player notices each of [positions], by its own clock. */
    private fun noticed(positions: List<Long>, precise: Boolean): List<Long> {
        val clock = FakeClock(/* isAutoAdvancing = */ true)
        val renderers = object : PreciseRenderers(context, { precise }) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
                PhoneSink(CapturingAudioSink.create(), clock)
        }
        val player = ExoPlayer.Builder(context, renderers).setClock(clock).build()
        val times = CopyOnWriteArrayList<Long>()
        try {
            player.setMediaItem(MediaItem.fromUri(silence()))
            for (at in positions) {
                player.createMessage { _, _ -> times += clock.elapsedRealtime() }.setLooper(player.playbackLooper).setPosition(at).send()
            }
            player.prepare()
            player.play()
            runMainLooperUntil { player.playerError?.let { throw it }; times.size == positions.size }
            return times
        } finally {
            player.release()
        }
    }

    private fun silence(seconds: Int = 10, rate: Int = 8_000): Uri {
        val size = seconds * rate * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(size)
        val bytes = ByteArrayOutputStream().apply { write(header.array()); write(ByteArray(size)) }.toByteArray()
        return Uri.fromFile(File(context.cacheDir, "silence.wav").apply { writeBytes(bytes) })
    }

    @Test
    fun noticesTheEndOfALoopOnTime() {
        val everyTenth = (2_000L..4_000L step 100).toList()
        fun gaps(precise: Boolean) = noticed(everyTenth, precise).zipWithNext { a, b -> b - a }
        for (gap in gaps(precise = true)) assertEquals(100.0, gap.toDouble(), 15.0)
        // Otherwise it sleeps through some of them, or this test would show nothing.
        assertTrue(gaps(precise = false).any { it > 150 })
    }

    private companion object {
        const val BUFFER_US = 600_000L
    }
}
