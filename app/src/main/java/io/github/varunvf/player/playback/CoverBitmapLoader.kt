package io.github.varunvf.player.playback

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.varunvf.player.data.CustomCovers
import java.io.IOException

/** Finds the covers the user has chosen, for the notification, lock screen and car. */
@OptIn(UnstableApi::class)
class CoverBitmapLoader(
    context: Context,
    private val covers: CustomCovers,
    private val usual: BitmapLoader = DataSourceBitmapLoader.Builder(context).build(),
) : BitmapLoader by usual {
    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        if (uri.scheme != SCHEME) return usual.loadBitmap(uri)
        val image = covers.bytes(uri.schemeSpecificPart) ?: return Futures.immediateFailedFuture(IOException("No such cover"))
        return usual.decodeBitmap(image)
    }

    companion object {
        private const val SCHEME = "earshot-cover"

        /** Only means something to Earshot. Other apps are given the picture itself. */
        fun address(cover: String): Uri = Uri.fromParts(SCHEME, cover, null)
    }
}
