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
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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

/** A song's cover, or one drawn from its name if it has none. Without a song, a record. */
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
    if (track != null && cover == null) {
        Box(shape.background(MaterialTheme.colorScheme.surfaceContainer)) // Still being read.
    } else if (track != null) {
        DefaultCover(track.title, track.artist, shape)
    } else {
        Box(shape.background(Brush.linearGradient(listOf(recordLabel, recordRim))).drawBehind { drawRecord(recordLabel, recordRim) })
    }
}

private val recordLabel = Color(0xFFFF6B4A)
private val recordRim = Color(0xFFFFB36B)

private fun DrawScope.drawRecord(label: Color, rim: Color) {
    val r = size.minDimension * 0.39f
    val below = center + Offset(0f, r * 0.08f)
    val shadow = Brush.radialGradient(0.8f to Color.Black.copy(alpha = 0.3f), 1f to Color.Transparent, center = below, radius = r * 1.15f)
    drawCircle(shadow, radius = r * 1.15f, center = below)
    drawCircle(Color(0xFF1B1517), radius = r)
    for (groove in listOf(0.92f, 0.8f, 0.68f, 0.56f)) {
        drawCircle(Color.White.copy(alpha = 0.06f), radius = r * groove, style = Stroke(r * 0.012f))
    }
    drawCircle(rim, radius = r * 0.35f)
    drawCircle(label, radius = r * 0.29f)
    drawCircle(Color(0xFF1B1517), radius = r * 0.05f)
}
