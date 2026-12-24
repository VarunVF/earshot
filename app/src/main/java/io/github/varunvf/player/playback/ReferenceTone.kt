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

/** A steady note to tune an instrument to. It plays alongside the song. */
class ReferenceTone {
    private var track: AudioTrack? = null
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    fun start(hz: Int) = start(hz.toDouble())

    fun start(hz: Double) {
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

        /** About a second, cut to hold a whole number of waves, so it repeats without a click. */
        fun render(hz: Double): ShortArray {
            val waves = hz.roundToInt()
            // A phone's speaker can't play a bass string's lowest part, but the ear fills it in from the ones above.
            val parts = if (hz < LOW_NOTE_HZ) LOW_PARTS else listOf(1.0)
            val length = (waves * SAMPLE_RATE / hz).roundToInt()
            return ShortArray(length) { i ->
                val at = 2 * PI * waves * i / length
                val wave = parts.withIndex().sumOf { (n, loud) -> loud * sin(at * (n + 1)) } / parts.sum()
                (wave * 0.3 * Short.MAX_VALUE).roundToInt().toShort()
            }
        }

        private const val LOW_NOTE_HZ = 300.0
        private val LOW_PARTS = listOf(1.0, 0.8, 0.6, 0.4, 0.3, 0.2)
    }
}
