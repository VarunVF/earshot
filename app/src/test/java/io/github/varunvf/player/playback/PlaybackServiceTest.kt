package io.github.varunvf.player.playback

import android.content.ComponentName
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.outsideSong
import io.github.varunvf.player.data.track
import io.github.varunvf.player.score.CHORD_TAB
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock

/** Plays through the real service, connected to the way the screens connect to it. */
@RunWith(AndroidJUnit4::class)
class PlaybackServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var connection: PlayerConnection
    private val songs = listOf(track(1, "Tide", "Kavi"), track(2, "Harbour", "Kavi"), track(3, "Lune", "Mira"))

    @Before
    fun connect() {
        runBlocking { app.database.trackDao().insertAll(songs) }
        startService()
        connection = PlayerConnection(app, app.queues, app.practice, app.scope)
        val ready = app.scope.async { connection.awaitConnection() }
        waitUntil("connected") { ready.isCompleted }
    }

    private fun startService() {
        service = Robolectric.buildService(PlaybackService::class.java).create()
        val name = ComponentName(app, PlaybackService::class.java)
        val binder = service.get().onBind(Intent(MediaLibraryService.SERVICE_INTERFACE).setComponent(name))
        shadowOf(app).setComponentNameAndServiceForBindService(name, binder)
    }

    @After
    fun close() {
        connection.release()
        service.destroy()
    }

    private fun waitUntil(what: String, seconds: Int = 4, condition: () -> Boolean) {
        repeat(seconds * 50) {
            ShadowLooper.idleMainLooper()
            if (condition()) return
            Thread.sleep(20)
        }
        throw AssertionError("Still not: $what. State: ${connection.state.value}")
    }

    @Test
    fun playsTheSongThatWasTapped() {
        // The last one, because these songs have no files and the player skips past those it can't open.
        connection.playTracks(songs, 2, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" && app.livePlayer?.playWhenReady == true }
        assertEquals(listOf(1L, 2L, 3L), connection.queue.value)
        assertEquals(songs[2].uri, app.livePlayer?.currentMediaItem?.localConfiguration?.uri.toString())

        connection.toggleShuffle()
        waitUntil("shuffling") { app.livePlayer?.shuffleModeEnabled == true }
    }

    @Test
    fun `plays a score that has no recording`() {
        val added = app.scope.async { app.loneScores.add(CHORD_TAB, "C chord").track }
        waitUntil("added") { added.isCompleted }
        val score = runBlocking { added.await() }
        connection.playTracks(listOf(score), 0, "Scores")
        // Making the sound takes a while on a busy computer.
        waitUntil("ready to play", seconds = 30) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(20)) // The player looks again after a moment, if the sound wasn't there yet.
            app.livePlayer?.run { playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED } == true
        }
        val duration = checkNotNull(app.livePlayer).duration
        assertTrue("$duration ms", duration >= score.durationMs)
    }

    @Test
    fun `closes with the app once the queue is over`() {
        connection.playTracks(songs, 2, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" && app.livePlayer?.playWhenReady == true }
        app.livePlayer?.stop() // As after a song that it couldn't play. At the end of the queue it still means to play, too.
        service.get().onTaskRemoved(null)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
    }

    /** Closing the app lets go of the player, and opening it again connects anew. */
    @Test
    fun showsWhatIsPlayingWhenTheAppIsOpenedAgain() {
        connection.playTracks(songs, 2, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" && app.livePlayer?.playWhenReady == true }
        connection.release()
        ShadowLooper.idleMainLooper()

        connection = PlayerConnection(app, app.queues, app.practice, app.scope)
        val ready = app.scope.async { connection.awaitConnection() }
        waitUntil("connected again") { ready.isCompleted }
        assertEquals("3", connection.state.value.mediaId)
        assertEquals("Lune", connection.state.value.title)
        assertEquals(listOf(1L, 2L, 3L), connection.queue.value)
    }

    private fun silence(ms: Long): File {
        val size = (ms * 8).toInt()
        val wav = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(8_000).putInt(8_000).putShort(1).putShort(8)
            .put("data".toByteArray()).putInt(size)
        while (wav.hasRemaining()) wav.put(0x80.toByte())
        return File.createTempFile("silence", ".wav", app.cacheDir).apply { writeBytes(wav.array()) }
    }

    /** As when Android has brought the library to a new phone, where a scan has yet to find the songs. */
    @Test
    fun keepsAQueuesPlaceUntilItsSongsAreFound() {
        val dao = app.database.queueDao()
        connection.release()
        service.destroy()
        // Without blocking, as the service may still be writing down the queue's place, which needs this thread to finish.
        val saved = app.scope.async {
            songs.forEach { app.database.trackDao().releaseUri(it.id) }
            val queue = checkNotNull(app.queues.start("All songs", asNew = false))
            app.queues.changeTracks(queue, listOf(1, 2, 3))
            app.queues.savePlace(queue, 1, 61_000, shuffle = false, repeatMode = Player.REPEAT_MODE_OFF)
            // A headset's button would start a player that can't play anything.
            app.queues.hasSomethingToPlay()
        }
        waitUntil("the queue is saved") { saved.isCompleted }
        assertEquals(false, runBlocking { saved.await() })
        startService()
        connection = PlayerConnection(app, app.queues, app.practice, app.scope)
        waitUntil("the queue is back") { connection.queue.value.size == 3 }
        repeat(25) { ShadowLooper.idleMainLooper(); Thread.sleep(20) }
        assertEquals("Harbour" to 61_000L, connection.state.value.title to connection.position())

        // Files that can be opened, or the player would skip past the song.
        val found = songs.map { it.copy(uri = Uri.fromFile(silence(it.durationMs)).toString()) }
        connection.useFoundFiles(found)
        val player = app.livePlayer!!
        waitUntil("using the files") { (0..2).all { player.getMediaItemAt(it).localConfiguration?.uri.toString() == found[it].uri } }
        assertEquals(1 to 61_000L, player.currentMediaItemIndex to player.currentPosition)
        assertEquals(1 to 61_000L, runBlocking { dao.lastUsed() }?.let { it.currentIndex to it.positionMs })
    }

    @Test
    fun showsNewDetailsWithoutStartingTheSongAgain() {
        connection.playTracks(songs, 2, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" && app.livePlayer?.playWhenReady == true }
        val moves = mutableListOf<Int>()
        app.livePlayer!!.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { moves += reason }
        })
        connection.showChanges(songs[2].copy(title = "Moon", artist = null))
        connection.showChanges(songs[0].copy(title = "Tide 2"))
        waitUntil("showing Moon") { connection.state.value.title == "Moon" && app.livePlayer?.getMediaItemAt(0)?.mediaMetadata?.title == "Tide 2" }
        assertEquals(emptyList<Int>(), moves)
        assertEquals(songs[2].uri, app.livePlayer?.currentMediaItem?.localConfiguration?.uri.toString())
        assertEquals(true, app.livePlayer?.playWhenReady)
    }

    /** Going back to the recording would start it from the beginning. */
    @Test
    fun `new details leave what's heard in the recording's place`() {
        val song = songs[2].copy(uri = Uri.fromFile(silence(5_000)).toString())
        val part = Uri.fromFile(silence(5_000))
        connection.playTracks(listOf(song), 0, "Lune")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" }
        app.practice.hear(part, song.id)
        waitUntil("hearing the part") { app.livePlayer?.currentMediaItem?.localConfiguration?.uri == part && app.livePlayer?.mediaItemCount == 1 }
        connection.pause()
        waitUntil("pausing") { app.livePlayer?.playWhenReady == false }
        app.livePlayer!!.seekTo(700)
        connection.showChanges(song.copy(title = "Moon"))
        waitUntil("showing Moon") { connection.state.value.title == "Moon" }
        assertEquals(part to 700L, app.livePlayer!!.run { currentMediaItem?.localConfiguration?.uri to currentPosition })
        app.practice.hear(null)
        assertEquals(song.uri to "Moon", app.livePlayer!!.currentMediaItem!!.run { localConfiguration?.uri.toString() to mediaMetadata.title })
    }

    @Test
    fun takesEveryCopyOfARemovedSongOutOfThePlayer() {
        connection.playTracks(listOf(songs[0], songs[1], songs[0], songs[0], songs[2]), 4, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" }
        connection.removeSongs(setOf(1L))
        waitUntil("only the others left") { connection.queue.value == listOf(2L, 3L) && connection.state.value.title == "Lune" }

        connection.removeSongs(setOf(2L, 3L))
        waitUntil("nothing left") { connection.queue.value.isEmpty() && connection.state.value.mediaId == null }
    }

    @Test
    fun showsANewCoverWithoutChangingTheQueue() {
        connection.playTracks(listOf(songs[2], songs[0], songs[2]), 2, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" }
        fun covers() = app.livePlayer!!.let { p -> (0 until p.mediaItemCount).map { p.getMediaItemAt(it).mediaMetadata.artworkUri } }
        val address = CoverBitmapLoader.address("sea.jpg")

        connection.showChanges(songs[2].copy(cover = "sea.jpg"))
        waitUntil("showing it") { covers() == listOf(address, null, address) }
        assertEquals(address, app.livePlayer?.mediaMetadata?.artworkUri)
        assertEquals(2, app.livePlayer?.currentMediaItemIndex)
        assertEquals(songs[2].uri, app.livePlayer?.currentMediaItem?.localConfiguration?.uri.toString())

        connection.showChanges(songs[2])
        waitUntil("back to usual") { covers() == listOf(null, null, null) }
    }

    @Test
    fun keepsTheQueueWhileAFileFromOutsidePlays() {
        connection.playTracks(songs, 2, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" && app.livePlayer?.playWhenReady == true }
        val file = outsideSong("content://files/7", "Take 3", "Me")
        connection.playOutside(file)
        waitUntil("playing Take 3") { connection.state.value.outside == file && app.livePlayer?.playWhenReady == true }
        assertEquals("content://files/7", app.livePlayer?.currentMediaItem?.localConfiguration?.uri.toString())
        assertEquals(listOf(PlayerConnection.OUTSIDE_ID), connection.queue.value)
        app.livePlayer?.pause() // Which writes down the queue's place, if there is one.
        waitUntil("paused") { app.livePlayer?.playWhenReady == false }
        val saved = runBlocking { app.queues.peekLastUsed() }!!
        assertEquals("All songs", saved.queue.name)
        assertEquals(listOf(1L, 2L, 3L), saved.tracks.map { it.id })
        assertEquals(2, saved.queue.currentIndex)

        connection.switchQueue(saved.queue.id)
        waitUntil("back to Lune") { connection.state.value.title == "Lune" && connection.queue.value.size == 3 }
        assertEquals(null, connection.queuedFile.value)
    }

    @Test
    fun savesSongsQueuedAfterAFileFromOutsideInAQueueOfTheirOwn() {
        connection.playTracks(songs, 2, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" }
        connection.playOutside(outsideSong("content://files/7", "Take 3"))
        waitUntil("playing Take 3") { connection.state.value.outside != null }
        connection.enqueue(songs.take(2), next = false)
        waitUntil("queued") { connection.queue.value == listOf(PlayerConnection.OUTSIDE_ID, 1L, 2L) }
        waitUntil("saved") { runBlocking { app.queues.peekLastUsed() }?.tracks?.map { it.id } == listOf(1L, 2L) }
        connection.skipTo(2)
        waitUntil("playing Harbour") { connection.state.value.title == "Harbour" }
        app.livePlayer?.pause()
        waitUntil("place saved") { runBlocking { app.queues.peekLastUsed() }?.queue?.currentIndex == 1 }
        assertEquals(2, runBlocking { app.database.queueDao().getAll() }.size)
    }

    /** Makes every change to the queues fail, as it does when the phone is full. */
    private fun setFull(full: Boolean) {
        val db = app.database.openHelper.writableDatabase
        for (table in listOf("queues", "queue_entries")) for (change in listOf("INSERT", "UPDATE", "DELETE")) {
            val name = "full_${table}_$change"
            db.execSQL(
                if (full) "CREATE TRIGGER $name BEFORE $change ON $table BEGIN SELECT RAISE(ABORT, 'full'); END"
                else "DROP TRIGGER $name",
            )
        }
    }

    private fun savedSongs(queue: Long) = runBlocking { app.database.queueDao().songIds(queue) }

    @Test
    fun playsWhatIsPickedWhenThePhoneIsFull() {
        connection.playTracks(songs, 2, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" }
        connection.moveInQueue(0, 1) // Makes it a queue of the user's own.
        val own = app.queues.activeId!!
        waitUntil("saved") { savedSongs(own) == listOf(2L, 1L, 3L) && runBlocking { app.database.queueDao().get(own) }!!.edited }

        setFull(true)
        connection.playTracks(songs.take(1), 0, "Tide")
        waitUntil("playing Tide") { connection.state.value.title == "Tide" && connection.queue.value == listOf(1L) }
        connection.enqueue(songs.drop(2), next = false)
        waitUntil("queued") { connection.queue.value == listOf(1L, 3L) }
        connection.moveInQueue(0, 1)
        waitUntil("moved") { connection.queue.value == listOf(3L, 1L) }

        // Once there's room, the user's own queue is still as it was, and what's playing gets one too.
        setFull(false)
        connection.toggleShuffle()
        waitUntil("shuffling") { app.livePlayer?.shuffleModeEnabled == true }
        connection.enqueue(songs.subList(1, 2), next = false)
        waitUntil("saved") { app.queues.activeId?.let { it != own && savedSongs(it) == listOf(3L, 1L, 2L) } == true }
        assertEquals(listOf(2L, 1L, 3L), savedSongs(own))
    }

    @Test
    fun switchesQueuesWhenThePhoneIsFull() {
        connection.playTracks(songs, 2, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" }
        val first = app.queues.activeId!!
        waitUntil("saved") { savedSongs(first) == listOf(1L, 2L, 3L) }
        connection.playTracks(songs.take(1), 0, "Tide", asNew = true)
        waitUntil("playing Tide") { connection.state.value.title == "Tide" }

        setFull(true)
        connection.switchQueue(first)
        waitUntil("back to the first") { connection.queue.value == listOf(1L, 2L, 3L) }
        val file = outsideSong("content://files/7", "Take 3")
        connection.playOutside(file)
        waitUntil("playing Take 3") { connection.state.value.outside == file }
    }

    /** The songs couldn't be written down, and then there's room again just as something else takes over. */
    @Test
    fun savesTheSongsOfAQueueThatIsLeft() {
        connection.playTracks(songs, 2, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" }
        val queue = app.queues.activeId!!
        waitUntil("saved") { savedSongs(queue) == listOf(1L, 2L, 3L) }
        app.livePlayer?.pause()
        setFull(true)
        connection.removeFromQueue(0)
        waitUntil("removed") { connection.queue.value == listOf(2L, 3L) }
        repeat(10) { ShadowLooper.idleMainLooper(); Thread.sleep(20) } // The saves that fail.
        assertEquals(listOf(1L, 2L, 3L), savedSongs(queue))
        setFull(false)
        connection.playOutside(outsideSong("content://files/7", "Take 3"))
        waitUntil("playing Take 3") { connection.state.value.outside != null }
        assertEquals(listOf(2L, 3L), savedSongs(queue))
        assertEquals(1, runBlocking { app.database.queueDao().get(queue) }?.currentIndex)
    }

    /** As the heart in the notification does. */
    @Test
    fun lovesTheSongThatIsPlaying() {
        connection.playTracks(songs.take(1), 0, "All songs")
        waitUntil("playing Tide") { connection.state.value.title == "Tide" }
        val name = ComponentName(app, PlaybackService::class.java)
        val future = MediaController.Builder(app, SessionToken(app, name)).buildAsync()
        waitUntil("connected") { future.isDone }
        val answer = future.get().sendCustomCommand(SessionCommand("io.github.varunvf.player.TOGGLE_FAVOURITE", Bundle.EMPTY), Bundle.EMPTY)
        waitUntil("answered") { answer.isDone }
        assertEquals(SessionResult.RESULT_SUCCESS, answer.get().resultCode)
        assertEquals(true, runBlocking { app.database.trackDao().get(1) }?.favourite)
        future.get().release()
    }

    /** As with the play button on a headset, or in the notification area. */
    @Test
    fun carriesOnWithShuffleAndRepeatAfterItWasClosed() {
        connection.playTracks(songs, 2, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" && app.livePlayer?.playWhenReady == true }
        connection.toggleShuffle()
        connection.cycleRepeat()
        waitUntil("shuffling and repeating") { app.livePlayer?.run { shuffleModeEnabled && repeatMode == Player.REPEAT_MODE_ALL } == true }
        app.livePlayer?.pause()
        waitUntil("saved") { runBlocking { app.queues.peekLastUsed() }?.queue?.run { shuffle && repeatMode == Player.REPEAT_MODE_ALL } == true }
        connection.release()
        service.destroy()

        startService()
        val name = ComponentName(app, PlaybackService::class.java)
        val future = MediaController.Builder(app, SessionToken(app, name)).buildAsync()
        waitUntil("connected") { future.isDone }
        future.get().play()
        waitUntil("carrying on") { app.livePlayer?.mediaItemCount == 3 }
        assertEquals(true, app.livePlayer?.shuffleModeEnabled)
        assertEquals(Player.REPEAT_MODE_ALL, app.livePlayer?.repeatMode)
        future.get().release()
    }

    @Test
    fun `says which song it had to skip`() {
        val skipped = ArrayList<Unplayable>()
        val listening = app.scope.launch(Dispatchers.Main) { app.unplayable.collect(skipped::add) }
        connection.playTracks(songs, 0, "All songs")
        waitUntil("skipping the first song") {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1)) // The player tries a few times first.
            Unplayable(songs.first().title, isScore = false) in skipped
        }
        listening.cancel()
    }

    @Test
    fun `unplugging the headphones ends the wait before a loop`() {
        connection.playTracks(songs, 2, "All songs")
        waitUntil("playing Lune") { connection.state.value.title == "Lune" }
        runBlocking { app.database.practiceDao().save(Practice(3, bpm = 40, bpmChosen = true, countInBeats = 8)) }
        app.practice.start()
        waitUntil("practising") { app.practice.state.value != null }
        app.livePlayer?.pause()
        app.practice.play()
        assertEquals(true, app.practice.state.value?.countingIn)
        app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        waitUntil("the count-in to stop") { app.practice.state.value?.countingIn == false }
    }

    /** Changing a song's details puts it in the queue anew, which shouldn't make it a song for stage mode. */
    @Test
    fun `a long song carries on where it stopped after its details change`() {
        val long = songs[2].copy(durationMs = 60 * 60_000)
        connection.playTracks(listOf(songs[0], long), 0, "All songs")
        waitUntil("two songs") { connection.queue.value.size == 2 }
        connection.showChanges(long.copy(title = "Moon"))
        waitUntil("the new title") { app.livePlayer?.getMediaItemAt(1)?.mediaMetadata?.title == "Moon" }
        // These songs have no files, so the player skips to the long one and gives up there. Going back before that would
        // have it skip again.
        waitUntil("giving up") {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1)) // The player tries a few times first.
            app.livePlayer?.run { currentMediaItemIndex == 1 && playbackState == Player.STATE_IDLE } == true
        }
        app.livePlayer?.seekTo(0, 0)
        // Waits for its turn after anything that the player is still writing down.
        val saved = app.scope.async { app.queues.saveResumePoint(3, 600_000, long.durationMs) }
        waitUntil("the place it stopped at") { saved.isCompleted }
        app.livePlayer?.seekTo(1, 0)
        waitUntil("carrying on") { (app.livePlayer?.currentPosition ?: 0) >= 600_000 }
    }

    @Test
    fun `songs on stage start where the setlist says`() {
        val long = songs[2].copy(durationMs = 60 * 60_000)
        runBlocking { app.database.queueDao().saveResumePoint(3, 600_000) }
        app.onStage.value = true
        // The queue from last time doesn't know that it was for stage mode.
        connection.playTracks(listOf(songs[0], long), 0, "All songs")
        waitUntil("two songs") { connection.queue.value.size == 2 }
        connection.skipTo(1)
        waitUntil("the long song") { app.livePlayer?.currentMediaItemIndex == 1 }
        repeat(20) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        app.onStage.value = false
        assertTrue((app.livePlayer?.currentPosition ?: 0) < 600_000)
    }
}
