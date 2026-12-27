package io.github.varunvf.player.playback

import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.outsideSong

private const val OUTSIDE = "outside:"

/** A song as the player sees it. Its id leads back to the library, or to its file if it's from outside. */
fun Track.toMediaItem(stage: StageOptions? = null): MediaItem = MediaItem.Builder()
    .setMediaId(if (isOutside) OUTSIDE + uri else id.toString())
    .setUri(uri)
    // Controllers in other processes drop the address above, but keep this one.
    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri.toUri()).build())
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setDurationMs(durationMs.takeIf { it > 0 })
            .setIsPlayable(true)
            .setIsBrowsable(false)
            // Takes the place of a cover in the file. Without one, the player uses that.
            .setArtworkUri(cover?.let(CoverBitmapLoader::address))
            .setExtras(stage?.toBundle())
            .build(),
    )
    .build()

/** The song this is, if it's a file from outside the library. */
fun MediaItem.outsideSong(): Track? {
    if (!mediaId.startsWith(OUTSIDE)) return null
    val about = mediaMetadata
    return outsideSong(
        uri = mediaId.removePrefix(OUTSIDE),
        title = about.title?.toString().orEmpty(),
        artist = about.artist?.toString(),
        album = about.albumTitle?.toString(),
        durationMs = about.durationMs ?: 0,
    )
}

/** A song that the player had to skip. */
data class Unplayable(val title: String, val isScore: Boolean)

/** Which of the queue's library songs is on and how far it has got, leaving out files from outside, which aren't saved. */
fun Player.placeInLibrary(): Pair<Int, Long> {
    val index = (0 until currentMediaItemIndex).count { getMediaItemAt(it).mediaId.toLongOrNull() != null }
    val isOutside = currentMediaItem?.mediaId?.toLongOrNull() == null
    return index to if (isOutside) 0L else currentPosition
}
