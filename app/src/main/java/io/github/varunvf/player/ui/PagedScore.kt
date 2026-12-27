package io.github.varunvf.player.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.SettingsStore
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.playback.PracticeController
import io.github.varunvf.player.score.PageTurn
import io.github.varunvf.player.score.PageTurns
import io.github.varunvf.player.score.ScorePages
import io.github.varunvf.player.score.Spread
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Which page of a PDF, or which picture, is open. It follows the song once its turns are set, and can be turned by hand as well. */
@Stable
class PagePlace(val pages: ScorePages, looking: Int?) {
    val count = pages.sizes.size

    /** How many times as wide as it's high a page is. */
    fun shape(page: Int): Float = pages.sizes[page].let { it.width.toFloat() / it.height }

    /** Where the song is, or null if no turns have been set. */
    var playing by mutableStateOf<PageTurns.Shown?>(null)

    /** The page that the user turned to. It stays until the song turns the page. */
    var looking by mutableStateOf(looking)
    val page: Int get() = (looking ?: playing?.page ?: 0).coerceIn(0, count - 1)
    val next: Int? get() = if (looking != null || playing == null) (page + 1).takeIf { it < count } else playing?.next?.takeIf { it < count }

    /** Whether the user has turned away from where the song is. */
    val isAway: Boolean get() = playing.let { it != null && it.page != page }

    fun turnTo(page: Int) {
        looking = page.coerceIn(0, count - 1)
    }
}

@Composable
fun rememberPagePlace(vm: MainViewModel, scores: ScoreViewModel, pages: ScorePages, song: Track, settingTurns: Boolean): PagePlace {
    var kept by rememberSaveable(song.id) { mutableIntStateOf(-1) }
    val practice by vm.practice.state.collectAsStateWithLifecycle()
    val early by vm.turnEarlyMs.collectAsStateWithLifecycle()
    val turns = scores.turns
    val speed = practice?.speed ?: 100
    val parts = practice?.practice.repeated()
    // While the turns are being set, pages turn just when the user says.
    val ahead = if (settingTurns) 0L else early * speed / 100L
    fun now() = turns.shown(vm.exactPosition(), ahead, parts, song.durationMs)
    val place = remember(pages) { PagePlace(pages, kept.takeIf { it >= 0 }).apply { playing = now() } }
    LaunchedEffect(place) { snapshotFlow { place.looking }.collect { kept = it ?: -1 } }
    val lifecycle = shownLifecycle()
    LaunchedEffect(place, turns, parts, ahead) {
        while (true) {
            lifecycle.awaitShown()
            val now = now()
            val before = place.playing
            if (before != null && now?.turn != before.turn) place.looking = null
            place.playing = now
            delay(LOOK_EVERY_MS)
        }
    }
    return place
}

/** The parts of the song that repeat, or nothing if all of it is played. */
private fun Practice?.repeated(): List<LongRange> {
    val start = this?.loopStartMs
    val end = this?.loopEndMs
    if (this == null || start == null && end == null) return emptyList()
    return PracticeController.joined(partList).ifEmpty { listOf((start ?: 0)..(end ?: Long.MAX_VALUE)) }
}

/** Turns pages by hand. */
@Composable
fun PageButtons(place: PagePlace, settingTurns: Boolean, modifier: Modifier = Modifier, onSetTurns: () -> Unit) {
    if (place.count < 2) return
    var typing by rememberSaveable { mutableStateOf(false) }
    Row(modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { place.turnTo(place.page - 1) }, enabled = place.page > 0) { Icon(EarshotIcons.Back, contentDescription = "Previous page") }
        TypedValue("Page", "${place.page + 1} of ${place.count}", Modifier.widthIn(min = 72.dp)) { typing = true }
        IconButton(onClick = { place.turnTo(place.page + 1) }, enabled = place.page < place.count - 1) { Icon(EarshotIcons.Forward, contentDescription = "Next page") }
        Spacer(Modifier.weight(1f, fill = false))
        when {
            place.isAway -> TextButton(onClick = { place.looking = null }) { Text("Back to the song", maxLines = 1) }
            place.playing == null && !settingTurns -> TextButton(onClick = onSetTurns) { Text("Set page turns", maxLines = 1) }
        }
    }
    if (typing) NumberDialog("Page", place.page + 1, 1..place.count, "", { place.turnTo(it - 1) }) { typing = false }
}

/** How far the user has zoomed in on a page, and where to. */
@Stable
private class Zoom(by: Float = 1f, x: Float = 0f, y: Float = 0f) {
    var by by mutableFloatStateOf(by)
    var x by mutableFloatStateOf(x)
    var y by mutableFloatStateOf(y)
    val isIn: Boolean get() = by > 1f

    /** Zooms in a space of [size], where what's between the fingers stays there. */
    fun change(centre: Offset, times: Float, move: Offset, size: Size) {
        val before = by
        by = (by * times).coerceIn(1f, MOST_ZOOM)
        val fromX = centre.x - size.width / 2
        val fromY = centre.y - size.height / 2
        val mostX = size.width * (by - 1) / 2
        val mostY = size.height * (by - 1) / 2
        x = (fromX - (fromX - x) * by / before + move.x).coerceIn(-mostX, mostX)
        y = (fromY - (fromY - y) * by / before + move.y).coerceIn(-mostY, mostY)
    }

    companion object {
        val Saver = listSaver<Zoom, Float>({ listOf(it.by, it.x, it.y) }, { Zoom(it[0], it[1], it[2]) })
    }
}

/** Where a page goes, and how wide it is. */
private class Fit(val width: Float, val two: Boolean, val tall: Boolean)

/**
 * One page, or two side by side where there's room. Tap or swipe to turn, and pinch to look closer. Wide pictures are
 * stacked instead.
 */
@Composable
fun PageView(vm: MainViewModel, scores: ScoreViewModel, place: PagePlace, settingTurns: Boolean) = BoxWithConstraints(Modifier.fillMaxSize().padding(4.dp).clipToBounds()) {
    val high = constraints.maxHeight.toFloat()
    val broad = constraints.maxWidth.toFloat()
    val density = LocalDensity.current
    val gap = with(density) { 8.dp.toPx() }
    fun fit(page: Int): Fit {
        val shape = place.shape(page)
        val alone = minOf(broad, high * shape)
        val paired = minOf((broad - gap) / 2, high * shape)
        val two = place.count > 1 && paired >= with(density) { LEAST_PAIRED.toPx() } && paired >= alone * 0.75f
        // On a phone on its side, a whole page would be too small to read. It fills the width there, and moves up as it's played.
        val tall = !two && alone < broad * 0.6f
        return Fit(if (two) paired else if (tall) broad else alone, two, tall)
    }

    val zoom = rememberSaveable(saver = Zoom.Saver) { Zoom() }
    val pinch = rememberTransformableState { centre, by, move, _ -> zoom.change(centre, by, move, Size(broad, high)) }
    // Drawn again once the fingers stop, as every size takes a moment.
    var sharpness by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(Unit) {
        snapshotFlow { zoom.by }.collectLatest {
            delay(SETTLE_MS)
            sharpness = SHARPNESSES.first { step -> step >= it }
        }
    }
    val pinched = Modifier.fillMaxSize().transformable(pinch, canPan = { zoom.isIn })
    val zoomed = Modifier.graphicsLayer { scaleX = zoom.by; scaleY = zoom.by; translationX = zoom.x; translationY = zoom.y }

    // Goes by the screen, as the space for pages gets smaller while their turns are being set.
    val screen = with(density) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val stacked = remember(place, broad, screen) {
        place.pages.arePictures && place.count > 1 && List(place.count, place::shape).sorted()[place.count / 2] * screen >= broad * LEAST_STACKED
    }
    if (stacked) {
        Box(pinched.then(zoomed)) {
            PictureStack(scores, place, broad, high, sharpness, canScroll = !zoom.isIn) { if (settingTurns) place.turnTo(it) else place.goTo(it, vm, scores) }
        }
        return@BoxWithConstraints
    }

    val page = place.page
    val fit = fit(page)
    val two = fit.two
    val tall = fit.tall
    val scroll = rememberScrollState()
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(scroll) { scroll.interactionSource.interactions.collect { if (it is DragInteraction.Start) held = true } }
    LaunchedEffect(page, tall, place.playing?.turn) {
        held = false
        if (tall) scroll.scrollTo(0)
        snapshotFlow { place.playing?.through to scroll.maxValue }.collect { (through, most) ->
            if (!tall || held || place.isAway || through == null || most == 0 || most == Int.MAX_VALUE) return@collect
            // Keeps what's being played above the middle.
            scroll.scrollTo((through * (most + high) - high * 0.35f).roundToInt().coerceIn(0, most))
        }
    }

    var spread by remember(place) { mutableStateOf(Spread(null, null)) }
    val shown = remember(spread, page, place.next, two) { if (two) spread.turn(page, place.next).filled(page) else Spread(page, null) }
    LaunchedEffect(shown) { spread = shown }
    val px = (fit.width * sharpness).roundToInt()
    // The next page is drawn in advance, so that turning to it takes no time.
    val next = place.next
    val nextPx = if (two || next == null) px else (fit(next).width * sharpness).roundToInt()
    LaunchedEffect(place, next, nextPx) { if (next != null) scores.drawPage(next, nextPx) }

    val current by rememberUpdatedState(place)
    Box(
        pinched
            .pointerInput(Unit) {
                detectTapGestures { at -> if (at.x < size.width / 3f) current.turnTo(current.page - 1) else if (at.x > size.width * 2 / 3f) current.turnTo(current.page + 1) }
            }
            .pointerInput(zoom.isIn) {
                if (zoom.isIn) return@pointerInput
                var moved = 0f
                detectHorizontalDragGestures(
                    onDragStart = { moved = 0f },
                    onDragEnd = { if (abs(moved) > 48.dp.toPx()) current.turnTo(current.page + if (moved < 0) 1 else -1) },
                ) { _, by -> moved += by }
            }
            .then(zoomed)
            .then(if (tall) Modifier.verticalScroll(scroll) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (two) {
                val mark = MaterialTheme.colorScheme.primary
                Side(scores, place, shown.left, fit.width, px, mark.takeIf { shown.onLeft }, shown.onLeft)
                Side(scores, place, shown.right, fit.width, px, mark.takeIf { !shown.onLeft }, !shown.onLeft)
            } else {
                Side(scores, place, page, fit.width, px)
            }
        }
    }
}

/** At the end of the music the other side keeps the page before, rather than nothing. */
private fun Spread.filled(page: Int): Spread = when {
    left == null && page > 0 -> copy(left = page - 1)
    right == null && page > 0 -> copy(left = page - 1, right = page, onLeft = false)
    else -> this
}

/** A page [width] pixels wide, drawn at [px], with a line around it if there's a [mark]. */
@Composable
fun Side(scores: ScoreViewModel, place: PagePlace, page: Int?, width: Float, px: Int, mark: Color? = null, playing: Boolean = false, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val size = with(density) { modifier.size(width.toDp(), (width / place.shape(page ?: place.page)).toDp()) }
    if (page == null) {
        Spacer(size)
        return
    }
    key(place, page) {
        val picture by produceState(scores.drawnPage(page, px), px) { value = scores.drawPage(page, px) ?: value }
        Box(
            size
                .background(Color.White)
                .then(if (mark != null) Modifier.border(2.dp, mark) else Modifier)
                .semantics { contentDescription = "Page ${page + 1} of the score" + if (playing) ", playing" else "" },
        ) {
            picture?.let { Image(it.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        }
    }
}

/** Loops what's on the page. */
@Composable
fun LoopedPage(vm: MainViewModel, turns: PageTurns, song: Track, practice: Practice, arePictures: Boolean) {
    val change = vm.practice::change
    if (practice.loopStartMs != null || practice.loopEndMs != null) {
        TextButton(onClick = { change { it.withParts(emptyList()) } }) { Text("Stop looping") }
    } else if (!turns.isEmpty) {
        TextButton(
            onClick = {
                val on = turns.at(vm.exactPosition())
                val end = turns.turns.getOrNull(on + 1)?.songMs ?: song.durationMs
                change { it.withParts(listOf(turns.turns[on].songMs..end)) }
            },
        ) { Text(if (arePictures) "Loop picture" else "Loop this page") }
    }
}

/** For saying when each page comes up: by tapping along with the song, or by typing the times. */
@Composable
fun SetTurns(vm: MainViewModel, scores: ScoreViewModel, place: PagePlace, wide: Boolean, onDone: () -> Unit) {
    val turns = scores.turns
    var picked by rememberSaveable { mutableStateOf<Int?>(null) }
    // The next page, or back to the first one for a repeat.
    val page = (picked ?: ((place.playing?.page ?: 0) + 1)).let { if (it < place.count) it else 0 }
    var undo by remember { mutableStateOf<Pair<PageTurns, PageTurn>?>(null) }
    var typing by rememberSaveable { mutableStateOf(false) }
    val tapped = undo
    val hint = if (tapped == null) "Play the song, and tap as it reaches each page. For a repeat, pick the page it goes back to."
    else "Page ${tapped.second.page + 1} starts at ${formatTenths(tapped.second.songMs)}"
    val says = @Composable { modifier: Modifier ->
        Text(hint, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
    val tap = @Composable { modifier: Modifier ->
        StepButton("Page to turn to", more = false, enabled = page > 0) { picked = page - 1 }
        MainButton("Page ${page + 1} starts now", {
            val turn = PageTurn(page, vm.exactPosition().coerceAtLeast(0))
            undo = turns to turn
            picked = null
            place.looking = null
            scores.changeTurns(turns.with(turn.page, turn.songMs))
        }, modifier)
        StepButton("Page to turn to", more = true, enabled = page < place.count - 1) { picked = page + 1 }
    }
    val rest = @Composable {
        if (tapped != null) TextButton(onClick = { scores.changeTurns(tapped.first); undo = null }) { Text("Undo") }
        TextButton(onClick = { typing = true }) { Text("Times") }
        TextButton(onClick = onDone) { Text("Done") }
    }
    if (wide) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            tap(Modifier)
            says(Modifier.weight(1f).padding(horizontal = 8.dp))
            rest()
        }
    } else {
        Column {
            says(Modifier.padding(horizontal = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) { tap(Modifier.weight(1f)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { rest() }
        }
    }
    if (typing) TurnTimes(vm, scores, place) { typing = false; undo = null }
}

/** Every page turn and its time, to type or put right. */
@Composable
private fun TurnTimes(vm: MainViewModel, scores: ScoreViewModel, place: PagePlace, onDone: () -> Unit) {
    val turns = scores.turns
    val early by vm.turnEarlyMs.collectAsStateWithLifecycle()
    val song by vm.currentTrack.collectAsStateWithLifecycle()
    val end = song?.durationMs?.takeIf { it > 0 } ?: Long.MAX_VALUE
    var adding by rememberSaveable { mutableStateOf(false) }
    var changing by rememberSaveable { mutableStateOf<Int?>(null) }
    Dialog(onDone, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.widthIn(max = 640.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Page turns", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (!turns.isEmpty) TextButton(onClick = { scores.changeTurns(PageTurns()) }) { Text("Clear all") }
                    TextButton(onClick = onDone) { Text("Done") }
                }
                LazyColumn(Modifier.weight(1f).widthIn(max = 640.dp)) {
                    if (turns.isEmpty) item {
                        Text(
                            "Add the time that each page after the first one starts. A page can come up more than once, for repeats.",
                            Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    itemsIndexed(turns.turns) { index, turn ->
                        fun page(new: Int) = scores.changeTurns(turns.changed(index, turn.copy(page = new)))
                        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            StepButton("Page", more = false, enabled = turn.page > 0) { page(turn.page - 1) }
                            Text("Page ${turn.page + 1}", Modifier.widthIn(min = 64.dp), textAlign = TextAlign.Center)
                            StepButton("Page", more = true, enabled = turn.page < place.count - 1) { page(turn.page + 1) }
                            Spacer(Modifier.weight(1f))
                            if (index == 0) Text("From the start", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else {
                                TypedValue("Page ${turn.page + 1} starts at", formatTenths(turn.songMs), Modifier.widthIn(min = 72.dp)) { changing = index }
                                IconButton(onClick = { scores.changeTurns(turns.without(index)) }) {
                                    Icon(EarshotIcons.Close, contentDescription = "Remove page ${turn.page + 1} at ${formatTenths(turn.songMs)}")
                                }
                            }
                        }
                    }
                    item { TextButton(onClick = { adding = true }, Modifier.padding(horizontal = 8.dp)) { Text("Add a page turn") } }
                }
                SectionLabel("Turn early, to read ahead")
                ChipRow(SettingsStore.TURN_EARLY_MS, early, { if (it == 0) "Not early" else "${it / 1000} s" }, vm::setTurnEarlyMs, Modifier.widthIn(max = 640.dp))
            }
        }
    }
    if (adding) {
        val last = turns.turns.lastOrNull()
        val next = ((last?.page ?: 0) + 1).let { if (it < place.count) it else 0 }
        TimeDialog("Page ${next + 1} starts at", last?.songMs ?: 0, 0..end, { scores.changeTurns(turns.changed(-1, PageTurn(next, it))) }) { adding = false }
    }
    changing?.let { index ->
        val turn = turns.turns.getOrNull(index)
        if (turn == null) changing = null
        else TimeDialog("Page ${turn.page + 1} starts at", turn.songMs, 0..end, { scores.changeTurns(turns.changed(index, turn.copy(songMs = it))) }) { changing = null }
    }
}

private val LEAST_PAIRED = 360.dp

/** Pictures are stacked if this many of them would fit on the height of the screen. */
private const val LEAST_STACKED = 3f
private const val MOST_ZOOM = 4f
private val SHARPNESSES = listOf(1f, 1.5f, 2f, 3f, MOST_ZOOM)
private const val SETTLE_MS = 200L
private const val LOOK_EVERY_MS = 50L
