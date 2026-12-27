package io.github.varunvf.player.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reads the covers the user has chosen and the ones in song files, and remembers them while the app is open. */
class CoverLoader(private val context: Context, private val custom: CustomCovers) {
    /** Small covers for lists, and big ones for the player. */
    enum class CoverSize(val px: Int) { Row(160), Full(1080) }

    /** What's known about a song's cover. A null [bitmap] means it has none. */
    class Cover(val bitmap: Bitmap?)

    private data class Key(val uri: String, val sizeBytes: Long, val custom: String?, val size: CoverSize)

    private val cache = object : LruCache<Key, Cover>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: Key, value: Cover) = 200 + (value.bitmap?.allocationByteCount ?: 0)
    }

    /** Few at a time, so scrolling fast through a long list doesn't read dozens of files at once. */
    private val readers = Dispatchers.IO.limitedParallelism(3)

    /** Null if it hasn't been read yet. */
    fun cached(track: Track, size: CoverSize): Cover? = cache[key(track, size)]

    suspend fun load(track: Track, size: CoverSize): Cover {
        cached(track, size)?.let { return it }
        if ((track.isMissing || track.isScoreOnly) && track.cover == null) return Cover(null)
        return withContext(readers) {
            cached(track, size) ?: Cover(chosen(track, size) ?: read(track, size)).also { cache.put(key(track, size), it) }
        }
    }

    private fun key(track: Track, size: CoverSize) = Key(track.uri, track.sizeBytes, track.cover, size)

    private fun chosen(track: Track, size: CoverSize): Bitmap? =
        track.cover?.let(custom::bytes)?.let { runCatching { decode(it, size.px) }.getOrNull() }

    private fun read(track: Track, size: CoverSize): Bitmap? = when (size) {
        // Android keeps small covers ready, and also finds images saved next to the songs.
        CoverSize.Row -> thumbnail(track, size) ?: embedded(track, size)
        CoverSize.Full -> embedded(track, size) ?: thumbnail(track, size)
    }

    private fun thumbnail(track: Track, size: CoverSize): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || track.source != SOURCE_MEDIASTORE) return null
        return runCatching {
            context.contentResolver.loadThumbnail(track.uri.toUri(), Size(size.px, size.px), null)
        }.getOrNull()
    }

    private fun embedded(track: Track, size: CoverSize): Bitmap? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, track.uri.toUri())
            retriever.embeddedPicture?.let { decode(it, size.px) }
        } finally {
            retriever.release()
        }
    }.getOrNull()

    companion object {
        /** Decodes a picture at roughly the size needed. Covers can be several thousand pixels wide. */
        fun decode(bytes: ByteArray, wantedPx: Int): Bitmap? {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            options.inSampleSize = sampleSize(minOf(options.outWidth, options.outHeight), wantedPx)
            options.inJustDecodeBounds = false
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }

        /** The biggest power of two that still leaves at least [wantedPx]. */
        fun sampleSize(actualPx: Int, wantedPx: Int): Int {
            var sample = 1
            while (actualPx / (sample * 2) >= wantedPx) sample *= 2
            return sample
        }
    }
}
