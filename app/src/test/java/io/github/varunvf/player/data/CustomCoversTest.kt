package io.github.varunvf.player.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.CoverLoader.CoverSize
import io.github.varunvf.player.playback.CoverBitmapLoader
import io.github.varunvf.player.playback.toMediaItem
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** An image file that's wider than it is tall: [colour] in the middle, with black at the sides. */
fun picture(context: Context, colour: Int): File {
    val bitmap = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.BLACK)
    for (x in 50 until 250) for (y in 0 until 200) bitmap.setPixel(x, y, colour)
    return File(context.cacheDir, "picture$colour.png").apply {
        outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CustomCoversTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val folder = File(context.filesDir, "covers")
    private val covers = CustomCovers(context, database.trackDao(), folder)
    private val blue = Uri.fromFile(picture(context, Color.BLUE))

    @After
    fun close() = database.close()

    private fun files() = folder.list().orEmpty().toSet()

    private fun addSongs() = runBlocking { database.trackDao().insertAll(listOf(track(1), track(2))) }

    private fun assertBlue(pixel: Int) = assertTrue(
        Integer.toHexString(pixel),
        Color.blue(pixel) > 230 && Color.red(pixel) < 25 && Color.green(pixel) < 25,
    )

    @Test
    fun showsTheMiddleOfTheImage() = runBlocking {
        addSongs()
        val song = covers.set(1, blue)!!
        val shown = CoverLoader(context, covers).load(song, CoverSize.Full).bitmap!!
        assertEquals(200 to 200, shown.width to shown.height)
        for (x in listOf(3, 100, 196)) assertBlue(shown.getPixel(x, 100))

        // The lock screen and notification get it from the player.
        val address = song.toMediaItem().mediaMetadata.artworkUri!!
        assertBlue(CoverBitmapLoader(context, covers).loadBitmap(address).get().getPixel(100, 100))
    }

    @Test
    @Config(sdk = [26])
    fun readsImagesOnAndroid8() = runBlocking {
        addSongs()
        assertBlue(CoverLoader(context, covers).load(covers.set(1, blue)!!, CoverSize.Row).bitmap!!.getPixel(5, 5))
    }

    @Test
    fun keepsAnImageOnlyWhileASongUsesIt() = runBlocking {
        addSongs()
        covers.set(1, blue)
        val shared = covers.set(2, blue)!!.cover
        assertEquals(setOf(shared), files())
        // Songs that were taken out of the library can come back, so their covers stay.
        database.trackDao().setRemoved(listOf(2), 5)
        assertNull(covers.remove(1)!!.cover)
        assertEquals(setOf(shared), files())
        database.trackDao().deleteIds(listOf(2))
        covers.deleteUnused()
        assertEquals(emptySet<String>(), files())
    }

    @Test
    fun keepsTheOldCoverIfTheNewOneIsNoImage() = runBlocking {
        addSongs()
        val before = covers.set(1, blue)!!.cover
        val text = File(context.cacheDir, "text.png").apply { writeText("hello") }
        assertThrows(IOException::class.java) { runBlocking { covers.set(1, Uri.fromFile(text)) } }
        assertEquals(before, database.trackDao().get(1)!!.cover)
        assertEquals(setOf(before), files())
    }
}
