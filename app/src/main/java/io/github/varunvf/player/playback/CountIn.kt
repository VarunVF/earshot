package io.github.varunvf.player.playback

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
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

/** How brightly to show a beat. */
object Beats {
    /** Every flash stays at its brightest for a moment, so that it's seen however the screen's frames fall. */
    private const val FULL_MS = 50f
    private const val GONE_MS = 300f
    private const val MOST_OF_A_BEAT = 0.7f

    /** From 1 on the beat to 0, at [positionMs] with the song at [speed] percent. [beats] are in order. */
    fun strength(beats: List<Long>, positionMs: Long, speed: Int): Float {
        val at = beats.binarySearch(positionMs).let { if (it >= 0) it else -it - 2 }
        val beat = beats.getOrNull(at) ?: return 0f
        val gap = beats.getOrNull(at + 1)?.minus(beat) ?: Long.MAX_VALUE
        return strength((positionMs - beat) * 100f / speed, gap * 100f / speed)
    }

    /** [sinceMs] is how long ago the beat was. Beats [gapMs] apart fade sooner when they come fast. */
    fun strength(sinceMs: Float, gapMs: Float): Float {
        val goneMs = minOf(GONE_MS, gapMs * MOST_OF_A_BEAT)
        return ((goneMs - sinceMs) / (goneMs - FULL_MS)).coerceIn(0f, 1f)
    }

    /** [through] is how much of the beat has gone, from 0 to 1. */
    fun fade(through: Float): Float = (1 - through).coerceIn(0f, 1f).let { it * it }
}

/**
 * Keeps an even count of where a playing song is. Players report their position in uneven steps, sometimes
 * slipping back a little, which would make anything timed by it stutter.
 */
class SongClock {
    private var positionMs = 0.0
    private var readAtMs = -1L
    private var lastReportMs = -1L

    /** Where the song is at [nowMs], when the player says [reportedMs] and plays at [speed] percent. */
    fun read(reportedMs: Long, nowMs: Long, speed: Int): Long {
        val passed = nowMs - readAtMs
        val expected = positionMs + passed * speed / 100.0
        val off = reportedMs - expected
        positionMs = when {
            readAtMs < 0 -> reportedMs.toDouble()
            // An old report, which says nothing about now.
            reportedMs == lastReportMs -> expected
            // The song has jumped, such as back to the start of the loop.
            abs(off) > JUMP_MS -> reportedMs.toDouble()
            // Otherwise drifts towards what the player says, too slowly to see.
            else -> expected + off * (passed / SETTLE_MS).coerceIn(0.0, 1.0)
        }
        readAtMs = nowMs
        lastReportMs = reportedMs
        return positionMs.toLong()
    }

    private companion object {
        const val JUMP_MS = 100
        const val SETTLE_MS = 500.0
    }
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
        return Tapped((60_000 / beat).roundToInt().coerceIn(30, 300), (atMs - lastBeat).roundToLong())
    }
}

/** [sinceBeatMs] is how long before the last tap its beat really fell, or less than 0 if it's still to come. */
data class Tapped(val bpm: Int, val sinceBeatMs: Long)
