package io.github.varunvf.player.score

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Size
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The file is a PDF that can't be opened without its password. */
class LockedPdfException : IOException("The PDF has a password")

/** A score that Earshot can only show, a page at a time: a PDF, or pictures. */
interface ScorePages : Closeable {
    /** How big each page is. Only their shapes matter. */
    val sizes: List<Size>

    val arePictures: Boolean get() = false

    /** Null if the page can't be drawn, or the file has been closed. */
    fun draw(page: Int, widthPx: Int): Bitmap?

    companion object {
        /** Throws if it isn't a PDF that can be shown. Replaced in tests, which have no PDF reader. */
        var openPdf: (File) -> ScorePages = ::AndroidPdf

        /** Whether [start] is how a PDF begins. A few have something else before the mark. */
        fun isPdf(start: ByteArray): Boolean = String(start, Charsets.ISO_8859_1).contains("%PDF-")

        /** The most of a file that [isPdf] needs. */
        const val START_BYTES = 1024

        /** The most to draw for one page, which takes 64 MB of memory. */
        const val MOST_PIXELS = 16_000_000.0
    }
}

/** Drawn by Android itself. */
private class AndroidPdf(file: File) : ScorePages {
    private val renderer: PdfRenderer
    override val sizes: List<Size>
    private var closed = false

    init {
        val opened = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        renderer = try {
            PdfRenderer(opened)
        } catch (e: Throwable) {
            opened.close()
            throw if (e is SecurityException) LockedPdfException() else e
        }
        try {
            sizes = List(renderer.pageCount) { i -> renderer.openPage(i).use { Size(it.width.coerceAtLeast(1), it.height.coerceAtLeast(1)) } }
            if (sizes.isEmpty()) throw IOException("The PDF has no pages")
        } catch (e: Throwable) {
            renderer.close()
            throw e
        }
    }

    /** Android can only have one page open at a time. */
    @Synchronized
    override fun draw(page: Int, widthPx: Int): Bitmap? {
        if (closed || page !in sizes.indices || widthPx <= 0) return null
        val shape = sizes[page].height.toDouble() / sizes[page].width
        val width = widthPx.toDouble().coerceAtMost(sqrt(ScorePages.MOST_PIXELS / shape))
        val picture = Bitmap.createBitmap(width.roundToInt().coerceAtLeast(1), (width * shape).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        // Pages don't come with their paper.
        picture.eraseColor(Color.WHITE)
        renderer.openPage(page).use { it.render(picture, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        return picture
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        renderer.close()
    }
}
