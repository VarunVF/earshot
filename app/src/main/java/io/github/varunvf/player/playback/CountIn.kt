package io.github.varunvf.player.playback

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToLong
import kotlin.math.sin

/** Plays the clicks before a loop starts. */
interface Clicker {
    fun play(beats: Int, beatMs: Long)
    fun stop()
}

class AudioClicker : Clicker {
    private var track: AudioTrack? = null

    override fun play(beats: Int, beatMs: Long) {
        stop()
        // If the phone can't play the clicks, the pause before the music still counts the beats.
        runCatching {
            val sound = CountIn.render(beats, beatMs)
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(CountIn.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(sound.size * 2)
                .build()
                .apply {
                    write(sound, 0, sound.size)
                    play()
                }
        }
    }

    override fun stop() {
        track?.release()
        track = null
    }
}

object CountIn {
    const val SAMPLE_RATE = 44_100
    private const val CLICK_MS = 40

    /** How long a beat lasts when the song's [bpm] is played at [speed] percent. */
    fun beatMs(bpm: Int, speed: Int): Long = 60_000L * 100 / (bpm.coerceAtLeast(1) * speed.coerceAtLeast(1))

    /** One click a beat, the first one higher. */
    fun render(beats: Int, beatMs: Long): ShortArray {
        val beatSamples = (beatMs * SAMPLE_RATE / 1000).toInt()
        val sound = ShortArray(beatSamples * beats)
        val clickSamples = minOf(CLICK_MS * SAMPLE_RATE / 1000, beatSamples)
        for (beat in 0 until beats) {
            val pitch = if (beat == 0) 1760.0 else 1175.0
            for (i in 0 until clickSamples) {
                val t = i.toDouble() / SAMPLE_RATE
                sound[beat * beatSamples + i] = (sin(2 * PI * pitch * t) * exp(-t * 90) * 0.6 * Short.MAX_VALUE).toInt().toShort()
            }
        }
        return sound
    }
}

/** Beats counted before the music starts. [startedAtMs] is on the clock that counts from when the phone started. */
data class CountInBeats(val startedAtMs: Long, val beats: Int, val beatMs: Long)

/** Where the music is in its beats. */
object Beats {
    /**
     * How strongly to show the beat at [positionMs]: 1 as it lands, fading to 0 before the next.
     * [beats] are in order.
     */
    fun pulse(beats: List<Long>, positionMs: Long): Float {
        val at = beats.binarySearch(positionMs).let { if (it >= 0) it else -it - 2 }
        val beat = beats.getOrNull(at) ?: return 0f
        val gap = (beats.getOrNull(at + 1) ?: return 0f) - beat
        return fade((positionMs - beat) / gap.toFloat())
    }

    /** [through] is how much of the beat has gone, from 0 to 1. */
    fun fade(through: Float): Float = (1 - through).coerceIn(0f, 1f).let { it * it }
}

/** Works out a tempo from taps. */
class TapTempo {
    private val taps = ArrayDeque<Long>()

    /** Returns the tempo, from the second tap on. A long gap starts over. */
    fun tap(atMs: Long): Tapped? {
        if (taps.isNotEmpty() && atMs - taps.last() > 2_000) taps.clear()
        taps += atMs
        if (taps.size > 8) taps.removeFirst()
        if (taps.size < 2 || taps.last() == taps.first()) return null
        val beat = (taps.last() - taps.first()) / (taps.size - 1.0)
        // Taps land a little early or late, so the beat goes through the middle of them all.
        val lastBeat = taps.average() + beat * (taps.size - 1) / 2
        return Tapped((60_000 / beat).toInt().coerceIn(30, 300), (atMs - lastBeat).roundToLong())
    }
}

/** [sinceBeatMs] is how long before the last tap its beat really fell, or less than 0 if it's still to come. */
data class Tapped(val bpm: Int, val sinceBeatMs: Long)
