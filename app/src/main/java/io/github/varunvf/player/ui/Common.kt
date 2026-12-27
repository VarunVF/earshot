package io.github.varunvf.player.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.R
import io.github.varunvf.player.data.CoverLoader.CoverSize
import io.github.varunvf.player.data.Track

object AudioPermission {
    val name: String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun granted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED
}

/** A song's cover, or one drawn from its name if it has none. Without a song, the app's icon. */
@Composable
fun CoverArt(
    track: Track?,
    size: Dp,
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
    resolution: CoverSize = CoverSize.Row,
) {
    val covers = (LocalContext.current.applicationContext as EarshotApp).covers
    val cover by produceState(track?.let { covers.cached(it, resolution) }, track?.uri, track?.sizeBytes, track?.cover, resolution) {
        value = track?.let { covers.cached(it, resolution) ?: covers.load(it, resolution) }
    }
    val bitmap = cover?.bitmap
    if (bitmap != null) {
        Image(
            remember(bitmap) { bitmap.asImageBitmap() },
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(RoundedCornerShape(corner)),
        )
        return
    }
    val shape = modifier.size(size).clip(RoundedCornerShape(corner))
    if (track?.isScoreOnly == true) {
        Box(shape.background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(EarshotIcons.Score, contentDescription = null, Modifier.size(size * 0.45f), tint = MaterialTheme.colorScheme.secondary)
        }
        return
    }
    if (track != null && cover == null) {
        Box(shape.background(MaterialTheme.colorScheme.surfaceContainer)) // Still being read.
    } else if (track != null) {
        DefaultCover(track.title, track.artist, shape)
    } else {
        val background = Brush.linearGradient(listOf(colorResource(R.color.coral), colorResource(R.color.peach)))
        Box(shape.background(background), contentAlignment = Alignment.Center) {
            // The icon's outer third is the edge that launchers cut off.
            Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.requiredSize(size * 1.5f))
        }
    }
}
