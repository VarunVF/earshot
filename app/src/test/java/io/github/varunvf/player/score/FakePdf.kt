package io.github.varunvf.player.score

import android.content.Context
import android.graphics.Bitmap
import android.util.Size
import java.io.File
import java.io.IOException

/** Stands in for Android's PDF reader, which only phones have. The file says how many pages it has. */
class FakePdf(file: File) : ScorePages {
    override val sizes: List<Size>
    var closed = false

    init {
        val pages = file.bufferedReader().use { it.readLine() }.substringAfter("%PDF-pages ", "").trim().toIntOrNull() ?: throw IOException("Damaged")
        sizes = List(pages) { Size(595, 842) }
    }

    override fun draw(page: Int, widthPx: Int): Bitmap? =
        if (closed) null else Bitmap.createBitmap(widthPx, widthPx * 842 / 595, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }

    override fun close() {
        closed = true
    }

    companion object {
        fun use() {
            ScorePages.openPdf = ::FakePdf
        }

        fun file(context: Context, name: String, pages: Int, padding: Int = 0) =
            File(context.cacheDir, "$name.pdf").apply { writeBytes("%PDF-pages $pages\n$name\n".toByteArray() + ByteArray(padding)) }
    }
}
