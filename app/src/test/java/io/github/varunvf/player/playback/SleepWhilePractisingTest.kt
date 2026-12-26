package io.github.varunvf.player.playback

import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.allowManyTagReads
import io.github.varunvf.player.data.track
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowPowerManager

/** The sleep timer running out in the moments when practice mode has the song waiting. */
@RunWith(AndroidJUnit4::class)
class SleepWhilePractisingTest {
    @get:Rule
    val decoders = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val app get() = ApplicationProvider.getApplicationContext<EarshotApp>()
    private lateinit var service: ServiceController<PlaybackService>

    @Before
    fun openPlayer() {
        allowManyTagReads()
        service = Robolectric.buildService(PlaybackService::class.java).create()
    }

    @After
    fun close() {
        service.destroy()
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        repeat(500) {
            ShadowLooper.idleMainLooper()
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("Still not: $what")
    }

    private fun silence(seconds: Int): File {
        val size = seconds * RATE * 2
        val bytes = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        return File(app.cacheDir, "silence.wav").apply { writeBytes(bytes.array()) }
    }

    private fun open(): Player {
        val song = track(1, uri = Uri.fromFile(silence(20)).toString(), durationMs = 20_000)
        runBlocking { app.database.trackDao().insertAll(listOf(song)) }
        val player = checkNotNull(app.livePlayer)
        player.setMediaItem(song.toMediaItem())
        player.prepare()
        waitUntil("ready") { player.duration > 0 }
        return player
    }

    private fun countIn(player: Player) {
        val coming = checkNotNull(app.practice.start())
        waitUntil("practising") { coming.isCompleted }
        app.practice.change { it.copy(bpm = 120, countInBeats = 4) }
        // There's one before each repeat too. Robolectric's speaker never gets that far.
        app.practice.play()
        waitUntil("counting in") { app.practice.state.value?.countingIn == true }
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `the music stays off when the sleep timer runs out during a count-in`() {
        val player = open()
        countIn(player)

        val awake = ShadowPowerManager.getLatestWakeLock()
        assertTrue("The phone could fall asleep before the music starts", awake.isHeld)

        app.sleepTimer.startMinutes(0)
        val until = SystemClock.uptimeMillis() + 4000
        while (SystemClock.uptimeMillis() < until) {
            ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
        assertFalse("Playing on, with the timer ${app.sleepTimer.state.value}", player.playWhenReady)
        assertEquals(SleepState.Off, app.sleepTimer.state.value)
        assertFalse(awake.isHeld)

        // Once the user starts it again, it plays.
        app.practice.play()
        ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `the music stays off when practice mode closes after the time ran out`() {
        val player = open()
        countIn(player)
        app.sleepTimer.startMinutes(0)
        app.practice.close()
        assertFalse(player.playWhenReady)
        assertEquals(SleepState.Off, app.sleepTimer.state.value)
    }

    /** The player still means to play once the last song is over, so nothing tells it to start when a song is picked. */
    @Test
    fun `a timer that ran out after the last song doesn't stop the next one`() {
        val player = open()
        val song = checkNotNull(player.currentMediaItem)
        player.play()
        player.clearMediaItems() // Ends as a queue does. Robolectric's speaker never gets through a song.
        waitUntil("over") { player.playbackState == Player.STATE_ENDED }
        assertTrue(player.playWhenReady)
        app.sleepTimer.startMinutes(0)
        player.setMediaItem(song)
        ShadowLooper.idleMainLooper()
        assertEquals(SleepState.Off, app.sleepTimer.state.value)
        assertTrue(player.playWhenReady)
    }

    private companion object {
        const val RATE = 8000
    }
}
