package io.github.varunvf.player.score

import android.content.Context
import android.media.ExifInterface
import android.net.Uri
import android.util.Size
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.AppDatabase
import io.github.varunvf.player.data.track
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PicturePagesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val folder = File(context.filesDir, "test-scores")
    private val shelf = ScoreShelf(context, database.scoreDao(), database.tuningDao(), folder)
    private val song = track(1, "Harbour Steps", "Earshot")

    @After
    fun close() = database.close()

    @Test
    fun `keeps screenshots as they are, in order`() = runBlocking {
        database.trackDao().insertAll(listOf(song))
        val one = FakePictures.file(context, "one", 900, 200)
        val two = FakePictures.file(context, "two", 900, 300)
        shelf.add(song, listOf(two, one))
        val pages = (shelf.open(song) as OpenPages).pages as PicturePages
        assertEquals(listOf(Size(900, 300), Size(900, 200)), pages.sizes)
        assertArrayEquals(File(one.path!!).readBytes(), pages.bytes(1))
        // Smaller for a small space, but never less than it needs.
        assertTrue(pages.draw(0, 300)!!.width in 300..600)
        assertEquals(900, pages.draw(0, 5000)!!.width)
        pages.close()
        assertNull(pages.draw(0, 300))
    }

    @Test
    fun `makes photos smaller, turns them the right way up and forgets where they were taken`() {
        val photo = FakePictures.file(context, "photo", 4000, 3000, jpeg = true)
        ExifInterface(photo.path!!).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, "6")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "12/1,30/1,0/1")
            saveAttributes()
        }
        val kept = PicturePages.read(context, photo)
        val exif = ExifInterface(kept.inputStream())
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        val width = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
        val height = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
        assertTrue("$width by $height", height > width && width * height in 5_900_000..6_100_000)
    }

    @Test
    fun `several files have to be pictures`() {
        runBlocking { database.trackDao().insertAll(listOf(song)) }
        val text = File(context.cacheDir, "tab.txt").apply { writeText("e|--0--|") }
        assertThrows(NotAllPicturesException::class.java) {
            runBlocking { shelf.add(song, listOf(FakePictures.file(context, "one", 90, 20), Uri.fromFile(text))) }
        }
        assertEquals(0, folder.list().orEmpty().size)
    }
}
