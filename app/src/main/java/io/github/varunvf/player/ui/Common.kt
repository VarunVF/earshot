package io.github.varunvf.player.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.varunvf.player.EarshotApp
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

private val artColours = listOf(
    Color(0xFFFF6B4A) to Color(0xFFFFB36B),
    Color(0xFF3A7BD5) to Color(0xFF6DD5ED),
    Color(0xFF7F6BD6) to Color(0xFFC9B8FF),
    Color(0xFFE8A33C) to Color(0xFFF7D86B),
    Color(0xFF2BB3A3) to Color(0xFF9BE3C9),
    Color(0xFFEF5B8B) to Color(0xFFFF9A8B),
)

/** A song's cover, or a coloured stand-in that's the same for the whole album if it has none. */
@Composable
fun CoverArt(
    track: Track?,
    size: Dp,
    modifier: Modifier = Modifier,
    corner: Dp = 8.dp,
    resolution: CoverSize = CoverSize.Row,
) {
    val covers = (LocalContext.current.applicationContext as EarshotApp).covers
    val cover by produceState(track?.let { covers.cached(it, resolution) }, track?.uri, track?.sizeBytes, resolution) {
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
    val seed = track?.album ?: track?.title.orEmpty()
    val (a, b) = artColours[Math.floorMod(seed.hashCode(), artColours.size)]
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(Brush.linearGradient(listOf(a, b))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.MusicNote,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(size * 0.45f),
        )
    }
}
