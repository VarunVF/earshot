package io.github.varunvf.player.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WaveformLoaderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val whole = ByteArray(WaveformLoader.BARS) { 50 }

    /** Reads half of the song, and the rest once it's allowed to [finish]. */
    private inner class HalfwayLoader(private val works: Boolean = true) : WaveformLoader(context) {
        val started = CompletableDeferred<Unit>()
        val finish = CountDownLatch(1)
        var decoded = 0

        override fun decode(track: Track, withPitches: Boolean, onProgress: (ByteArray) -> Unit, checkActive: () -> Unit): Map<String, ByteArray>? {
            decoded++
            started.complete(Unit)
            onProgress(whole.copyOf(200))
            check(finish.await(5, TimeUnit.SECONDS))
            return if (works) mapOf(SHAPES to whole, ONSETS to byteArrayOf(1, 2, 3)) else null
        }
    }

    private fun isHalf(shape: SongShape) = shape is SongShape.Reading && shape.levels.size == 200

    @Test
    fun showsTheShapeWhileItsBeingRead() = runBlocking {
        withTimeout(10_000) {
            val loader = HalfwayLoader()
            val song = track(1, durationMs = 60_000)
            // Finding the beats is what reads the song, and the shape follows along.
            val onsets = async { loader.onsets(song) }
            loader.started.await()
            loader.shape(song).first(::isHalf)
            // Another song has nothing to show until its turn.
            val other = loader.shape(track(2, durationMs = 60_000)).first() as SongShape.Reading
            assertEquals(0, other.levels.size)

            val rest = async { loader.shape(song).toList() }
            loader.finish.countDown()
            assertArrayEquals(whole, (rest.await().last() as SongShape.Whole).levels)
            assertEquals(3, onsets.await()?.strengths?.size)
            assertEquals(1, loader.decoded)
            // The next time, it's there straight away.
            assertTrue(loader.shape(song).toList().single() is SongShape.Whole)
            assertTrue(WaveformLoader(context).shape(song).toList().single() is SongShape.Whole)
        }
    }

    @Test
    fun saysWhenTheresNoShape() = runBlocking {
        val loader = HalfwayLoader(works = false).apply { finish.countDown() }
        assertEquals(SongShape.TooLong, loader.shape(track(3, durationMs = 21 * 60_000)).toList().single())
        assertEquals(SongShape.Unreadable, loader.shape(track(4, durationMs = 60_000)).toList().last())
        assertEquals(SongShape.Unreadable, loader.shape(track(5, durationMs = 0)).toList().last())
    }
}
