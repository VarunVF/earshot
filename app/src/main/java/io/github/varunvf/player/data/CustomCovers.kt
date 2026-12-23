package io.github.varunvf.player.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Covers the user has chosen. Earshot keeps its own copy of each image, and leaves the song's
 * file alone. A cover's name comes from what's in it, so songs with the same image share a file.
 */
class CustomCovers(
    private val context: Context,
    private val tracks: TrackDao,
    private val folder: File = File(context.filesDir, "covers"),
) {
    /** Held while a cover may be saved but not on a song yet, so that it isn't cleared away as unused. */
    private val lock = Mutex()

    /** Makes [image] the song's cover, and returns the song as it is now. Null if the song has gone. */
    suspend fun set(trackId: Long, image: Uri): Track? = change {
        val picture = read(image) ?: throw IOException("Couldn't read the image")
        tracks.setCover(trackId, save(toJpeg(square(picture))))
        tracks.get(trackId)
    }

    /** Goes back to the cover in the song's file, or the one Earshot draws. */
    suspend fun remove(trackId: Long): Track? = change {
        tracks.setCover(trackId, null)
        tracks.get(trackId)
    }

    /** Runs [block], which can [add] covers and put them on songs, then deletes any that no song uses. */
    suspend fun <T> change(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                block()
            } finally {
                val used = tracks.coversInUse().toSet()
                folder.listFiles().orEmpty().filter { it.name !in used }.forEach { it.delete() }
            }
        }
    }

    suspend fun deleteUnused() = change {}

    /** Keeps a cover from a backup and returns its name, or null if it isn't an image. Call it within [change]. */
    fun add(jpeg: ByteArray): String? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, size)
        return if (size.outWidth > 0 && size.outHeight > 0) save(jpeg) else null
    }

    /** Null if the image isn't there. */
    fun bytes(name: String): ByteArray? = runCatching { File(folder, name).readBytes() }.getOrNull()

    private fun save(jpeg: ByteArray): String {
        val name = MessageDigest.getInstance("SHA-256").digest(jpeg).joinToString("") { "%02x".format(it) } + ".jpg"
        val file = File(folder, name)
        if (file.exists()) return name
        folder.mkdirs()
        // Written under another name first, so a cover is never half there.
        val part = File(folder, "$name.part")
        part.writeBytes(jpeg)
        if (!part.renameTo(file)) throw IOException("Couldn't save the cover")
        return name
    }

    private fun toJpeg(picture: Bitmap): ByteArray =
        ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()

    /** The middle of the picture, as covers are shown. */
    private fun square(picture: Bitmap): Bitmap {
        val side = minOf(picture.width, picture.height)
        val left = (picture.width - side) / 2
        val top = (picture.height - side) / 2
        val px = minOf(side, MAX_PX)
        val result = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        Canvas(result).apply {
            drawColor(Color.WHITE) // JPEG can't be see-through.
            drawBitmap(picture, Rect(left, top, left + side, top + side), Rect(0, 0, px, px), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return result
    }

    private fun read(image: Uri): Bitmap? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decode(image) else decodeAndTurn(image)

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decode(image: Uri): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, image)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(CoverLoader.sampleSize(minOf(info.size.width, info.size.height), MAX_PX))
        }

    /** Before Android 9, photos taken with the phone on its side have to be turned by hand. */
    private fun decodeAndTurn(image: Uri): Bitmap? {
        val bytes = context.contentResolver.openInputStream(image)?.use { it.readUpTo(MAX_IMAGE_BYTES) } ?: return null
        val picture = CoverLoader.decode(bytes, MAX_PX) ?: return null
        val degrees = when (
            runCatching { ExifInterface(bytes.inputStream()) }.getOrNull()
                ?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        ) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return picture
        }
        return Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, Matrix().apply { postRotate(degrees) }, true)
    }

    private companion object {
        /** As big as the player shows covers. */
        val MAX_PX = CoverLoader.CoverSize.Full.px
        const val MAX_IMAGE_BYTES = 64 * 1024 * 1024
    }
}
