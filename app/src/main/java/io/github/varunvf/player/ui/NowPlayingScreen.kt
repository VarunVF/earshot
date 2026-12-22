@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import io.github.varunvf.player.data.formatDuration
import kotlinx.coroutines.delay

@Composable
fun NowPlayingScreen(vm: MainViewModel, onBack: () -> Unit) {
    val state by vm.player.state.collectAsStateWithLifecycle()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val track = tracks.firstOrNull { it.id.toString() == state.mediaId }
    var position by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(state.mediaId, state.isPlaying) {
        while (true) {
            position = vm.player.position()
            delay(500)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Now playing") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { pad ->
        if (state.mediaId == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Nothing is playing")
            }
            return@Scaffold
        }
        Column(
            Modifier.padding(pad).fillMaxSize().padding(horizontal = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            CoverArt(
                seed = track?.album ?: state.title.orEmpty(),
                size = 320.dp,
                corner = 24.dp,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f).align(Alignment.CenterHorizontally),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        state.title.orEmpty(),
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        state.artist ?: "Unknown artist",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (track != null) {
                    IconButton(onClick = { vm.toggleFavourite(track) }) {
                        Icon(
                            if (track.favourite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = if (track.favourite) "Remove from favourites" else "Add to favourites",
                            tint = if (track.favourite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            val duration = state.durationMs.coerceAtLeast(1L).toFloat()
            val seekBar = remember(duration) { SliderState(value = 0f, trackRange = 0f..duration) }
            LaunchedEffect(seekBar, position, dragging) {
                if (dragging == null) seekBar.value = position.toFloat().coerceIn(0f, duration)
            }
            Slider(
                state = seekBar,
                onValueChange = {
                    dragging = it
                    seekBar.value = it
                },
                onValueChangeFinished = {
                    dragging?.let { vm.player.seekTo(it.toLong()) }
                    dragging = null
                },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatDuration((dragging?.toLong() ?: position)), style = MaterialTheme.typography.labelMedium)
                Text(formatDuration(state.durationMs), style = MaterialTheme.typography.labelMedium)
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val on = MaterialTheme.colorScheme.primary
                val off = MaterialTheme.colorScheme.onSurfaceVariant
                IconButton(onClick = vm.player::toggleShuffle) {
                    Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle", tint = if (state.shuffle) on else off)
                }
                IconButton(onClick = vm.player::previous) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous song", modifier = Modifier.size(32.dp))
                }
                FilledIconButton(onClick = vm.player::togglePlay, modifier = Modifier.size(72.dp)) {
                    Icon(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(36.dp),
                    )
                }
                IconButton(onClick = vm.player::next) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next song", modifier = Modifier.size(32.dp))
                }
                IconButton(onClick = vm.player::cycleRepeat) {
                    val repeatOne = state.repeatMode == Player.REPEAT_MODE_ONE
                    Icon(
                        if (repeatOne) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                        contentDescription = when (state.repeatMode) {
                            Player.REPEAT_MODE_ONE -> "Repeating this song"
                            Player.REPEAT_MODE_ALL -> "Repeating all"
                            else -> "Repeat off"
                        },
                        tint = if (state.repeatMode == Player.REPEAT_MODE_OFF) off else on,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
        }
    }
}
