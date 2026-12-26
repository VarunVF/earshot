@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import io.github.varunvf.player.data.CoverLoader.CoverSize
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.formatDuration
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.playback.SleepState
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf

private enum class PlayerPane {
    Cover, Lyrics, Notes, Practice;

    /** Lyrics and notes scroll, so lines keep them apart from what's above and below. */
    val scrolls: Boolean get() = this == Lyrics || this == Notes
}

@Composable
fun NowPlayingScreen(
    vm: MainViewModel,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenScore: (Track) -> Unit,
    onOpenChords: (Track) -> Unit,
    onOpenTuner: (Track) -> Unit,
    lyricsActions: LyricsActions,
    /** Whether to start with the practice tools rather than the cover. */
    practising: Boolean = false,
) {
    val state by vm.player.state.collectAsStateWithLifecycle()
    val track by vm.currentTrack.collectAsStateWithLifecycle()
    val queues by vm.queues.collectAsStateWithLifecycle()
    var pane by rememberSaveable { mutableStateOf(if (practising) PlayerPane.Practice else PlayerPane.Cover) }
    var position by remember { mutableLongStateOf(0L) }

    val lifecycle = shownLifecycle()
    LaunchedEffect(state.mediaId, state.isPlaying) {
        while (true) {
            lifecycle.awaitShown()
            position = vm.player.position()
            delay(250)
        }
    }

    val sleep by vm.sleepTimer.state.collectAsStateWithLifecycle()
    var settingSleep by remember { mutableStateOf(false) }
    if (settingSleep) SleepTimerDialog(vm.sleepTimer) { settingSleep = false }

    BackHandler(enabled = pane != PlayerPane.Cover) { pane = PlayerPane.Cover }
    LaunchedEffect(pane) { if (pane != PlayerPane.Practice) vm.practice.close() }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    val from = queues.firstOrNull()?.name?.takeIf { it != state.title && state.outside == null }
                    Text(
                        if (from == null) "Now playing" else "Playing from $from",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(EarshotIcons.Down, contentDescription = "Back") }
                },
                actions = {
                    if (sleep != SleepState.Off) {
                        IconButton(onClick = { settingSleep = true }) {
                            Icon(EarshotIcons.Timer, contentDescription = "Sleep timer is on", tint = MaterialTheme.colorScheme.secondary)
                        }
                    }
                    track?.let { TunerButton(vm, it, onOpenTuner) }
                    // Practice, Score and Chords have buttons of their own here.
                    val menu = track?.let { songMenu(vm, it) }.orEmpty().filterNot { (label) -> label == "Practice" || label == "Score" || label == "Chords" }
                    if (state.mediaId != null) OverflowMenu(listOf<Pair<String, () -> Unit>>("Sleep timer" to { settingSleep = true }) + menu)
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
            val controls = @Composable { Controls(vm, state, track, position, pane, { pane = it }, onOpenQueue, onOpenScore, onOpenChords, onOpenTuner) }
            // Side by side when there isn't room for both on top of each other, as in landscape.
            if (maxHeight < 480.dp) {
                Row(Modifier.fillMaxSize()) {
                    Pane(vm, track, state.outside, pane, { pane = it }, { position }, onOpenScore, onOpenTuner, lyricsActions, Modifier.weight(1f).fillMaxHeight())
                    Column(
                        Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
                        verticalArrangement = Arrangement.Center,
                    ) { controls() }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Pane(vm, track, state.outside, pane, { pane = it }, { position }, onOpenScore, onOpenTuner, lyricsActions, Modifier.weight(1f).fillMaxWidth())
                    val apart = pane.scrolls && track != null
                    if (apart) PaneLine()
                    Column(Modifier.padding(start = 28.dp, end = 28.dp, top = if (apart) 14.dp else 0.dp, bottom = 16.dp)) { controls() }
                }
            }
        }
    }
}

@Composable
private fun PaneLine() = HorizontalDivider(Modifier.padding(horizontal = 28.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest)

/** The cover, or the lyrics, notes or practice tools in its place. */
@Composable
private fun Pane(
    vm: MainViewModel,
    track: Track?,
    outside: Track?,
    pane: PlayerPane,
    onPick: (PlayerPane) -> Unit,
    position: () -> Long,
    onOpenScore: (Track) -> Unit,
    onOpenTuner: (Track) -> Unit,
    lyricsActions: LyricsActions,
    modifier: Modifier,
) {
    Column(modifier) {
        if (pane == PlayerPane.Cover || track == null) {
            BoxWithConstraints(
                Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                CoverArt(track ?: outside, size = minOf(maxWidth, maxHeight), corner = 26.dp, resolution = CoverSize.Full)
            }
            return@Column
        }
        // A new song starts afresh, so the last one's lyrics don't linger while its file is read.
        val lyrics = if (pane != PlayerPane.Lyrics) null else key(track.id) {
            remember { vm.lyricsFor(track) }.collectAsStateWithLifecycle(null).value
        }
        val edge = if (pane == PlayerPane.Practice) 16.dp else 28.dp
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge - 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(pane.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterEnd) {
                if (pane == PlayerPane.Notes) AddNoteButton(vm, track, position)
                if (pane == PlayerPane.Lyrics) key(track.id) { LyricsTools(vm, track, lyrics, lyricsActions) }
            }
            IconButton(onClick = { onPick(PlayerPane.Cover) }) {
                Icon(EarshotIcons.Close, contentDescription = "Show the cover")
            }
        }
        if (pane.scrolls) {
            Spacer(Modifier.height(6.dp))
            PaneLine()
        }
        key(track.id) {
            when (pane) {
                PlayerPane.Lyrics -> LyricsPane(vm, track, lyrics, position, lyricsActions)
                PlayerPane.Practice -> PracticePane(vm, track, { onOpenScore(track) }, { onOpenTuner(track) }, position)
                else -> NotesList(vm, track, position, onSeek = vm.player::seekTo, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
    }
}

@Composable
private fun Controls(
    vm: MainViewModel,
    state: PlayerUiState,
    track: Track?,
    position: Long,
    pane: PlayerPane,
    onPick: (PlayerPane) -> Unit,
    onOpenQueue: () -> Unit,
    onOpenScore: (Track) -> Unit,
    onOpenChords: (Track) -> Unit,
    onOpenTuner: (Track) -> Unit,
) {
    val practice by vm.practice.state.collectAsStateWithLifecycle()
    val playing = state.isPlaying || practice?.countingIn == true
    val notes by remember(track?.id) { vm.notesFor(track?.id ?: 0) }.collectAsStateWithLifecycle(null)
    // Picking the pane that's open goes back to the cover.
    val toggle = { p: PlayerPane -> onPick(if (pane == p) PlayerPane.Cover else p) }

    // Practice needs the room, and has its own way to move through the song.
    if (pane == PlayerPane.Practice && state.outside == null) {
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) { MainControls(vm, playing) }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            // Moved over by its fading edge, so it lines up with the artist.
            ScrollingText(state.title.orEmpty(), MaterialTheme.typography.headlineSmall, edge = 8.dp, Modifier.offset(x = (-8).dp))
            Text(
                state.artist ?: "Unknown artist",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (track != null) TuningLine(vm, track, onOpenTuner)
        }
        if (track != null) {
            FavouriteButton(track) { vm.toggleFavourite(track) }
            NotesButton(vm, track, notes?.size, position = { vm.player.position() }, onOpen = { toggle(PlayerPane.Notes) })
        }
    }
    SeekBar(state.durationMs, position, notes.orEmpty(), onSeek = vm.player::seekTo)
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val on = MaterialTheme.colorScheme.primary
        val off = MaterialTheme.colorScheme.onSurfaceVariant
        IconButton(onClick = vm.player::toggleShuffle) {
            Icon(
                EarshotIcons.Shuffle,
                contentDescription = "Shuffle",
                tint = if (state.shuffle) on else off,
                modifier = Modifier.size(26.dp),
            )
        }
        MainControls(vm, playing)
        IconButton(onClick = vm.player::cycleRepeat) {
            Icon(
                if (state.repeatMode == Player.REPEAT_MODE_ONE) EarshotIcons.RepeatOne else EarshotIcons.Repeat,
                contentDescription = when (state.repeatMode) {
                    Player.REPEAT_MODE_ONE -> "Repeating this song"
                    Player.REPEAT_MODE_ALL -> "Repeating all"
                    else -> "Repeat off"
                },
                tint = if (state.repeatMode == Player.REPEAT_MODE_OFF) off else on,
                modifier = Modifier.size(26.dp),
            )
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        val each = Modifier.weight(1f)
        if (state.outside != null) {
            Text(
                "This file isn't in your library. For notes, lyrics and practice, add it with “Add files” in Library.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(3f).padding(end = 12.dp).align(Alignment.CenterVertically),
            )
            PlayerTool("Queue", EarshotIcons.Queue, false, onOpenQueue, each)
            return@Row
        }
        val has by remember(track?.id) { track?.let(vm::toolsFor) ?: flowOf(SongTools()) }.collectAsStateWithLifecycle(SongTools())
        PlayerTool("Lyrics", EarshotIcons.Lyrics, pane == PlayerPane.Lyrics, { toggle(PlayerPane.Lyrics) }, each, has.lyrics)
        PlayerTool("Practice", EarshotIcons.Practice, false, { toggle(PlayerPane.Practice) }, each, has.sections)
        PlayerTool("Chords", EarshotIcons.Chords, false, { track?.let(onOpenChords) }, each, has.chords)
        PlayerTool("Score", EarshotIcons.Score, false, { track?.let(onOpenScore) }, each, has.score)
        PlayerTool("Queue", EarshotIcons.Queue, false, onOpenQueue, each)
    }
}

/** Previous, play and next. */
@Composable
private fun MainControls(vm: MainViewModel, playing: Boolean) {
    IconButton(onClick = vm.player::previous) {
        Icon(EarshotIcons.Previous, contentDescription = "Previous song", modifier = Modifier.size(30.dp))
    }
    FilledIconButton(onClick = vm.player::togglePlay, modifier = Modifier.size(76.dp)) {
        Icon(
            if (playing) EarshotIcons.Pause else EarshotIcons.Play,
            contentDescription = if (playing) "Pause" else "Play",
            modifier = Modifier.size(32.dp),
        )
    }
    IconButton(onClick = vm.player::next) {
        Icon(EarshotIcons.Next, contentDescription = "Next song", modifier = Modifier.size(30.dp))
    }
}

/** Which tools already have something for a song. */
data class SongTools(val lyrics: Boolean = false, val sections: Boolean = false, val chords: Boolean = false, val score: Boolean = false)

/** Opens the tuner with the song's own strings. In the same place on every screen for playing along. */
@Composable
fun TunerButton(vm: MainViewModel, track: Track, onOpen: (Track) -> Unit) {
    val tuning by remember(track.id) { vm.tuningFor(track.id) }.collectAsStateWithLifecycle(null)
    val set = tuning?.isEmpty == false
    IconButton(onClick = { onOpen(track) }) {
        Icon(EarshotIcons.Tuner, contentDescription = "Tuner", tint = if (set) MaterialTheme.colorScheme.secondary else LocalContentColor.current)
    }
}

/** The song's tuning and capo, if it has any. */
@Composable
private fun TuningLine(vm: MainViewModel, track: Track, onOpenTuner: (Track) -> Unit) {
    val tuning by remember(track.id) { vm.tuningFor(track.id) }.collectAsStateWithLifecycle(null)
    val shown = tuning?.takeIf { !it.isEmpty } ?: return
    Text(
        "$shown",
        Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClickLabel = "Open the tuner", role = Role.Button) { onOpenTuner(track) }.padding(vertical = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.secondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** One of the small labelled buttons under the player. A dot marks one that [has] something for the song. */
@Composable
fun PlayerTool(label: String, icon: ImageVector, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, has: Boolean = false) {
    val colour = if (on) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick).semantics { if (has) stateDescription = "Added" }.padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val dot = MaterialTheme.colorScheme.secondary
        Icon(
            icon,
            contentDescription = null,
            tint = colour,
            modifier = if (!has) Modifier else Modifier.drawBehind { drawCircle(dot, 3.5.dp.toPx(), Offset(size.width + 5.dp.toPx(), 2.dp.toPx())) },
        )
        // Five of these are a tight fit on a small phone with large text.
        val style = MaterialTheme.typography.labelMedium
        Text(label, style = style, color = colour, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp))
    }
}

/**
 * The seek bar, with a dot for each timestamped note and a line for the part that repeats. The note for this
 * moment is above it. Tapping a dot goes to exactly where its note is.
 */
@Composable
fun SeekBar(durationMs: Long, position: Long, notes: List<Note>, onSeek: (Long) -> Unit) {
    var dragging by remember { mutableStateOf<Long?>(null) }
    val timed = remember(notes) { notes.filter { it.positionMs != null } }
    val colours = MaterialTheme.colorScheme

    Text(
        noteAt(timed, dragging ?: position)?.text.orEmpty(),
        style = MaterialTheme.typography.bodyMedium,
        color = colours.secondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    )
    SeekLine(durationMs, position, timed, { dragging = it }, onSeek)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        val style = MaterialTheme.typography.labelMedium
        Text(formatPosition(dragging ?: position), style = style, color = colours.onSurfaceVariant)
        Text(formatDuration(durationMs), style = style, color = colours.onSurfaceVariant)
    }
}

/** The line of a [SeekBar] by itself. [onDrag] gets where the user has dragged it to, and null once they let go. */
@Composable
fun SeekLine(durationMs: Long, position: Long, timed: List<Note>, onDrag: (Long?) -> Unit, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    var moves by remember { mutableIntStateOf(0) }
    var trackWidth by remember { mutableIntStateOf(1) }
    val duration = durationMs.coerceAtLeast(1L).toFloat()
    val seekBar = remember(duration) { SliderState(value = 0f, trackRange = 0f..duration) }
    LaunchedEffect(seekBar, position, dragging) {
        if (dragging == null) seekBar.value = position.toFloat().coerceIn(0f, duration)
    }
    val tapReach = with(LocalDensity.current) { 12.dp.toPx() }
    val colours = MaterialTheme.colorScheme
    Slider(
        state = seekBar,
        onValueChange = {
            moves++
            dragging = it
            onDrag(it.toLong())
            seekBar.value = it
        },
        onValueChangeFinished = {
            dragging?.let { at ->
                // One move means a tap, which may have been meant for a dot.
                val near = if (moves > 1) null else timed.minByOrNull { abs(it.positionMs!! - at) }?.positionMs
                onSeek(near?.takeIf { abs(it - at) / duration * trackWidth <= tapReach } ?: at.toLong())
            }
            dragging = null
            onDrag(null)
            moves = 0
        },
        modifier = modifier.semantics { contentDescription = "Position in the song" },
        thumb = { Box(Modifier.size(18.dp).background(if (isLight()) colours.primary else Color.White, CircleShape)) },
        track = { slider ->
            Canvas(Modifier.fillMaxWidth().height(18.dp).onSizeChanged { trackWidth = it.width.coerceAtLeast(1) }) {
                fun at(fraction: Float) = Offset(fraction.coerceIn(0f, 1f) * size.width, center.y)
                val thick = 5.dp.toPx()
                drawLine(colours.surfaceContainerHighest, at(0f), at(1f), thick, StrokeCap.Round)
                val now = slider.value / duration
                if (now > 0) drawLine(colours.primary, at(0f), at(now), thick, StrokeCap.Round)
                for (note in timed) {
                    val spot = at(note.positionMs!! / duration)
                    drawCircle(colours.surface, radius = 7.dp.toPx(), center = spot)
                    drawCircle(colours.secondary, radius = 5.dp.toPx(), center = spot)
                }
            }
        },
    )
}

@Composable
internal fun isLight() = MaterialTheme.colorScheme.surface.luminance() > 0.5f

private const val NOTE_SHOWN_MS = 6_000L

/** The latest note at or just before [positionMs], for as long as it takes to read. */
fun noteAt(timed: List<Note>, positionMs: Long): Note? =
    timed.lastOrNull { it.positionMs!! <= positionMs }?.takeIf { positionMs - it.positionMs!! < NOTE_SHOWN_MS }

/** Like [formatDuration], but the start of a song is 0:00 rather than unknown. */
fun formatPosition(ms: Long): String = if (ms < 1000) "0:00" else formatDuration(ms)
