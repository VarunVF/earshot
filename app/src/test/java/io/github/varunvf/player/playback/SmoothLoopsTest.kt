package io.github.varunvf.player.playback

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.test.utils.CapturingAudioSink
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.robolectric.RobolectricUtil.runMainLooperUntil
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.AppDatabase
import io.github.varunvf.player.data.Practice
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** Listens to what comes out of the speaker while a part of a song repeats. */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SmoothLoopsTest {
    @get:Rule
    val decoders = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val scope = MainScope()
    private val clock = FakeClock(/* isAutoAdvancing = */ true)
    private val speaker = Speaker(CapturingAudioSink.create(), clock)
    private val renderers = object : PreciseRenderers(context, { true }) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean) = speaker
    }
    private val player = ExoPlayer.Builder(context, renderers).setClock(clock).build()
    private val practice = PracticeController(db.practiceDao(), scope)
    private val recorded = CopyOnWriteArrayList<Long>()

    @After
    fun close() {
        practice.detach()
        scope.cancel()
        player.release()
        db.close()
    }

    /**
     * Keeps time by the player's clock and holds [BUFFER_MS] of sound, as a phone does. [heard] is the number of each
     * frame that was played, or [SILENCE] where the speaker had nothing to play after it had started.
     */
    private class Speaker(sink: AudioSink, private val clock: Clock) : ForwardingAudioSink(sink) {
        val heard = CopyOnWriteArrayList<Int>()

        /** The speeds that were set, with the number of the last frame written before. */
        val speeds = CopyOnWriteArrayList<Pair<Int, Float>>()
        private val waiting = ArrayDeque<Int>()
        private var startUs = C.TIME_UNSET
        private var played = 0L
        private var silentFor = 0
        private var lastMs = C.TIME_UNSET
        private var isPlaying = false
        private var isEnding = false
        private var lastWritten = -1
        private var parameters = PlaybackParameters.DEFAULT

        /** How many frames it takes from a place that doesn't follow on from the last one, unless it's flushed first. */
        var takesAfterJump = Int.MAX_VALUE
        private var sinceJump: Int? = null

        @Synchronized
        private fun catchUp() {
            val now = clock.elapsedRealtime()
            val passed = if (lastMs == C.TIME_UNSET) 0 else now - lastMs
            lastMs = now
            // The clock runs on as soon as the player waits, but reading the file takes real time. Without this, half a
            // second of sound can be over in 30 ms, before a busy machine has read the next part.
            if (passed > 0) Thread.sleep(passed / FASTEST)
            repeat((passed * RATE / 1000).toInt()) {
                val next = if (isPlaying) waiting.removeFirstOrNull() else null
                if (next != null) played++
                silentFor = if (next == null) silentFor + 1 else 0
                // While a file loads, the clock can leap ahead by minutes, and noting all of that would take too long.
                if (next != null || heard.isNotEmpty() && silentFor <= LONGEST_SILENCE) heard += next ?: SILENCE
            }
        }

        fun lastHeard(): Int {
            catchUp()
            return heard.last()
        }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            catchUp()
            if (startUs == C.TIME_UNSET) startUs = presentationTimeUs
            isEnding = false
            while (buffer.hasRemaining()) {
                if (waiting.size >= BUFFER_MS * RATE / 1000) return false
                val at = buffer.position()
                val frame = buffer.getShort(at).toInt() + (buffer.getShort(at + 2).toInt() shl 14)
                if (played + waiting.size > 0 && abs(frame - lastWritten) > 100) sinceJump = 0
                sinceJump?.let { if (it >= takesAfterJump) return false else sinceJump = it + 1 }
                buffer.position(at + 4)
                lastWritten = frame
                waiting += lastWritten
            }
            return true
        }

        override fun play() {
            catchUp()
            isPlaying = true
        }

        override fun pause() {
            catchUp()
            isPlaying = false
        }

        override fun flush() {
            catchUp()
            waiting.clear()
            sinceJump = null
            startUs = C.TIME_UNSET
            played = 0
        }

        override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
            catchUp()
            return if (startUs == C.TIME_UNSET) AudioSink.CURRENT_POSITION_NOT_SET else startUs + played * 1_000_000 / RATE
        }

        override fun hasPendingData(): Boolean {
            catchUp()
            return waiting.isNotEmpty()
        }

        override fun playToEndOfStream() {
            isEnding = true
        }

        override fun isEnded() = !hasPendingData()
        override fun getAudioTrackBufferSizeUs() = BUFFER_MS * 1000L
        override fun getPlaybackParameters() = parameters
        override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
            parameters = playbackParameters
            speeds += lastWritten to playbackParameters.speed
        }
    }

    /** A song in which every frame says its own number, counting from [first]. */
    private fun song(seconds: Int, name: String = "numbers", first: Int = 0): Uri {
        val frames = seconds * RATE
        val bytes = ByteBuffer.allocate(44 + frames * 4).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + frames * 4).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(2).putInt(RATE).putInt(RATE * 4).putShort(4).putShort(16)
            .put("data".toByteArray()).putInt(frames * 4)
        for (frame in first until first + frames) bytes.putShort((frame and 0x3fff).toShort()).putShort((frame shr 14).toShort())
        return Uri.fromFile(File(context.cacheDir, "$name.wav").apply { writeBytes(bytes.array()) })
    }

    private fun until(condition: () -> Boolean) =
        runMainLooperUntil({ player.playerError?.let { throw it }; condition() }, TIMEOUT_MS, Clock.DEFAULT)

    private fun pause() {
        player.pause()
        until { !player.isPlaying }
        player.createMessage { _, _ -> }.send() // By now the player's own thread has heard of it.
        settle()
    }

    /** Lets the player and the app hear of everything that has happened so far. */
    private fun settle() = repeat(10) {
        Thread.sleep(20)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Loads a song, sets it up with [edit] and waits until the sound at each of [heads] is ready. */
    private fun load(vararg heads: Long, isSmooth: Boolean = true, change: (LoopHead) -> LoopHead? = { it }, edit: (Practice) -> Practice) {
        player.setMediaItem(MediaItem.Builder().setUri(song(6)).setMediaId("1").build())
        player.prepare()
        until { player.duration != C.TIME_UNSET }
        val recorder = HeadRecorder(context)
        val smooth = SmoothLoops(player, renderers.loopSink!!, scope) { item, at -> recorder.record(item, at)?.let(change).also { recorded += at } }
        practice.attach(player, smooth.takeIf { isSmooth })
        practice.start()
        until { practice.state.value != null }
        practice.change(edit)
        practice.goToLoopStart()
        if (!isSmooth) return
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
        until { recorded.containsAll(heads.toList()) }
        repeat(5) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    /** Checks that everything heard is the frames of [parts], round and round, with nothing between. */
    private fun assertHeard(repeats: Int, vararg parts: IntRange) {
        val heard = speaker.heard.dropLast(1)
        // The first time round starts with an ordinary seek, which can only start where the file has a new block.
        val expected = (0..repeats).flatMap { parts.flatMap { it } }.dropWhile { it != heard.first() }
        assertTrue("only heard ${heard.size}", heard.size > parts.sumOf { it.count() } * (repeats - 1))
        var sinceJump = Int.MAX_VALUE
        for (i in 0 until minOf(heard.size, expected.size)) {
            sinceJump = if (i > 0 && expected[i] != expected[i - 1] + 1) 0 else sinceJump.coerceAtMost(1_000_000) + 1
            assertTrue("silence at $i, by frame ${expected[i]}", heard[i] != SILENCE)
            // The step from one part to the next is smoothed over for 3 ms.
            if (sinceJump > 3 * RATE / 1000) assertEquals("at $i", expected[i], heard[i])
        }
    }

    private fun ms(range: IntRange) = range.first * RATE / 1000 until range.last * RATE / 1000

    @Test
    fun repeatsAPartWithoutAGapAndToTheSample() {
        load(1003) { it.copy(loopStartMs = 1003, loopEndMs = 3001) }
        practice.play()
        until { practice.state.value!!.repeatsDone == 4 }
        assertHeard(4, ms(1003..3001))
        assertTrue(player.playWhenReady)
    }

    @Test
    fun anOrdinarySeekLeavesAGap() {
        load(isSmooth = false) { it.copy(loopStartMs = 1003, loopEndMs = 3001) }
        practice.play()
        until { practice.state.value!!.repeatsDone == 2 }
        val after = speaker.heard.drop(ms(1003..3001).count())
        // It plays on past the end, goes quiet, or both. Otherwise the other tests would show nothing.
        assertTrue(after.first() != ms(1003..3001).first)
    }

    @Test
    fun repeatsTheShortestLoop() {
        load(1000) { it.copy(loopStartMs = 1000, loopEndMs = 1500) }
        practice.play()
        until { practice.state.value!!.repeatsDone == 6 }
        assertHeard(6, ms(1000..1500))
    }

    @Test
    fun repeatsSeveralPartsInARow() {
        load(500, 4000) { it.withParts(listOf(500L..1500L, 4000L..4700L)) }
        practice.play()
        until { practice.state.value!!.repeatsDone == 3 }
        assertHeard(3, ms(500..1500), ms(4000..4700))
    }

    @Test
    fun repeatsTheWholeSong() {
        load(0) { it }
        practice.play()
        until { practice.state.value!!.repeatsDone == 2 }
        assertHeard(2, ms(0..6000))
        assertTrue(player.playWhenReady)
    }

    @Test
    fun thePositionIsWhereTheSoundIs() {
        load(1000) { it.copy(loopStartMs = 1000, loopEndMs = 2000) }
        val sounds = CopyOnWriteArrayList<Pair<Long, Long>>()
        // On the player's own thread, as the sound moves on while another thread looks at the position.
        for (at in listOf(1100L, 1500L, 1900L)) {
            player.createMessage { _, _ -> sounds += at to speaker.lastHeard() * 1000L / RATE }
                .setLooper(player.playbackLooper).setPosition(at).setDeleteAfterDelivery(false).send()
        }
        practice.play()
        until { practice.state.value!!.repeatsDone == 3 }
        assertTrue("$sounds", sounds.size >= 9)
        for ((position, sound) in sounds) assertEquals("$sounds", position.toDouble(), sound.toDouble(), 50.0)
    }

    @Test
    fun theTrainerSpeedsUpRightAtTheStartOfTheLoop() {
        load(1000) { it.copy(speed = 50, loopStartMs = 1000, loopEndMs = 2000, trainer = true, trainerTarget = 70, trainerStep = 10, trainerRepeats = 1) }
        practice.play()
        until { practice.state.value!!.repeatsDone == 3 }
        assertHeard(3, ms(1000..2000))
        val lastFrame = ms(1000..2000).last
        assertEquals(listOf(lastFrame to 0.6f, lastFrame to 0.7f), speaker.speeds.filter { it.second > 0.5f && it.second < 1 })
        assertEquals(0.7f, player.playbackParameters.speed)
    }

    /** Another choice of instruments is another file for the same song. */
    @Test
    fun aLoopStartsWithTheSoundThatWasChosen() {
        load(1000) { it.copy(loopStartMs = 1000, loopEndMs = 2000) }
        practice.play()
        until { practice.state.value!!.repeatsDone >= 1 && player.currentPosition > 1300 }
        recorded.clear()
        practice.hear(song(6, "part", first = PART))
        until { recorded.isNotEmpty() }
        val ready = practice.state.value!!.repeatsDone
        until { practice.state.value!!.repeatsDone >= ready + 4 }

        val heard = speaker.heard.dropWhile { it < PART }
        assertTrue("the recording came back", heard.all { it == SILENCE || it >= PART })
        // The last two repeats came after its start was ready.
        val loop = ms(1000..2000)
        val middle = loop.first + loop.count() / 2
        val end = heard.lastIndexOf(PART + middle)
        val last = heard.subList(end - 2 * loop.count(), end).map { it - PART }
        val expected = List(last.size) { loop.first + (middle - loop.first + it) % loop.count() }
        // The step from the end to the start is smoothed over for 3 ms.
        for (i in last.indices) if (expected[i] >= loop.first + 3 * RATE / 1000) assertEquals("at $i", expected[i], last[i])
    }

    @Test
    fun aGapThatTheUserSetStays() {
        load { it.copy(loopStartMs = 1000, loopEndMs = 2000, gapMs = 2000) }
        practice.play()
        until { practice.state.value!!.repeatsDone == 1 }
        assertFalse(player.playWhenReady)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1900))
        assertFalse(player.playWhenReady)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertTrue(player.playWhenReady)
    }

    @Test
    fun changingTheLoopLateDropsTheOldJump() {
        load(1000) { it.copy(loopStartMs = 1000, loopEndMs = 2000) }
        practice.play()
        until { player.currentPosition > 1800 } // The way back has been written by now.
        practice.change { it.copy(loopEndMs = 4000) }
        until { player.currentPosition > 3000 }
        assertEquals(0, practice.state.value!!.repeatsDone)
        val heard = speaker.heard.filter { it != SILENCE }
        assertTrue(heard.zipWithNext().none { (a, b) -> b < a - 200 * RATE / 1000 })
        assertTrue(heard.max() >= 2900 * RATE / 1000)
    }

    @Test
    fun pausingRightAfterTheJumpIsQuiet() {
        load(1000) { it.copy(loopStartMs = 1000, loopEndMs = 2000) }
        practice.play()
        until { practice.state.value!!.repeatsDone == 1 }
        pause()
        val before = speaker.heard.count { it != SILENCE }
        clock.advanceTime(2_000)
        speaker.hasPendingData()
        assertEquals(before, speaker.heard.count { it != SILENCE })

        // It carries on from the same place.
        val last = speaker.heard.last { it != SILENCE }
        player.play()
        until { speaker.heard.count { it != SILENCE } > before + 100 }
        assertTrue(abs(speaker.heard.filter { it != SILENCE }[before] - last) <= 100 * RATE / 1000)
    }

    /** Seeking in some MP3 files ends up a little off, which mustn't be heard where the prepared sound stops. */
    @Test
    fun joinsWhereTheSoundMatches() {
        val format = Util.getPcmFormat(C.ENCODING_PCM_16BIT, 2, RATE)
        val sink = LoopSink(speaker)
        fun write(buffer: ByteBuffer, atFrame: Int) {
            while (!sink.handleBuffer(buffer, atFrame * 1_000_000L / RATE, 1)) clock.advanceTime(10)
        }
        sink.configure(AudioSink.AudioSinkConfig.Builder(format).build())
        val head = LoopHead(format, 0, frames(0 until 12_000))
        sink.setSeams(listOf(LoopSeam(endUs = 4_000_000, startUs = 0, untilUs = null, head = head, next = null)))
        sink.play()
        write(frames(31_000 until 33_000), 31_000)
        repeat(110) { clock.advanceTime(10); sink.handleBuffer(frames(33_000 until 33_100), 33_000 * 1_000_000L / RATE, 1) }
        sink.jump(0)
        sink.pause()
        sink.flush()
        sink.jumped()
        sink.play()
        // The player thinks these are 300 frames later in the song than they are.
        for (start in 0 until 16_000 step 1_000) write(frames(start until start + 1_000), start + 300)
        repeat(300) { clock.advanceTime(10); sink.hasPendingData() }
        val heard = speaker.heard.dropWhile { it != 31_999 }.drop(1)
        assertEquals((100 until 15_900).toList(), heard.subList(100, 15_900))
    }

    /** Repeating a song from the player's own button has never needed a seek. */
    @Test
    fun repeatOneHasNoGapEither() {
        player.setMediaItem(MediaItem.fromUri(song(3)))
        player.repeatMode = Player.REPEAT_MODE_ONE
        player.prepare()
        player.play()
        until { speaker.heard.size > 7 * RATE }
        assertHeard(2, ms(0..3000))
    }

    /** The other tests stand in for the part of Media3 that talks to the speaker. This one uses it. */
    @Test
    fun theRealSinkLosesNothingAndDropsThePadding() {
        val sound = ArrayList<Int>()
        val tee = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
            override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) = Unit
            override fun handleBuffer(buffer: ByteBuffer) {
                while (buffer.hasRemaining()) sound += buffer.getShort().toInt() + (buffer.getShort().toInt() shl 14)
            }
        })
        val chain = DefaultAudioSink.DefaultAudioProcessorChain(tee)
        val sink = LoopSink(DefaultAudioSink.Builder(context).setAudioProcessorChain(chain).build())
        val format = Util.getPcmFormat(C.ENCODING_PCM_16BIT, 2, RATE).buildUpon().setEncoderDelay(100).setEncoderPadding(60).build()
        fun write(range: IntRange) = frames(range).let { while (!sink.handleBuffer(it, range.first * 1_000_000L / RATE, 1)) Thread.yield() }
        fun goBack() {
            sink.jump(0)
            sink.pause()
            sink.flush()
            sink.jumped()
            sink.configure(AudioSink.AudioSinkConfig.Builder(format).build())
            sink.play()
        }
        sink.configure(AudioSink.AudioSinkConfig.Builder(format).build())
        val head = LoopHead(format, 0, frames(0 until 4_000))

        // From the middle of the song.
        sink.setSeams(listOf(LoopSeam(endUs = 1_000_000, startUs = 0, untilUs = 1_000_000, head = head, next = null)))
        sink.play()
        write(0 until 9_000)
        goBack()
        write(0 until 5_000)

        // And from its end.
        sink.setSeams(listOf(LoopSeam(endUs = null, startUs = 0, untilUs = null, head = head, next = null)))
        write(5_000 until 10_000)
        repeat(5) { sink.playToEndOfStream() }
        goBack()
        write(0 until 6_000)
        sink.release()

        val expected = (100 until 8_000) + (100 until 9_940) + (100 until 5_940) // The rest is held back, in case the song ends.
        assertEquals(expected.size, sound.size)
        // Apart from the first few milliseconds after the jump in the middle, which are smoothed over.
        for (i in expected.indices) if (i !in 7_900 until 7_924) assertEquals("at $i", expected[i], sound[i])
    }

    private fun frames(range: IntRange) = ByteBuffer.allocateDirect(range.count() * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
        for (frame in range) putShort((frame and 0x3fff).toShort()).putShort((frame shr 14).toShort())
        flip()
    }

    /** Plays a loop of one second whose start was decoded wrong or can't be written, which must not stop it. */
    private fun repeatsAnyway(change: (LoopHead) -> LoopHead?) {
        load(1000, change = change) { it.copy(loopStartMs = 1000, loopEndMs = 2000) }
        practice.play()
        until { practice.state.value!!.repeatsDone == 3 }
        // Each time round is heard, and without a long wait.
        assertEquals(3, speaker.heard.count { it == 1500 * RATE / 1000 })
        assertTrue("${speaker.heard.size}", speaker.heard.size < 6 * RATE)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun repeatsWithoutTheSoundOfTheStart() = repeatsAnyway { null }

    @Test
    fun repeatsWhenTheSoundOfTheStartIsEmpty() = repeatsAnyway { LoopHead(it.format, it.firstUs, frames(0 until 0)) }

    @Test
    fun repeatsWhenTheSoundOfTheStartIsFromElsewhere() = repeatsAnyway { LoopHead(it.format, it.firstUs - 5_000_000, it.pcm) }

    @Test
    fun repeatsWhenTheSoundOfTheStartIsRefused() {
        speaker.takesAfterJump = 0
        repeatsAnyway { it }
    }

    @Test
    fun repeatsWhenTheSoundOfTheStartIsRefusedHalfway() {
        speaker.takesAfterJump = 2_000
        repeatsAnyway { it }
    }

    @Test
    fun repeatsTheWholeSongWhenItsStartIsRefused() = repeatsTheWholeSongAnyway(0)

    @Test
    fun repeatsTheWholeSongWhenItsStartIsRefusedHalfway() = repeatsTheWholeSongAnyway(2_000)

    private fun repeatsTheWholeSongAnyway(taken: Int) {
        speaker.takesAfterJump = taken
        load(0) { it }
        practice.play()
        until { practice.state.value!!.repeatsDone == 2 }
        assertEquals(2, speaker.heard.count { it == 5 * RATE })
        assertTrue(speaker.heard.size < 16 * RATE)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun repeatsSeveralPartsWhenTheirSoundIsRefused() {
        speaker.takesAfterJump = 0
        load(500, 4000) { it.withParts(listOf(500L..1500L, 4000L..4700L)) }
        practice.play()
        until { practice.state.value!!.repeatsDone == 2 }
        assertEquals(2, speaker.heard.count { it == 4 * RATE + 2_000 })
    }

    /** While it's paused there, the sound stands still, but nothing is wrong. */
    @Test
    fun aPauseBeforeTheEndOfTheLoopIsNotAMiss() {
        load(1000) { it.copy(loopStartMs = 1000, loopEndMs = 2000) }
        practice.play()
        until { player.currentPosition > 1800 }
        pause()
        // On a slow machine the song may have gone round before the pause.
        val before = practice.state.value!!.repeatsDone
        repeat(30) {
            clock.advanceTime(200)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertEquals(before, practice.state.value!!.repeatsDone)
        speaker.heard.clear()
        player.play()
        until { practice.state.value!!.repeatsDone == before + 2 }
        val heard = speaker.heard.dropWhile { it == SILENCE }.dropLast(1)
        assertTrue("${heard.count { it == SILENCE }} silent at ${heard.indexOf(SILENCE)} of ${heard.size}, after ${heard.getOrNull(heard.indexOf(SILENCE) - 1)}", SILENCE !in heard)
    }

    @Test
    fun aPauseJustAsTheLoopEndsIsKept() {
        load(1000) {
            // Comes before the message that says the loop has ended.
            player.createMessage { _, _ -> player.pause() }.setLooper(Looper.getMainLooper()).setPosition(2000).send()
            it.copy(loopStartMs = 1000, loopEndMs = 2000)
        }
        practice.play()
        until { !player.playWhenReady }
        settle()
        assertFalse(player.playWhenReady)
        assertEquals(1000, player.currentPosition)
        speaker.heard.clear()
        player.play()
        until { practice.state.value!!.repeatsDone == 2 }
        assertHeard(1, ms(1000..2000))
    }

    /** The end of the loop is already in the buffer that waits for room when the loop goes away. */
    @Test
    fun aLoopThatIsRemovedInTimeIsNotMade() {
        val format = Util.getPcmFormat(C.ENCODING_PCM_16BIT, 2, RATE)
        val sink = LoopSink(speaker)
        sink.configure(AudioSink.AudioSinkConfig.Builder(format).build())
        val head = LoopHead(format, 0, frames(0 until 8_000))
        sink.setSeams(listOf(LoopSeam(endUs = 1_000_000, startUs = 0, untilUs = null, head = head, next = null)))
        val buffer = frames(0 until 16_000)
        assertFalse(sink.handleBuffer(buffer, 0, 1))
        assertFalse(sink.setSeams(emptyList()))
        sink.play()
        repeat(300) { clock.advanceTime(10); if (buffer.hasRemaining()) sink.handleBuffer(buffer, 0, 1) }
        sink.hasPendingData()
        assertEquals((0 until 16_000).toList(), speaker.heard.filter { it != SILENCE })
    }

    private companion object {
        const val RATE = 8_000
        const val BUFFER_MS = 500

        /** How many times faster than a phone the sound may play. */
        const val FASTEST = 5

        const val TIMEOUT_MS = 60_000L
        const val SILENCE = -1
        const val LONGEST_SILENCE = 3 * RATE
        const val PART = 1 shl 20
    }
}
