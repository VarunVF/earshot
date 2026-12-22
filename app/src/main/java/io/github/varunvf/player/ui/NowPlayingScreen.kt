@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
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
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import io.github.varunvf.player.data.CoverLoader.CoverSize
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.formatDuration
import io.github.varunvf.player.playback.PlayerUiState
import kotlinx.coroutines.delay

private enum class PlayerPane(val label: String) { Cover("Cover"), Lyrics("Lyrics"), Notes("Notes"), Practice("Practice") }

@Composable
fun NowPlayingScreen(vm: MainViewModel, onBack: () -> Unit, onOpenQueue: () -> Unit) {
    val state by vm.player.state.collectAsStateWithLifecycle()
    val track by vm.currentTrack.collectAsStateWithLifecycle()
    var pane by rememberSaveable { mutableStateOf(PlayerPane.Cover) }
    var position by remember { mutableLongStateOf(0L) }

    LaunchedEffect(state.mediaId, state.isPlaying) {
        while (true) {
            position = vm.player.position()
            delay(250)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Now playing") },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    SleepTimerButton(vm.sleepTimer)
                    IconButton(onClick = onOpenQueue) {
                        Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Queue")
                    }
                    track?.let { OverflowMenu(songMenu(vm, it)) }
                },
            )
        },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        if (state.mediaId == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Nothing is playing")
            }
            return@Scaffold
        }
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
            // Side by side when there isn't room for both on top of each other, as in landscape.
            if (maxHeight < 480.dp) {
                Row(Modifier.fillMaxSize()) {
                    PanePicker(vm, track, pane, { pane = it }, { position }, Modifier.weight(1f).fillMaxHeight())
                    Column(
                        Modifier.weight(1f).fillMaxHeight().padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.Center,
                    ) { Controls(vm, state, track, position) }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    PanePicker(vm, track, pane, { pane = it }, { position }, Modifier.weight(1f).fillMaxWidth())
                    Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 8.dp, bottom = 20.dp)) {
                        Controls(vm, state, track, position)
                    }
                }
            }
        }
    }
}

/** The cover, lyrics, notes or practice tools, with tabs to switch between them. */
@Composable
private fun PanePicker(
    vm: MainViewModel,
    track: Track?,
    pane: PlayerPane,
    onPick: (PlayerPane) -> Unit,
    position: () -> Long,
    modifier: Modifier,
) {
    Column(modifier) {
        SecondaryTabRow(selectedTabIndex = pane.ordinal) {
            for (p in PlayerPane.entries) {
                Tab(
                    selected = p == pane,
                    onClick = { onPick(p) },
                    text = { Text(p.label) },
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        when {
            pane == PlayerPane.Cover || track == null -> BoxWithConstraints(
                Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                CoverArt(track, size = minOf(maxWidth, maxHeight), corner = 24.dp, resolution = CoverSize.Full)
            }
            // A new song starts afresh, so the last one's lyrics don't linger while its file is read.
            else -> key(track.id) {
                when (pane) {
                    PlayerPane.Lyrics -> LyricsPane(vm, track, position)
                    PlayerPane.Practice -> PracticePane(vm, track, position)
                    else -> NotesList(vm, track, position = position, onSeek = vm.player::seekTo)
                }
            }
        }
    }
}

@Composable
private fun Controls(vm: MainViewModel, state: PlayerUiState, track: Track?, position: Long) {
    val practice by vm.practice.state.collectAsStateWithLifecycle()
    val countingIn = practice?.countingIn == true
    val notes by remember(track?.id) { vm.notesFor(track?.id ?: 0) }.collectAsStateWithLifecycle(emptyList())

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                state.title.orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                state.artist ?: "Unknown artist",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (track != null) FavouriteButton(track) { vm.toggleFavourite(track) }
    }
    val loop = practice?.practice?.let { p ->
        if (p.loopStartMs == null && p.loopEndMs == null) null else (p.loopStartMs ?: 0)..(p.loopEndMs ?: state.durationMs)
    }
    SeekBar(state.durationMs, position, notes, onSeek = vm.player::seekTo, loop = loop)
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
                if (state.isPlaying || countingIn) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (state.isPlaying || countingIn) "Pause" else "Play",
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
}

/** The seek bar, with a dot for each timestamped note, a line for the part that repeats, and the note for this moment under it. */
@Composable
fun SeekBar(durationMs: Long, position: Long, notes: List<Note>, onSeek: (Long) -> Unit, loop: LongRange? = null) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = durationMs.coerceAtLeast(1L).toFloat()
    val seekBar = remember(duration) { SliderState(value = 0f, trackRange = 0f..duration) }
    LaunchedEffect(seekBar, position, dragging) {
        if (dragging == null) seekBar.value = position.toFloat().coerceIn(0f, duration)
    }
    val timed = remember(notes) { notes.filter { it.positionMs != null } }
    val dot = MaterialTheme.colorScheme.secondary
    val line = MaterialTheme.colorScheme.primary

    Text(
        noteAt(timed, dragging?.toLong() ?: position)?.text.orEmpty(),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.secondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
    Slider(
        state = seekBar,
        onValueChange = {
            dragging = it
            seekBar.value = it
        },
        onValueChangeFinished = {
            dragging?.let { onSeek(it.toLong()) }
            dragging = null
        },
    )
    if ((timed.isNotEmpty() || loop != null) && durationMs > 0) {
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            fun at(ms: Long) = Offset((ms / duration).coerceIn(0f, 1f) * size.width, size.height / 2)
            if (loop != null) {
                drawLine(line, at(loop.first), at(loop.last), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            }
            for (note in timed) {
                drawCircle(dot, radius = 3.dp.toPx(), center = at(note.positionMs!!))
            }
        }
    } else {
        Spacer(Modifier.height(6.dp))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatPosition(dragging?.toLong() ?: position), style = MaterialTheme.typography.labelMedium)
        Text(formatDuration(durationMs), style = MaterialTheme.typography.labelMedium)
    }
}

private const val NOTE_SHOWN_MS = 6_000L

/** The latest note at or just before [positionMs], for as long as it takes to read. */
fun noteAt(timed: List<Note>, positionMs: Long): Note? =
    timed.lastOrNull { it.positionMs!! <= positionMs }?.takeIf { positionMs - it.positionMs!! < NOTE_SHOWN_MS }

/** Like [formatDuration], but the start of a song is 0:00 rather than unknown. */
fun formatPosition(ms: Long): String = if (ms < 1000) "0:00" else formatDuration(ms)
