package io.github.varunvf.player.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * Reads a picture the right way up. [sample] is given its width and height, and says how many pixels to make into one,
 * as [CoverLoader.sampleSize] does. Null or an exception if it can't be read.
 */
fun readPicture(context: Context, image: Uri, sample: (Int, Int) -> Int): Bitmap? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decode(context, image, sample) else decodeAndTurn(context, image, sample)

/** Whether Android can show the file as a picture. */
fun isPicture(context: Context, file: Uri): Boolean = runCatching {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(file)?.use { BitmapFactory.decodeStream(it, null, options) }
    options.outWidth > 0 && options.outHeight > 0
}.getOrDefault(false)

@RequiresApi(Build.VERSION_CODES.P)
private fun decode(context: Context, image: Uri, sample: (Int, Int) -> Int): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, image)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSampleSize(sample(info.size.width, info.size.height))
    }

/** Before Android 9, photos taken with the phone on its side have to be turned by hand. */
private fun decodeAndTurn(context: Context, image: Uri, sample: (Int, Int) -> Int): Bitmap? {
    val bytes = context.contentResolver.openInputStream(image)?.use { it.readUpTo(MAX_PICTURE_BYTES) } ?: return null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    options.inSampleSize = sample(options.outWidth, options.outHeight)
    options.inJustDecodeBounds = false
    val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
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

private const val MAX_PICTURE_BYTES = 64 * 1024 * 1024
