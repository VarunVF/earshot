package io.github.varunvf.player.playback

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A steady A to tune an instrument to. It plays alongside the song. */
class ReferenceTone {
    private var track: AudioTrack? = null
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    fun start(hz: Int) {
        stop()
        val sound = render(hz)
        track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(sound.size * 2)
                .build()
                .apply {
                    write(sound, 0, sound.size)
                    setLoopPoints(0, sound.size, -1)
                    play()
                }
        }.getOrNull()
        _playing.value = track != null
    }

    fun stop() {
        track?.release()
        track = null
        _playing.value = false
    }

    companion object {
        const val SAMPLE_RATE = 44_100

        /** One second, which holds a whole number of waves, so it repeats without a click. */
        fun render(hz: Int): ShortArray = ShortArray(SAMPLE_RATE) { i ->
            (sin(2 * PI * hz * i / SAMPLE_RATE) * 0.3 * Short.MAX_VALUE).roundToInt().toShort()
        }
    }
}
