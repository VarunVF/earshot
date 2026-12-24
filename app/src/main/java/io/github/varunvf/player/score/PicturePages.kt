package io.github.varunvf.player.score

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.util.Size
import io.github.varunvf.player.data.CoverLoader
import io.github.varunvf.player.data.readPicture
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Pictures that go with a song, such as screenshots of a tab. They're kept in a zip file, in order, and each is a page. */
class PicturePages(file: File) : ScorePages {
    private val zip = ZipFile(file)
    private val entries: List<ZipEntry>
    override val sizes: List<Size>
    override val arePictures get() = true
    private var closed = false

    init {
        try {
            entries = generateSequence(0) { it + 1 }.map { zip.getEntry("$it") }.takeWhile { it != null }.filterNotNull().toList()
            sizes = entries.map { entry ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
                if (options.outWidth <= 0 || options.outHeight <= 0) throw IOException("One of the pictures is damaged")
                Size(options.outWidth, options.outHeight)
            }
            if (sizes.isEmpty()) throw IOException("There are no pictures")
        } catch (e: Throwable) {
            zip.close()
            throw e
        }
    }

    /** Never bigger than the picture is, as that wouldn't show any more of it. */
    @Synchronized
    override fun draw(page: Int, widthPx: Int): Bitmap? {
        if (closed || page !in sizes.indices || widthPx <= 0) return null
        val size = sizes[page]
        val options = BitmapFactory.Options().apply {
            inSampleSize = maxOf(CoverLoader.sampleSize(size.width, widthPx), sampleFor(size.width, size.height, ScorePages.MOST_PIXELS))
        }
        return zip.getInputStream(entries[page]).use { BitmapFactory.decodeStream(it, null, options) }
    }

    /** The picture as it's kept. */
    @Synchronized
    fun bytes(page: Int): ByteArray = zip.getInputStream(entries[page]).use { it.readBytes() }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        zip.close()
    }

    companion object {
        /** Enough to read a whole page of music by. Photos from a phone are often many times as big. */
        private const val KEPT_PIXELS = 6_000_000.0

        /** Screenshots of tabs are mostly smaller than this. They're kept as they are, which leaves them sharp. */
        private const val SMALL_BYTES = 1_000_000

        /** Pictures are compressed already. */
        fun write(pictures: Sequence<ByteArray>, out: OutputStream) = ZipOutputStream(out).run {
            setLevel(0)
            pictures.forEachIndexed { i, picture ->
                putNextEntry(ZipEntry("$i").apply { time = 0 })
                write(picture)
                closeEntry()
            }
            finish()
        }

        /**
         * A picture to keep: the right way up, no bigger than it needs to be, and without what a photo says about where
         * it was taken. Throws if it isn't one.
         */
        fun read(context: Context, uri: Uri): ByteArray {
            small(context, uri)?.let { return it }
            val picture = readPicture(context, uri) { w, h -> sampleFor(w, h, KEPT_PIXELS * 4) } ?: throw IOException("Couldn't read the picture")
            val scale = sqrt(KEPT_PIXELS / (picture.width.toDouble() * picture.height)).coerceAtMost(1.0)
            val width = (picture.width * scale).roundToInt().coerceAtLeast(1)
            val height = (picture.height * scale).roundToInt().coerceAtLeast(1)
            val kept = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            Canvas(kept).apply {
                drawColor(Color.WHITE) // JPEG can't be see-through.
                drawBitmap(picture, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            return ByteArrayOutputStream().also { kept.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        }

        private fun small(context: Context, uri: Uri): ByteArray? {
            val bytes = context.contentResolver.openInputStream(uri)?.use { file ->
                val start = ByteArray(SMALL_BYTES + 1)
                var size = 0
                while (size < start.size) {
                    val n = file.read(start, size, start.size - size)
                    if (n < 0) break
                    size += n
                }
                if (size > SMALL_BYTES) null else start.copyOf(size)
            } ?: return null
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (options.outMimeType != "image/png" || options.outWidth.toDouble() * options.outHeight > KEPT_PIXELS) return null
            // Half a file would otherwise only be found out when it's shown.
            options.inJustDecodeBounds = false
            return bytes.takeIf { BitmapFactory.decodeByteArray(it, 0, it.size, options) != null }
        }

        /** The smallest power of two that brings a picture down to [most] pixels. */
        private fun sampleFor(width: Int, height: Int, most: Double): Int {
            var sample = 1
            while (width.toDouble() / sample * height / sample > most) sample *= 2
            return sample
        }
    }
}
