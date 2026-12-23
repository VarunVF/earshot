package io.github.varunvf.player.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.varunvf.player.playback.PracticeController
import io.github.varunvf.player.playback.SongClock
import io.github.varunvf.player.score.CursorAt
import io.github.varunvf.player.score.Hearing
import io.github.varunvf.player.score.Notation
import io.github.varunvf.player.score.ScoreTiming
import io.github.varunvf.player.score.SheetColours
import io.github.varunvf.player.score.SheetLayout
import kotlinx.coroutines.delay

/** A tab or score that follows the song being practised. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScoreScreen(vm: MainViewModel, onBack: () -> Unit, scores: ScoreViewModel = viewModel()) {
    val track by vm.currentTrack.collectAsStateWithLifecycle()
    val practice by vm.practice.state.collectAsStateWithLifecycle()
    val song = track
    // Practice mode ends when the next song starts, and this is for the song that was practised.
    val over = song == null || practice == null
    val shown = remember { mutableStateOf(false) }
    val back = {
        scores.hear(Hearing.Recording)
        onBack()
    }
    BackHandler { back() }
    LaunchedEffect(over) { if (over && shown.value) back() else if (!over) shown.value = true }
    if (song == null) return
    LaunchedEffect(song.id) { scores.open(song) }

    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // File managers don't know these types, so allow any and check the contents.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) scores.add(uri) }
    val choose = { pick.launch(arrayOf("*/*")) }
    var liningUp by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(scores.message) {
        scores.message?.let { snackbar.showSnackbar(it) }
        scores.message = null
    }

    val sheet = scores.sheet
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = back) { Icon(EarshotIcons.Back, contentDescription = "Back") } },
                actions = {
                    if (sheet != null) {
                        OverflowMenu(listOf("Line up with the song" to { liningUp = true }, "Use another file" to choose, "Remove this score" to scores::remove))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { if (sheet != null) ScoreControls(vm, scores, liningUp) { liningUp = false } },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            when {
                !scores.opened -> Unit
                sheet == null -> NoScore(choose)
                else -> {
                    Choices(scores)
                    val made = scores.making
                    if (made != null) LinearProgressIndicator({ made }, Modifier.fillMaxWidth()) else if (scores.listening) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Page(vm, scores)
                }
            }
        }
    }
}

@Composable
private fun NoScore(onChoose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Follow a tab or score as the song plays", style = MaterialTheme.typography.titleMedium)
        Text("Guitar Pro, MusicXML, or a tab in a text file", color = MaterialTheme.colorScheme.onSurfaceVariant)
        MainButton("Choose a file", onChoose)
    }
}

/** Which instrument, how it's written, and what to hear. */
@Composable
private fun Choices(scores: ScoreViewModel) {
    val sheet = scores.sheet ?: return
    val part = sheet.parts[scores.part]
    val partName = part.name.ifEmpty { "Part ${part.index + 1}" }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Choice(partName, sheet.parts.map { it.name.ifEmpty { "Part ${it.index + 1}" } to { scores.pickPart(it.index) } }, "Instrument")
        if (part.hasTab) {
            Choice(label(scores.notation), Notation.entries.map { label(it) to { scores.pickNotation(it) } }, "Notation")
        }
        val hearings = listOf(Hearing.Recording to "The recording", Hearing.Part to "Just $partName", Hearing.Others to "All but $partName")
        Choice(
            "Hear: ${hearings.first { it.first == scores.hearing }.second.replaceFirstChar(Char::lowercase)}",
            hearings.filter { it.first != Hearing.Others || sheet.parts.size > 1 }.map { (what, name) -> name to { scores.hear(what) } },
            "Hear",
            on = scores.hearing != Hearing.Recording,
        )
    }
}

private fun label(notation: Notation) = when (notation) {
    Notation.Tab -> "Tab"
    Notation.Both -> "Tab and notes"
    Notation.Notes -> "Notes"
}

@Composable
private fun Choice(shown: String, items: List<Pair<String, () -> Unit>>, description: String, on: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = on,
            onClick = { open = true },
            label = { Text(shown, maxLines = 1) },
            trailingIcon = { Icon(EarshotIcons.Down, contentDescription = null) },
            modifier = Modifier.semantics { contentDescription = "$description: $shown" },
        )
        DropdownMenu(open, onDismissRequest = { open = false }) {
            for ((name, action) in items) DropdownMenuItem(text = { Text(name) }, onClick = { open = false; action() })
        }
    }
}

/** The score itself. It turns its own pages, and tapping a bar goes there. */
@Composable
private fun Page(vm: MainViewModel, scores: ScoreViewModel) {
    val colours = MaterialTheme.colorScheme.run { SheetColours(onSurface.toArgb(), outline.toArgb(), onSurfaceVariant.toArgb()) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        val density = LocalDensity.current.density
        val width = constraints.maxWidth
        LaunchedEffect(width, density, colours) { scores.setPage(width, density, colours) }
        val layout = scores.layout
        val timing = scores.timing
        if (layout == null || timing == null || layout.width != width) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
            return@BoxWithConstraints
        }
        val player by vm.player.state.collectAsStateWithLifecycle()
        val practice by vm.practice.state.collectAsStateWithLifecycle()
        val cursor = cursor(vm, layout, timing, player.isPlaying, practice?.speed ?: 100)
        val list = rememberLazyListState()
        TurnPages(list, layout, cursor)
        val loop = practice?.practice?.let { p ->
            val from = p.loopStartMs
            val to = p.loopEndMs
            if (from == null || to == null) null else timing.barsIn(from, to)
        }
        val looped = loop?.map { timing.bars[it].bar }?.toSet().orEmpty()
        val on = MaterialTheme.colorScheme.primary
        val mine = MaterialTheme.colorScheme.secondary
        LazyColumn(Modifier.fillMaxSize().semantics { contentDescription = "Score" }, list) {
            itemsIndexed(layout.pieces, key = { _, piece -> piece.id }) { index, piece ->
                val below = layout.pieces.getOrNull(index + 1)?.y ?: layout.height
                val image by produceState<Bitmap?>(null, layout, piece.id) { value = scores.draw(layout, piece) }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(with(LocalDensity.current) { (below - piece.y).toDp() })
                        .pointerInput(layout, timing) {
                            detectTapGestures { at ->
                                layout.barAt(at.x, at.y + piece.y)?.let { bar -> onBar(vm, timing, bar) }
                            }
                        }
                        .drawBehind {
                            for (bar in looped) {
                                val box = layout.boxes[bar] ?: continue
                                if (box.bottom < piece.y || box.top > below) continue
                                drawRect(mine, Offset(box.left.toFloat(), box.top.toFloat() - piece.y), Size((box.right - box.left).toFloat(), (box.bottom - box.top).toFloat()), alpha = 0.14f)
                            }
                            image?.let { drawImage(it.asImageBitmap(), Offset(piece.x.toFloat(), 0f)) }
                            val at = cursor.value ?: return@drawBehind
                            if (at.bottom < piece.y || at.top > below) return@drawBehind
                            val thick = 3.dp.toPx()
                            drawRoundRect(on, Offset(at.x - thick / 2, at.top - piece.y), Size(thick, at.bottom - at.top), CornerRadius(thick / 2), alpha = 0.85f)
                        },
                )
            }
        }
    }
}

/** Goes to a bar. In a repeat, it's the time through that's nearest to where the song is. */
private fun onBar(vm: MainViewModel, timing: ScoreTiming, bar: Int) {
    val now = vm.exactPosition().toDouble()
    val start = timing.bars.filter { it.bar == bar }.map { timing.songMs(it.startMs) }.minByOrNull { kotlin.math.abs(it - now) } ?: return
    vm.player.seekTo(start.toLong().coerceAtLeast(0))
}

/** The bars in a loop, as they're played. Loops are in whole milliseconds, so their ends can be just past a bar's. */
private fun ScoreTiming.barsIn(startMs: Long, endMs: Long): IntRange = barAt(startMs + LOOSE_MS).let { it..barAt(endMs - LOOSE_MS).coerceAtLeast(it) }

/** Where the line is. Only read it while drawing or in a derived state, as it changes all the time. */
@Composable
private fun cursor(vm: MainViewModel, layout: SheetLayout, timing: ScoreTiming, playing: Boolean, speed: Int): State<CursorAt?> {
    val at = remember(layout) { mutableStateOf(layout.cursor(timing.scoreMs(vm.exactPosition().toDouble()))) }
    LaunchedEffect(layout, timing, playing, speed) {
        val clock = SongClock()
        while (playing) withFrameMillis {
            at.value = layout.cursor(timing.scoreMs(clock.read(vm.exactPosition(), SystemClock.uptimeMillis(), speed).toDouble()))
        }
        // It can still be moved while it's paused.
        while (true) {
            at.value = layout.cursor(timing.scoreMs(vm.exactPosition().toDouble()))
            delay(PAUSED_MS)
        }
    }
    return at
}

/** Keeps the line being played near the top, with what's next in view. */
@Composable
private fun TurnPages(list: LazyListState, layout: SheetLayout, cursor: State<CursorAt?>) {
    val top by remember(layout) { derivedStateOf { cursor.value?.top } }
    LaunchedEffect(layout, top) {
        val at = top ?: return@LaunchedEffect
        // Leaves the page alone while the user is looking around.
        if (list.isScrollInProgress) return@LaunchedEffect
        val piece = layout.pieces.indexOfLast { it.y <= at }.coerceAtLeast(0)
        val y = at.toInt() - layout.pieces[piece].y
        list.animateScrollToItem(piece, y - list.layoutInfo.viewportSize.height / 5)
    }
}

@Composable
private fun ScoreControls(vm: MainViewModel, scores: ScoreViewModel, liningUp: Boolean, onDone: () -> Unit) {
    val player by vm.player.state.collectAsStateWithLifecycle()
    val state by vm.practice.state.collectAsStateWithLifecycle()
    val practice = state?.practice ?: return
    val timing = scores.timing ?: return
    val change = vm.practice::change
    Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (liningUp) LiningUp(vm, scores, timing, onDone)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledIconButton(onClick = vm.player::togglePlay) {
                val playing = player.isPlaying || state?.countingIn == true
                Icon(if (playing) EarshotIcons.Pause else EarshotIcons.Play, contentDescription = if (playing) "Pause" else "Play")
            }
            StepButton("Speed", more = false, enabled = practice.speed > PracticeController.SPEEDS.first) { change { it.copy(speed = it.speed - SPEED_STEP) } }
            Text("${state?.speed}%", style = MaterialTheme.typography.labelLarge)
            StepButton("Speed", more = true, enabled = practice.speed < PracticeController.SPEEDS.last) { change { it.copy(speed = it.speed + SPEED_STEP) } }
            Box(Modifier.weight(1f))
            /** Loops from the start of one bar to the end of another, counting bars as they're played. */
            fun loop(from: Int, to: Int) {
                val start = timing.songMs(timing.bars[from].startMs).toLong().coerceAtLeast(0)
                val end = timing.songMs(timing.bars[to].endMs).toLong()
                change { it.withParts(listOf(start..end)) }
            }
            val start = practice.loopStartMs
            val end = practice.loopEndMs
            if (start == null || end == null) {
                TextButton(onClick = { timing.barAt(vm.exactPosition().toDouble()).let { loop(it, it) } }) { Text("Loop this bar") }
            } else {
                val looped = timing.barsIn(start, end)
                val from = looped.first
                val to = looped.last
                StepButton("Bars in the loop", more = false, enabled = to > from) { loop(from, to - 1) }
                Text(if (to == from) "1 bar" else "${to - from + 1} bars", style = MaterialTheme.typography.labelLarge)
                StepButton("Bars in the loop", more = true, enabled = to < timing.bars.lastIndex) { loop(from, to + 1) }
                IconButton(onClick = { change { it.withParts(emptyList()) } }) { Icon(EarshotIcons.Close, contentDescription = "Stop looping") }
            }
        }
    }
}

/** For when Earshot can't match the score to the song by itself, or gets it wrong. */
@Composable
private fun LiningUp(vm: MainViewModel, scores: ScoreViewModel, timing: ScoreTiming, onDone: () -> Unit) {
    var bar by rememberSaveable { mutableIntStateOf(1) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Line up with the song", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = onDone) { Text("Done") }
    }
    TextButton(onClick = scores::listen, enabled = !scores.listening) { Text(if (scores.listening) "Listening…" else "Let Earshot find it") }
    Text("Or tap as a bar starts. Two bars far apart are enough for a steady song.", style = MaterialTheme.typography.bodySmall, color = quiet)
    Stepper("Bar", bar, 1..timing.bars.size, { bar = (bar + it).coerceIn(1, timing.bars.size) }, { bar = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { scores.markBar(bar - 1, vm.exactPosition().toDouble()) }) { Text("Bar $bar starts now") }
        TextButton(onClick = { scores.shift(-NUDGE_MS) }) { Text("Earlier") }
        TextButton(onClick = { scores.shift(NUDGE_MS) }) { Text("Later") }
    }
}

private const val SPEED_STEP = 5
private const val LOOSE_MS = 20.0
private const val PAUSED_MS = 100L
private const val NUDGE_MS = 20.0
