package io.github.varunvf.player.playback

import android.content.Context
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.CapturingAudioSink
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.robolectric.CapturingRenderersFactory
import androidx.media3.test.utils.robolectric.RobolectricUtil.runMainLooperUntil
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.AppDatabase
import io.github.varunvf.player.data.Listen
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.PracticeDao
import io.github.varunvf.player.data.QueueDao
import io.github.varunvf.player.data.QueueRepository
import io.github.varunvf.player.data.Onsets
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.track
import java.io.DataOutputStream
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** Runs the real player on real (silent) files, without a phone's speaker at the end of it. */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class PlaybackTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val scope = MainScope()
    private val clock = FakeClock(/* isAutoAdvancing = */ true)
    private val player: ExoPlayer =
        ExoPlayer.Builder(context, CapturingRenderersFactory(context, clock, CapturingAudioSink.create())).setClock(clock).build()
    private val clicks = ArrayList<Pair<Int, Long>>()
    private val practice = PracticeController(
        db.practiceDao(),
        scope,
        object : Clicker {
            override fun play(beats: Int, beatMs: Long) { clicks += beats to beatMs }
            override fun stop() = Unit
        },
        onsets = { heard },
    )
    private var heard: Onsets? = null
    private val queues = QueueRepository(db.queueDao())
    private val keeper = PlaybackKeeper(player, queues, scope, onPlayed = {})
    private val songs = listOf(song(1, 10), song(2, 100), song(3, 10))

    @After
    fun close() {
        practice.detach()
        scope.cancel()
        player.release()
        db.close()
    }

    /** A silent WAV file and the library's entry for it. */
    private fun song(id: Long, seconds: Int): Track {
        val file = File(context.cacheDir, "$id.wav")
        val rate = 8000
        val size = seconds * rate * 2
        DataOutputStream(file.outputStream().buffered()).use { out ->
            fun int(v: Int) = out.writeInt(Integer.reverseBytes(v))
            fun short(v: Int) = out.writeShort(java.lang.Short.reverseBytes(v.toShort()).toInt())
            out.writeBytes("RIFF"); int(36 + size); out.writeBytes("WAVEfmt "); int(16)
            short(1); short(1); int(rate); int(rate * 2); short(2); short(16)
            out.writeBytes("data"); int(size)
            out.write(ByteArray(size))
        }
        return track(id, uri = Uri.fromFile(file).toString(), durationMs = seconds * 1000L)
    }

    private fun load(vararg tracks: Track, index: Int = 0, positionMs: Long = 0) {
        read { db.trackDao().insertAll(tracks.toList()) }
        player.setMediaItems(tracks.map { it.toMediaItem() }, index, positionMs)
        player.prepare()
        until { player.playbackState == Player.STATE_READY }
    }

    private fun until(condition: () -> Boolean) = runMainLooperUntil { condition() }

    /** Reads the database without holding up the main thread, which the player's own saves need. */
    private fun <T> read(query: suspend () -> T): T {
        val result = CoroutineScope(Dispatchers.IO).async { query() }
        until { result.isCompleted }
        return runBlocking { result.await() }
    }

    private fun <T> waitFor(expected: T, query: suspend () -> T) {
        var last = read(query)
        repeat(200) {
            if (last == expected) return
            Thread.sleep(10)
            last = read(query)
        }
        assertEquals(expected, last)
    }

    private fun startPractice() {
        practice.attach(player)
        practice.start()
        until { practice.state.value != null }
    }

    /** With no room left on the phone, nothing can be written down, but the music plays on. */
    @Test
    fun playsOnWhenThePhoneIsFull() {
        val crashes = ArrayList<Throwable>()
        val watched = CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> crashes += e })
        var isFull = true
        fun write() { if (isFull) throw SQLiteFullException("database or disk is full") }
        val dao = object : QueueDao by db.queueDao() {
            override suspend fun replaceTracks(id: Long, trackIds: List<Long>) { write(); db.queueDao().replaceTracks(id, trackIds) }
            override suspend fun savePlace(id: Long, index: Int, positionMs: Long, shuffle: Boolean, repeatMode: Int) { write(); db.queueDao().savePlace(id, index, positionMs, shuffle, repeatMode) }
            override suspend fun saveResumePoint(trackId: Long, positionMs: Long) { write(); db.queueDao().saveResumePoint(trackId, positionMs) }
        }
        val queues = QueueRepository(dao)
        val attempts = ArrayList<String>()
        val keeper = PlaybackKeeper(player, queues, watched, onPlayed = { attempts += "played"; write() }, onHeard = { attempts += "heard"; write() })
        keeper.resumeFromMs = 60_000
        player.addListener(keeper)
        read { queues.start("All songs", asNew = true) }
        load(songs[1], songs[0], positionMs = 35_000)
        player.play()
        until { player.currentMediaItemIndex == 1 }
        until { player.playbackState == Player.STATE_ENDED }
        assertEquals(emptyList<Throwable>(), crashes)
        assertTrue("$attempts", "heard" in attempts)

        // Once there's room, the queue is written down with its songs, not only its place.
        isFull = false
        keeper.release()
        waitFor(listOf(2L, 1L)) { db.queueDao().songIds(queues.activeId!!) }
        watched.cancel()
    }

    /** Writing down a long queue takes a while, and the song can change meanwhile. */
    @Test
    fun keepsTheLatestPlaceWhenTheQueueIsSlowToSave() {
        val gates = List(20) { CompletableDeferred<Unit>() }
        var writes = 0
        var places = 0
        val slow = object : QueueDao by db.queueDao() {
            override suspend fun replaceTracks(id: Long, trackIds: List<Long>) {
                gates[writes++].await()
                db.queueDao().replaceTracks(id, trackIds)
            }
            override suspend fun savePlace(id: Long, index: Int, positionMs: Long, shuffle: Boolean, repeatMode: Int) {
                db.queueDao().savePlace(id, index, positionMs, shuffle, repeatMode)
                places++
            }
        }
        val queues = QueueRepository(slow)
        val keeper = PlaybackKeeper(player, queues, scope, onPlayed = {})
        player.addListener(keeper)
        read { queues.start("All songs", asNew = true) }
        load(songs[0], songs[1])
        until { writes == 1 }
        gates[0].complete(Unit)
        until { writes == 2 || places > 0 }
        player.seekTo(1, 5_000)
        until { player.playbackState == Player.STATE_READY }
        gates.forEach { it.complete(Unit) }
        waitFor(listOf(1L, 2L)) { db.queueDao().songIds(queues.activeId!!) }
        repeat(5) { read { queues.markEdited() } } // Each waits for its turn, so the saves above are done.
        assertEquals(1 to 5_000L, read { db.queueDao().get(queues.activeId!!) }?.run { currentIndex to positionMs })
    }

    @Test
    fun practisesOnWhenThePhoneIsFull() {
        val crashes = ArrayList<Throwable>()
        val watched = CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> crashes += e })
        val dao = object : PracticeDao by db.practiceDao() {
            override suspend fun save(practice: Practice) = throw SQLiteFullException("database or disk is full")
        }
        val practice = PracticeController(dao, watched)
        load(songs[0])
        practice.attach(player)
        practice.start()
        until { practice.state.value != null }
        practice.change { it.copy(loopStartMs = 2000, loopEndMs = 4000, trainer = true) }
        practice.play()
        until { practice.state.value?.repeatsDone == 2 }
        practice.detach()
        watched.cancel()
        assertEquals(emptyList<Throwable>(), crashes)
    }

    @Test
    fun loopsAPartAndSpeedsUp() {
        load(songs[0], songs[1])
        startPractice()
        practice.change {
            it.copy(speed = 50, semitones = 12, loopStartMs = 2000, loopEndMs = 4000, trainer = true, trainerTarget = 70, trainerStep = 15, trainerRepeats = 1)
        }
        assertEquals(0.5f, player.playbackParameters.speed)
        assertEquals(2f, player.playbackParameters.pitch)

        val jumps = ArrayList<Pair<Long, Long>>()
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                jumps += old.positionMs to new.positionMs
            }
        })
        practice.play()
        until { practice.state.value?.repeatsDone == 3 }
        assertEquals(3, jumps.size)
        jumps.forEach { (from, to) ->
            // The test's clock can leap ahead before the main thread hears that the loop ended.
            assertTrue("left the loop early, at $from", from >= 3990)
            assertEquals(2000L, to)
        }
        // 50, 65, then no further than the target.
        assertEquals(70, practice.state.value?.speed)
        assertTrue(player.playWhenReady)

        practice.stop()
        assertEquals(1f, player.playbackParameters.speed)
        until { player.currentMediaItemIndex == 1 }
        assertEquals(3, jumps.count { it.second == 2000L })

        // It's all there next time.
        player.seekTo(0, 0)
        startPractice()
        assertEquals(4000L, practice.state.value?.practice?.loopEndMs)
    }

    @Test
    fun `loops when the music has just passed the end that's set`() {
        load(songs[1])
        startPractice()
        val leftAt = ArrayList<Long>()
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                leftAt += old.positionMs
            }
        })
        player.play()
        until { player.currentPosition > 6_000 }
        practice.change { it.copy(loopStartMs = 1_000) }
        practice.change { it.copy(loopEndMs = player.currentPosition - 20) }
        until { practice.state.value?.repeatsDone == 1 }
        assertTrue("It played on to $leftAt", leftAt.first() < 90_000)
        assertTrue(player.playWhenReady)

        // Nothing plays on from behind the end after a pause, either.
        player.pause()
        val at = player.currentPosition
        practice.change { it.copy(loopStartMs = 0, loopEndMs = at) }
        assertEquals(0L, player.currentPosition)
        assertEquals(false, player.playWhenReady)
    }

    @Test
    fun `another part that ended a moment ago starts without counting a repeat`() {
        load(songs[1])
        startPractice()
        player.play()
        until { player.currentPosition > 6_000 }
        practice.change { it.copy(loopStartMs = 1_000, loopEndMs = player.currentPosition - 20) }
        assertEquals(1_000L, player.currentPosition)
        assertEquals(0, practice.state.value?.repeatsDone)
    }

    @Test
    fun `remembers the repeat it makes when the end is set behind the music`() {
        load(songs[1])
        startPractice()
        practice.change { it.copy(trainer = true) }
        player.play()
        until { player.currentPosition > 6_000 }
        practice.change { it.copy(loopStartMs = 1_000) }
        practice.change { it.copy(loopEndMs = player.currentPosition - 20) }
        assertEquals(1, practice.state.value?.repeatsDone)
        assertEquals(1, read { practice.last(2) }?.repeatsDone)
    }

    @Test
    fun repeatsTheWholeSongWithoutALoopThenLetsTheNextOnePlayNormally() {
        load(songs[0], songs[1])
        startPractice()
        practice.change { it.copy(speed = 200) }
        practice.play()
        until { practice.state.value?.repeatsDone == 2 }
        assertEquals(0, player.currentMediaItemIndex)

        player.seekToNextMediaItem()
        until { practice.state.value == null }
        assertEquals(1f, player.playbackParameters.speed)
        assertFalse(player.pauseAtEndOfMediaItems)
    }

    @Test
    fun theSongCarriesOnWhenPracticeCloses() {
        load(songs[1])
        startPractice()
        practice.change { it.copy(speed = 50, loopStartMs = 2000, loopEndMs = 4000, countInBeats = 4) }
        practice.close()
        assertFalse(player.playWhenReady) // It was paused.

        startPractice()
        practice.play()
        assertEquals(true to false, practice.state.value!!.countingIn to player.playWhenReady)
        practice.close()
        assertTrue(player.playWhenReady)
        assertEquals(1f, player.playbackParameters.speed)
        until { player.currentPosition > 5_000 }
    }

    @Test
    fun closingPracticeStopsItFromComingOn() {
        load(songs[0])
        practice.attach(player)
        val coming = checkNotNull(practice.start())
        practice.close()
        until { coming.isCompleted }
        assertNull(practice.state.value)
    }

    @Test
    fun repeatsTheLastSongToo() {
        load(songs[0])
        startPractice()
        practice.play()
        until { practice.state.value?.repeatsDone == 2 }
    }

    @Test
    fun hearsTheTempoUntilTheUserSetsOne() {
        // A sound every half second, which is 120 a minute.
        heard = Onsets(ByteArray(10_000) { if (it % 50 == 20) 100 else 0 })
        load(songs[1])
        startPractice()
        until { practice.state.value!!.beats.isNotEmpty() }
        practice.state.value!!.let {
            assertEquals(Triple(120, 120, TempoFrom.Song), Triple(it.practice.bpm, it.heardBpm, it.tempoFrom))
            assertTrue("${it.beats}", it.beats.all { beat -> beat % 500 == 200L })
        }
        practice.change { it.copy(bpm = 60) }
        until { practice.state.value!!.beats.size in 95..105 }
        practice.change { it.copy(beatAtMs = 30_690) } // Tapped on the other half of the beat.
        until { practice.state.value!!.beats.first() == 700L }
        practice.stop()

        startPractice()
        until { practice.state.value!!.heardBpm != null }
        until { practice.state.value!!.beats.firstOrNull() == 700L }
        assertEquals(60 to TempoFrom.User, practice.state.value!!.let { it.practice.bpm to it.tempoFrom })
    }

    @Test
    fun carriesOnWhereTheTrainerGotTo() {
        load(songs[0])
        startPractice()
        practice.change { it.copy(speed = 80, loopStartMs = 2000, loopEndMs = 4000, trainer = true, trainerRepeats = 1) }
        practice.play()
        until { practice.state.value?.repeatsDone == 2 }
        practice.stop()
        player.pause()
        player.seekTo(8_000)

        startPractice()
        assertEquals(90 to 2, practice.state.value!!.let { it.speed to it.repeatsDone })
        // The song stays where it is, and gets back to the loop from its end.
        assertEquals(8_000L to false, player.currentPosition to player.playWhenReady)
        practice.play()
        until { practice.state.value?.repeatsDone == 3 }
        assertTrue("${player.currentPosition}", player.currentPosition < 4_000)
        practice.restartTrainer()
        assertEquals(80 to 0, practice.state.value!!.let { it.speed to it.repeatsDone })
    }

    @Test
    fun countsInBeforeEachRepeat() {
        load(songs[0], songs[1])
        startPractice()
        practice.change { it.copy(speed = 50, loopStartMs = 1000, loopEndMs = 2000, countInBeats = 4, bpm = 120) }
        // The player's clock can leap ahead to the end of the loop before this looks, so note that it started.
        val changes = ArrayList<Boolean>()
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                changes += playWhenReady
            }
        })
        practice.play()
        assertEquals(listOf(4 to 1000L), clicks) // Half speed, so the beats are twice as long.
        assertTrue(practice.state.value!!.countingIn)
        assertFalse(player.playWhenReady)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(4100))
        assertEquals(true, changes.firstOrNull())
        until { practice.state.value!!.repeatsDone == 1 }
        assertFalse(player.playWhenReady)
        assertEquals(2, clicks.size)

        practice.cancelCountIn()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5000))
        assertFalse(player.playWhenReady)
    }

    @Test
    fun longSongsCarryOnWhereTheyStopped() {
        keeper.resumeFromMs = 60_000
        player.addListener(keeper)
        load(songs[0], songs[1], songs[2])
        player.seekTo(1, 45_000)
        player.seekTo(2, 0)
        waitFor(45_000L) { queues.resumePoint(2) }
        player.seekTo(1, 0)
        until { player.currentPosition == 45_000L }

        // Choosing a place in it wins, and short songs start over.
        player.seekTo(0, 5_000)
        player.seekTo(1, 70_000)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(70_000L, player.currentPosition)
        assertNull(read { queues.resumePoint(1) })
    }

    @Test
    fun remembersTheQueueAndKeepsOthers() {
        player.addListener(keeper)
        read { queues.start("Evening", asNew = false) }
        load(songs[0], songs[1], index = 1, positionMs = 20_000)
        player.shuffleModeEnabled = true
        val first = queues.activeId!!
        waitFor(listOf(true, 20_000L, 1, listOf(1L, 2L))) {
            QueueRepository(db.queueDao()).loadLastUsed()
                ?.let { (queue, tracks) -> listOf(queue.shuffle, queue.positionMs, queue.currentIndex, tracks.map { it.id }) }
        }

        Thread.sleep(5) // So the two queues aren't started in the same millisecond.
        read { queues.start("Morning", asNew = true) }
        load(songs[2])
        waitFor(listOf(3L)) { db.queueDao().tracks(queues.activeId!!).map { it.id } }
        val back = read { queues.switchTo(first) }!!
        assertEquals("Evening" to 2, back.queue.name to back.tracks.size)
        assertEquals(20_000L, back.queue.positionMs)

        // Playing something else reuses the current queue.
        read { queues.start("Night", asNew = false) }
        assertEquals(first, queues.activeId)
        read { queues.delete(first) }
        assertEquals("Night", read { db.queueDao().get(first) }?.name)
    }

    /** Puts [options] on the songs and opens stage mode. Returns what each song was trimmed by, in order. */
    private fun startStage(vararg options: Pair<Track, StageOptions>, playsOn: Boolean = false, mustStop: () -> Boolean = { false }): List<Int> {
        read { db.trackDao().insertAll(options.map { it.first }) }
        practice.attach(player)
        val trims = ArrayList<Int>()
        val stage = StageDirector(player, { if (trims.lastOrNull() != it) trims += it }, { practice.stopAfterSong = it }, mustStop)
        player.addListener(stage)
        player.setMediaItems(options.map { (track, option) -> track.toMediaItem(option) }, 0, options.first().second.startMs)
        player.prepare()
        stage.isOnStage = true
        stage.playsOn = playsOn
        until { player.playbackState == Player.STATE_READY }
        return trims
    }

    @Test
    fun onStageTheNextSongWaitsWhereItStarts() {
        val trims = startStage(songs[0] to StageOptions(trimDb = -4), songs[2] to StageOptions(startMs = 3_000, trimDb = 2))
        player.play()
        until { player.currentMediaItemIndex == 1 }
        assertFalse(player.playWhenReady)
        assertEquals(3_000L, player.currentPosition)
        assertEquals(listOf(-4, 2), trims.drop(1)) // None before stage mode opens.

        // There's nothing after the last one.
        player.play()
        until { !player.playWhenReady }
        assertEquals(1, player.currentMediaItemIndex)
    }

    @Test
    fun onStageASongCanGoStraightOn() {
        startStage(songs[0] to StageOptions(playsOn = true), songs[2] to StageOptions(startMs = 3_000), songs[1] to StageOptions())
        player.play()
        until { player.currentMediaItemIndex == 1 }
        assertTrue(player.playWhenReady)
        assertTrue(player.currentPosition >= 3_000)
        until { player.currentMediaItemIndex == 2 }
        assertFalse(player.playWhenReady)

        // Skipping back by hand starts it in the same place.
        player.seekToPreviousMediaItem()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(3_000L, player.currentPosition)
    }

    @Test
    fun theSleepTimerWinsOverGoingStraightOn() {
        startStage(songs[0] to StageOptions(), songs[2] to StageOptions(startMs = 1_000), playsOn = true, mustStop = { true })
        player.play()
        until { player.currentMediaItemIndex == 1 }
        assertFalse(player.playWhenReady)
    }

    @Test
    fun playsSeveralPartsInARow() {
        load(songs[0], songs[1])
        startPractice()
        practice.change { it.withParts(listOf(6000L..7000L, 1000L..2000L, 2000L..3000L)) }
        assertEquals(1000L to 7000L, practice.state.value!!.practice.let { it.loopStartMs to it.loopEndMs })
        practice.goToLoopStart()
        val jumps = ArrayList<Long>()
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                jumps += new.positionMs
            }
        })
        practice.play()
        until { practice.state.value?.repeatsDone == 2 }
        // The two that touch run together, so there's only the jump to the third part and the one back.
        assertEquals(listOf(6000L, 1000L, 6000L, 1000L), jumps)

        // Moving an end by hand makes it one part again.
        practice.change { it.copy(loopEndMs = 5000) }
        assertNull(practice.state.value!!.practice.parts)
    }

    @Test
    fun leavesAGapAndLetsYouTryAgain() {
        load(songs[0], songs[1])
        startPractice()
        practice.change { it.copy(loopStartMs = 1000, loopEndMs = 2000, gapMs = 3000, cents = 50) }
        assertEquals(1.0293f, player.playbackParameters.pitch, 0.0001f)
        practice.play()
        until { practice.state.value!!.repeatsDone == 1 }
        assertFalse(player.playWhenReady)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2900))
        assertFalse(player.playWhenReady)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertTrue(player.playWhenReady)

        player.seekTo(1500)
        practice.again()
        assertEquals(1000L, player.currentPosition)
        assertEquals(1, practice.state.value!!.repeatsDone)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun keepsAQueueTheUserPutTogether() {
        player.addListener(keeper)
        val built = read { queues.start("Road trip", asNew = false) }!!
        load(songs[0], songs[1])
        waitFor(2) { db.queueDao().tracks(built).size }
        read { queues.markEdited() }
        val album = read { queues.start("Low Pressure", asNew = false) }!!
        assertTrue(album != built)
        assertEquals("Road trip", read { db.queueDao().get(built) }?.name)
        // The album isn't the user's own work, so the next one can take its place.
        assertEquals(album, read { queues.start("Night Bus", asNew = false) })
    }

    @Test
    fun shuffleLeavesLongSongsUntilLast() {
        val last = Shuffler(player).apply { longFromMs = 60_000 }
        player.addListener(last)
        load(songs[1], songs[0], songs[2], index = 1)
        player.shuffleModeEnabled = true
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, player.nextMediaItemIndex)
        player.seekToNextMediaItem()
        assertEquals(0, player.nextMediaItemIndex)
    }

    @Test
    fun writesDownWhatWasHeard() {
        var time = 0L
        val keeper = PlaybackKeeper(
            player,
            queues,
            scope,
            onPlayed = {},
            onHeard = { db.listenDao().save(it.trackId, it.startedAt, it.heardMs, it.counted) },
            clock = { time },
            now = { 5_000 },
        )
        player.addListener(keeper)
        load(songs[1], songs[0])
        fun listen(ms: Long) {
            keeper.onIsPlayingChanged(true)
            shadowOf(Looper.getMainLooper()).idle() // Notes the time it started.
            time += ms
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
            keeper.onIsPlayingChanged(false)
        }
        listen(10_000)
        waitFor(listOf(Listen(2, 5_000, 10_000, false))) { db.listenDao().getAll() }
        listen(25_000)
        waitFor(listOf(Listen(2, 5_000, 35_000, true))) { db.listenDao().getAll() }

        // A song that's skipped straight away isn't worth a line.
        player.seekTo(1, 0)
        until { player.playbackState == Player.STATE_READY }
        listen(2_000)
        assertEquals(1, read { db.listenDao().getAll() }.size)
    }

    @Test
    fun `practice carries on from the same place when a part takes the recording's place`() {
        val other = song(9, 10)
        load(songs[0], songs[2])
        practice.attach(player)
        practice.start()
        until { practice.state.value != null }
        practice.change { it.copy(loopStartMs = 2_000, loopEndMs = 4_000) }
        player.seekTo(3_000)

        practice.hear(Uri.parse(other.uri))
        assertEquals(other.uri, player.currentMediaItem?.localConfiguration?.uri.toString())
        assertEquals("1", player.currentMediaItem?.mediaId)
        assertEquals(3_000, player.currentPosition)
        assertEquals(2, player.mediaItemCount)
        // It still loops.
        player.play()
        until { practice.state.value?.repeatsDone == 2 }
        assertTrue(player.currentPosition < 4_100)

        practice.stop()
        assertEquals(songs[0].uri, player.currentMediaItem?.localConfiguration?.uri.toString())
        assertEquals("1", player.currentMediaItem?.mediaId)
    }

    /** A score's sound is made on its first play, and until then nobody knows how long it is. */
    @Test
    fun `finds every beat once the song's length is known`() {
        read { db.trackDao().insertAll(listOf(songs[0])) }
        read { db.practiceDao().save(Practice(1, bpm = 60, bpmChosen = true)) }
        player.setMediaItem(songs[0].toMediaItem())
        startPractice()
        until { practice.state.value?.beats?.size == 1 }
        player.prepare()
        until { practice.state.value?.beats?.size == 11 }
    }

    @Test
    fun `hearing a part keeps the song practised and its place in a shuffled queue`() {
        val other = song(9, 10)
        player.addListener(Shuffler(player))
        player.shuffleModeEnabled = true
        load(songs[0], songs[1], songs[2])
        fun toCome() = generateSequence(player.currentMediaItemIndex) { at ->
            player.currentTimeline.getNextWindowIndex(at, Player.REPEAT_MODE_OFF, true).takeIf { it != C.INDEX_UNSET }
        }.map { player.getMediaItemAt(it).mediaId }.toList()
        practice.attach(player)
        // Halfway through the queue, and on its last song.
        repeat(2) {
            player.seekToNextMediaItem()
            practice.start()
            until { practice.state.value?.practice?.trackId.toString() == player.currentMediaItem?.mediaId }
            val before = toCome()
            assertEquals(2 - it, before.size)

            practice.hear(Uri.parse(other.uri))
            assertEquals(other.uri, player.currentMediaItem?.localConfiguration?.uri.toString())
            assertEquals(before, toCome())
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(before.first(), practice.state.value?.practice?.trackId.toString())
            practice.hear(null)
            assertEquals(before, toCome())
        }
    }

    @Test
    fun `the recording comes back in its place when practice ends with the song`() {
        // As the sleep timer does. The player tells everyone about the changes afterwards, all at once.
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) practice.stop()
            }
        })
        player.addListener(Shuffler(player))
        player.shuffleModeEnabled = true
        load(*Array(8) { songs[it % 3] })
        practice.attach(player)
        repeat(4) { player.seekToNextMediaItem() }
        practice.start()
        until { practice.state.value != null }
        fun toCome() = generateSequence(player.currentMediaItemIndex) { at ->
            player.currentTimeline.getNextWindowIndex(at, Player.REPEAT_MODE_OFF, true).takeIf { it != C.INDEX_UNSET }
        }.toList()
        val before = toCome()
        assertEquals(4, before.size)
        practice.hear(Uri.parse(song(9, 10).uri))
        player.play()

        player.pause()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(songs[before.first() % 3].uri, player.currentMediaItem?.localConfiguration?.uri.toString())
        assertEquals(before, toCome())
    }

    @Test
    fun `a song that was left while a part played has its recording back`() {
        val other = song(9, 10)
        player.addListener(Shuffler(player))
        player.shuffleModeEnabled = true
        load(songs[0], songs[1], songs[2])
        practice.attach(player)
        practice.start()
        until { practice.state.value != null }
        practice.hear(Uri.parse(other.uri))
        val order = generateSequence(player.currentTimeline.getFirstWindowIndex(true)) { at ->
            player.currentTimeline.getNextWindowIndex(at, Player.REPEAT_MODE_OFF, true).takeIf { it != C.INDEX_UNSET }
        }.toList()

        player.seekToNextMediaItem()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(songs.take(3).map { it.uri }.toSet(), (0 until 3).map { player.getMediaItemAt(it).localConfiguration?.uri.toString() }.toSet())
        assertEquals(order[1], player.currentMediaItemIndex)
        val now = generateSequence(player.currentTimeline.getFirstWindowIndex(true)) { at ->
            player.currentTimeline.getNextWindowIndex(at, Player.REPEAT_MODE_OFF, true).takeIf { it != C.INDEX_UNSET }
        }.toList()
        assertEquals(order, now)
    }

    @Test
    fun `a place chosen while paused is kept`() {
        player.addListener(keeper)
        read { queues.start("Evening", asNew = false) }
        load(songs[0], songs[1])
        player.seekTo(4_000)
        waitFor(4_000L) { queues.peekLastUsed()?.queue?.positionMs }
    }

    @Test
    fun `a long song that was taken back to its start stays there`() {
        keeper.resumeFromMs = 60_000
        player.addListener(keeper)
        load(songs[0], songs[1])
        player.seekTo(1, 45_000)
        waitFor(45_000L) { queues.resumePoint(2) }
        player.seekTo(0)
        waitFor(null) { queues.resumePoint(2) }
    }

    /** Looking up where it stopped takes a moment, in which the user can choose a place too. */
    @Test
    fun `a long song that was taken back to its start isn't moved by a slow look-up`() {
        val gate = CompletableDeferred<Unit>()
        var isAsked = false
        val slow = object : QueueDao by db.queueDao() {
            override suspend fun resumePoint(trackId: Long): Long? {
                isAsked = true
                return gate.await().let { 45_000L }
            }
        }
        val keeper = PlaybackKeeper(player, QueueRepository(slow), scope, onPlayed = {})
        keeper.resumeFromMs = 60_000
        player.addListener(keeper)
        load(songs[0], songs[1])
        player.seekTo(1, 45_000)
        until { isAsked }
        player.seekTo(0)
        gate.complete(Unit)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, player.currentPosition)
    }

    @Test
    fun `a queue that was emptied stays empty`() {
        player.addListener(keeper)
        read { queues.start("Evening", asNew = false) }
        load(songs[0], songs[1])
        waitFor(true) { queues.hasSomethingToPlay() }
        player.clearMediaItems()
        waitFor(false) { queues.hasSomethingToPlay() }
    }

    @Test
    fun `a new queue takes the place of one that was emptied`() {
        player.addListener(keeper)
        read { queues.start("Evening", asNew = false) }
        load(songs[0], songs[1])
        read { queues.markEdited() }
        val emptied = queues.activeId!!
        waitFor(listOf(1L, 2L)) { db.queueDao().songIds(emptied) }
        player.clearMediaItems()
        // Whether or not that has been written down yet.
        read { queues.start("Morning", asNew = true) }
        load(songs[2])
        waitFor(listOf("Morning" to listOf(3L))) { db.queueDao().getAll().map { it.name to db.queueDao().songIds(it.id) } }
    }

    @Test
    fun `practice starts a song again that was over`() {
        load(songs[0])
        practice.attach(player)
        player.seekTo(9_900)
        player.play()
        until { player.playbackState == Player.STATE_ENDED }
        practice.start()
        until { practice.state.value != null }
        practice.play()
        until { player.isPlaying }
    }

    @Test
    fun `the end of a loop does for a timer that waits for the end of the song`() {
        load(songs[0])
        startPractice()
        practice.change { it.copy(loopStartMs = 1_000, loopEndMs = 2_000) }
        var asked = false
        practice.isLastRepeat = { true.also { asked = true } }
        practice.goToLoopStart()
        practice.play()
        until { asked && !player.playWhenReady }
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `a part that was made too late does not take another song's place`() {
        load(songs[0], songs[1])
        practice.attach(player)
        player.seekToNextMediaItem()
        practice.hear(Uri.parse(song(9, 10).uri), trackId = 1)
        assertEquals(songs[1].uri, player.currentMediaItem?.localConfiguration?.uri.toString())
    }

    /** Each second counts as ten, so that nothing looks skipped past, and each time a song is heard has its own start. */
    private fun countingKeeper(heard: MutableList<Hearing>): PlaybackKeeper {
        var time = 0L
        var starts = 0L
        return PlaybackKeeper(player, queues, scope, onPlayed = {}, onHeard = { heard += it }, onTick = { ticks++ }, clock = { time += 10_000; time }, now = { ++starts })
    }

    private var ticks = 0

    /** Until the keeper has noticed that music plays, however far the player has got by then. */
    private fun hearSome() {
        val before = ticks
        until { ticks > before }
    }

    @Test
    fun `hearing a part does not count the song again`() {
        val heard = ArrayList<Hearing>()
        val keeper = countingKeeper(heard)
        player.addListener(keeper)
        load(song(8, 600)) // Long enough not to end before the main thread hears that it plays.
        practice.attach(player)
        player.play()
        hearSome()
        val part = Uri.parse(song(9, 600).uri)
        practice.hear(part)
        until { player.currentMediaItem?.localConfiguration?.uri == part }
        hearSome()
        keeper.release()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, heard.map { it.startedAt }.distinct().size)
    }

    @Test
    fun `a song that is in the queue twice counts twice`() {
        val heard = ArrayList<Hearing>()
        val keeper = countingKeeper(heard)
        player.addListener(keeper)
        val song = song(8, 600)
        load(song, song)
        player.play()
        hearSome()
        player.seekToNextMediaItem()
        until { player.currentMediaItemIndex == 1 }
        hearSome()
        keeper.release()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, heard.map { it.startedAt }.distinct().size)
    }
}
