package io.github.varunvf.player.playback

import android.content.Context
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** The order that songs play in with shuffle on. The songs have no files, as the order doesn't need them. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class ShufflerTest {
    private val player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext<Context>()).build()

    init {
        player.addListener(Shuffler(player, Random(1)))
    }

    @After
    fun close() = player.release()

    private fun song(id: Int, minutes: Int = 3): MediaItem = MediaItem.Builder().setMediaId("$id").setUri("file:///$id.mp3")
        .setMediaMetadata(MediaMetadata.Builder().setDurationMs(minutes * 60_000L).build()).build()

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    /** The ids of the songs from the current one to the end, as they'd play. */
    private fun toCome(): List<Int> {
        settle()
        val timeline = player.currentTimeline
        return generateSequence(player.currentMediaItemIndex) { at ->
            timeline.getNextWindowIndex(at, player.repeatMode, player.shuffleModeEnabled).takeIf { it != C.INDEX_UNSET }
        }.map { player.getMediaItemAt(it).mediaId.toInt() }.toList()
    }

    private fun next() {
        player.seekToNextMediaItem()
        settle()
    }

    @Test
    fun `plays every song once, whichever it starts with`() {
        for (start in 0 until 12) {
            player.shuffleModeEnabled = true
            player.setMediaItems(List(12) { song(it) }, start, 0)
            assertEquals(start, toCome().first())
            assertEquals((0 until 12).toList(), toCome().sorted())
        }
        // The same goes for turning it on part of the way through.
        player.shuffleModeEnabled = false
        player.seekTo(7, 0)
        player.shuffleModeEnabled = true
        assertEquals(7, toCome().first())
        assertEquals((0 until 12).toList(), toCome().sorted())
        assertTrue(toCome() != toCome().sorted())
    }

    @Test
    fun `songs added to play next do`() {
        player.shuffleModeEnabled = true
        player.setMediaItems(List(12) { song(it) }, 4, 0)
        next()
        val before = toCome()
        player.addMediaItems(player.currentMediaItemIndex + 1, listOf(song(20), song(21, minutes = 60)))
        assertEquals(listOf(before.first(), 20, 21) + before.drop(1), toCome())
    }

    @Test
    fun `changing the queue doesn't bring back songs that were played`() {
        player.shuffleModeEnabled = true
        player.setMediaItems(List(12) { song(it) } + song(12, minutes = 60), 4, 0)
        repeat(5) { next() }
        val before = toCome()
        assertEquals(12, before.last())

        player.addMediaItems(listOf(song(20), song(21, minutes = 60)))
        assertEquals(before, toCome().filter { it < 20 })
        // The long ones are still last.
        assertEquals(listOf(12, 21), toCome().takeLast(2))

        player.moveMediaItem(0, 9)
        assertEquals(before, toCome().filter { it < 20 })

        val gone = before[2]
        player.removeMediaItem((0 until player.mediaItemCount).first { player.getMediaItemAt(it).mediaId == "$gone" })
        assertEquals(before - gone, toCome().filter { it < 20 })
    }

    @Test
    fun `picking a song further on doesn't leave out the ones before it`() {
        player.shuffleModeEnabled = true
        player.setMediaItems(List(12) { song(it) }, 4, 0)
        next()
        val before = toCome()
        val picked = before[8]
        player.seekTo(picked, 0)
        assertEquals(listOf(picked) + before.drop(1).minus(picked), toCome())
    }
}
