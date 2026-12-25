package io.github.varunvf.player.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.Process
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How a beat sounds. The letter is how it's saved. */
enum class Stress(val letter: Char) {
    Normal('n'), Loud('l'), Silent('s');

    /** What tapping the beat changes it to. */
    val next: Stress get() = entries[(ordinal + 1) % entries.size]
}

/** How the metronome is set. Each beat of the bar has its own [bar] entry, and [clicks] is how many clicks a beat has. */
data class MetronomeSettings(val bpm: Int = 100, val bar: List<Stress> = barOf(4), val clicks: Int = 1) {
    /** Beats that are added are normal, and the others keep how they sound. */
    fun withBeats(beats: Int): MetronomeSettings =
        beats.coerceIn(BEATS).let { count -> copy(bar = List(count) { bar.getOrElse(it) { Stress.Normal } }) }

    companion object {
        val TEMPOS = PracticeController.TEMPOS
        val BEATS = 1..12
        val CLICKS = 1..4

        fun barOf(beats: Int): List<Stress> = List(beats) { if (it == 0) Stress.Loud else Stress.Normal }

        /** Reads what was saved, falling back to the usual for anything that's missing or makes no sense. */
        fun read(bpm: Int?, bar: String?, clicks: Int?): MetronomeSettings {
            val usual = MetronomeSettings()
            val beats = bar.orEmpty().mapNotNull { letter -> Stress.entries.firstOrNull { it.letter == letter } }
            return MetronomeSettings(
                bpm?.coerceIn(TEMPOS) ?: usual.bpm,
                beats.takeIf { it.size in BEATS } ?: usual.bar,
                clicks?.takeIf { it in CLICKS } ?: usual.clicks,
            )
        }
    }
}

/** A beat of the bar, counted from 0, and the sample that it starts at. */
data class BeatAt(val frame: Long, val beat: Int, val bpm: Int)

/**
 * Makes a metronome's sound, a piece at a time. Beats are counted in samples rather than by a clock, so they stay even
 * however long it runs. The tempo can change in the middle of a beat, and the rest of that beat takes the new one.
 */
class ClickMaker(private val sampleRate: Int = CountIn.SAMPLE_RATE) {
    private val loud = click(1760.0, 0.9)
    private val normal = click(1175.0, 0.65)
    private val between = click(880.0, 0.3)

    private var frame = 0L
    private var beat = 0

    /** How much of the beat has gone, from 0 to 1. */
    private var through = 0.0
    private var clicks = 1
    private var nextClick = 0

    private var sound: ShortArray? = null
    private var soundAt = 0

    /** Fills [out] with what comes next, and says which beats start in it. */
    fun fill(out: ShortArray, settings: MetronomeSettings): List<BeatAt> {
        val started = mutableListOf<BeatAt>()
        val step = settings.bpm / (60.0 * sampleRate)
        if (clicks != settings.clicks) {
            clicks = settings.clicks
            nextClick = ceil(through * clicks).toInt()
        }
        for (i in out.indices) {
            if (through >= 1) {
                through -= 1
                nextClick = 0
                beat++
            }
            if (nextClick < clicks && through * clicks >= nextClick) {
                // The bar may have become shorter.
                if (beat >= settings.bar.size) beat = 0
                val stress = settings.bar[beat]
                if (nextClick == 0) started += BeatAt(frame, beat, settings.bpm)
                // A silent beat is silent all the way through.
                val next = when {
                    stress == Stress.Silent -> null
                    nextClick > 0 -> between
                    stress == Stress.Loud -> loud
                    else -> normal
                }
                if (next != null) {
                    sound = next
                    soundAt = 0
                }
                nextClick++
            }
            out[i] = sound?.getOrNull(soundAt++) ?: 0
            through += step
            frame++
        }
        return started
    }

    private fun click(pitch: Double, volume: Double) = ShortArray(CLICK_MS * sampleRate / 1000) { i ->
        val t = i.toDouble() / sampleRate
        (sin(2 * PI * pitch * t) * exp(-t * 90) * volume * Short.MAX_VALUE).toInt().toShort()
    }

    private companion object {
        /** Shorter than the gap between clicks at the fastest tempo, so that none is cut off. */
        const val CLICK_MS = 45
    }
}

/** Where the metronome's sound goes. */
interface Speaker {
    /** Waits until there's room for [sound]. Returns false once it can't play any more. */
    fun write(sound: ShortArray): Boolean

    /** How many samples have been heard so far. */
    fun heard(): Long

    /** Goes quiet at once, and makes a [write] that's waiting give up. */
    fun silence()

    fun release()
}

/** A beat that can be heard now, and how long ago it started. */
data class Sounding(val beat: Int, val sinceMs: Float, val beatMs: Float)

/** A metronome that works without a song. Use it on the main thread. */
class Metronome(context: Context, private val open: () -> Speaker = ::PhoneSpeaker) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var run: Run? = null

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /** Changes are heard at once. */
    @Volatile
    var settings = MetronomeSettings()

    // Music stops for the metronome, in Earshot or another app. The metronome stops for a call, or if music starts again.
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(ATTRIBUTES)
        .setOnAudioFocusChangeListener({ if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop() }, main)
        .build()

    /** Returns false if the phone won't play it, such as during a call. */
    fun start(): Boolean {
        if (run != null) return true
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        val speaker = runCatching(open).getOrNull()
        if (speaker == null) {
            audio.abandonAudioFocusRequest(focus)
            return false
        }
        run = Run(speaker)
        _running.value = true
        return true
    }

    fun stop() {
        val old = run ?: return
        run = null
        old.end()
        audio.abandonAudioFocusRequest(focus)
        _running.value = false
    }

    /** The beat that's being heard, or null before the first. */
    fun sounding(): Sounding? = run?.sounding()

    private inner class Run(private val speaker: Speaker) {
        @Volatile
        private var ended = false
        private val beats = ArrayDeque<BeatAt>()

        init {
            thread(name = "Metronome") {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                val maker = ClickMaker()
                val piece = ShortArray(PIECE)
                // Some phones swallow the start of a sound while their speaker wakes up.
                var playing = speaker.write(ShortArray(LEAD_IN))
                while (playing && !ended) {
                    val started = maker.fill(piece, settings)
                    synchronized(beats) {
                        beats += started
                        while (beats.size > BEATS_KEPT) beats.removeFirst()
                    }
                    playing = speaker.write(piece)
                }
                // If the phone stopped it, rather than the user.
                main.post { if (run === this) stop() }
                speaker.release()
            }
        }

        fun end() {
            ended = true
            speaker.silence()
        }

        fun sounding(): Sounding? {
            val now = speaker.heard() - LEAD_IN
            val last = synchronized(beats) { beats.lastOrNull { it.frame <= now } } ?: return null
            return Sounding(last.beat, (now - last.frame) * 1000f / CountIn.SAMPLE_RATE, 60_000f / last.bpm)
        }
    }

    companion object {
        /** About 6 ms, so that a change of tempo is heard straight away. */
        private const val PIECE = 256
        private const val LEAD_IN = CountIn.SAMPLE_RATE / 10

        /** More than are ever waiting to be heard. */
        private const val BEATS_KEPT = 32

        internal val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}

private class PhoneSpeaker : Speaker {
    private val track: AudioTrack
    private val stamp = AudioTimestamp()
    private var stampedAt = 0L
    private var stamped = false

    /** Keeps the main thread from asking a track that the metronome's own thread has let go of. */
    private var released = false

    init {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(CountIn.SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val least = AudioTrack.getMinBufferSize(CountIn.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(Metronome.ATTRIBUTES)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            // Room to spare, because running out would make a beat late.
            .setBufferSizeInBytes(least * 2)
            .build()
        track.play()
    }

    override fun write(sound: ShortArray): Boolean = track.write(sound, 0, sound.size) == sound.size

    @Synchronized
    override fun heard(): Long {
        if (released) return 0
        val now = System.nanoTime()
        // Android asks for this not to be read too often. In between, the sound moves on at a steady rate.
        if (now - stampedAt > if (stamped) STAMP_NS else 0) {
            stamped = track.getTimestamp(stamp)
            stampedAt = now
        }
        if (!stamped) return track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        return stamp.framePosition + (now - stamp.nanoTime) * CountIn.SAMPLE_RATE / 1_000_000_000
    }

    @Synchronized
    override fun silence() {
        if (released) return
        track.pause()
        track.flush()
    }

    @Synchronized
    override fun release() {
        released = true
        track.release()
    }

    private companion object {
        const val STAMP_NS = 500_000_000L
    }
}
