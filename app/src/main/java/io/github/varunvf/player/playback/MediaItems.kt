package io.github.varunvf.player.playback

import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import io.github.varunvf.player.data.Track

/** A song as the player sees it. Its id leads back to the library. */
fun Track.toMediaItem(stage: StageOptions? = null): MediaItem = MediaItem.Builder()
    .setMediaId(id.toString())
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
