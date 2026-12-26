package io.github.varunvf.player.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.varunvf.player.data.Lyrics
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.firstUntimed
import io.github.varunvf.player.data.roomFor
import io.github.varunvf.player.data.sungAfter
import io.github.varunvf.player.data.sungBefore
import io.github.varunvf.player.data.untimed
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * For timing the lines of a song by tapping along, whatever they're lines of: [linesOf] gives them as lyrics.
 * Practice mode is on, so that the song can be slowed down.
 */
class LineTimer<T : Any>(
    private val vm: MainViewModel,
    private val trackId: Long,
    private val linesOf: (T) -> Lyrics,
    private val save: (T) -> Unit,
    picked: MutableState<Int?>,
    chosen: MutableState<Boolean>,
    begun: MutableState<Boolean>,
) {
    /** What's being timed. Null until it's been read. */
    var content by mutableStateOf<T?>(null)
        private set

    /** The line that the next tap is for. Null once the song has passed them all. */
    var picked by picked
        private set

    /** Whether the user picked that line to change it, rather than coming to it by tapping along. */
    var chosen by chosen
        private set
    private var begun by begun
    private var undos by mutableStateOf(emptyList<Pair<T, Int?>>())

    var position by mutableLongStateOf(vm.exactPosition())
        private set

    val lines: Lyrics by derivedStateOf { content?.let(linesOf) ?: Lyrics(emptyList()) }

    /** A line can't go past the ones around it, or they would lose their times. */
    val outside: Boolean by derivedStateOf { this.picked?.let { position !in lines.roomFor(it) } == true }

    /** With [tapAlong] the song starts playing, for timing the lines that have no time yet. */
    suspend fun open(found: T, tapAlong: Boolean) {
        content = found
        if (begun || !tapAlong) return
        begun = true
        val next = lines.firstUntimed() ?: return
        picked = next
        // Practice mode has to be on first, as it sets the song up its own way.
        withTimeoutOrNull(5_000) { vm.practice.state.first { it?.practice?.trackId == trackId } }
        vm.player.seekTo((lines.roomFor(next).first - LEAD_MS).coerceAtLeast(0))
        if (!vm.isMeantToPlay()) vm.player.togglePlay()
    }

    fun change(new: T, next: Int?) {
        undos = (undos + (content!! to picked)).takeLast(MOST_UNDOS)
        content = new
        picked = next
        save(new)
    }

    val undo: (() -> Unit)?
        get() = if (undos.isEmpty()) null else ({
            val (then, line) = undos.last()
            undos = undos.dropLast(1)
            content = then
            picked = line
            if (line == null) chosen = false
            save(then)
        })

    fun pick(line: Int) {
        chosen = true
        picked = line
        val time = lines.lines[line].timeMs
        val room = lines.roomFor(line)
        // From a little before, to have time to get ready.
        if (time != null) vm.player.seekTo((time - LEAD_MS).coerceAtLeast(0))
        else if (vm.exactPosition() !in room) vm.player.seekTo((room.first - LEAD_MS).coerceAtLeast(0))
    }

    /** Picks a line, or lets go of it if it's picked already. */
    fun toggle(line: Int) {
        if (!chosen || line != picked) return pick(line)
        chosen = false
        picked = null
    }

    /** The picked line starts at the tap. [withTime] gives it that time. */
    fun tap(withTime: (line: Int, at: Long) -> T): (line: Int, at: Long) -> Unit = { line, at ->
        if (at in lines.roomFor(line)) {
            val next = lines.sungAfter(line)
            // Goes on to a line that still needs a time. Otherwise this one stays, to nudge it.
            val goesOn = !chosen || next != null && lines.lines[next].timeMs == null
            if (goesOn) chosen = false
            change(withTime(line, at), if (goesOn) next else line)
        }
    }

    /** Goes back to the start with [clear], which has no times. */
    fun startOver(clear: T) {
        chosen = false
        change(clear, linesOf(clear).firstUntimed())
        vm.player.seekTo(0)
    }

    /** Keeps up with the song while this is on the screen. */
    @Composable
    fun FollowSong() {
        val lifecycle = shownLifecycle()
        LaunchedEffect(this) {
            while (true) {
                lifecycle.awaitShown()
                position = vm.exactPosition()
                delay(LOOK_EVERY_MS)
            }
        }
        // A line that already has a time doesn't need a tap, so the song can go past it.
        LaunchedEffect(lines, picked, chosen) {
            val line = picked ?: return@LaunchedEffect
            val until = (lines.lines[line].timeMs ?: return@LaunchedEffect) + PASSED_MS
            if (chosen) return@LaunchedEffect
            // Going to a line takes the player a moment. If it's still past it after that, it really is.
            withTimeoutOrNull(MOVES_WITHIN_MS) {
                while (vm.exactPosition() >= until) delay(LOOK_EVERY_MS)
            }
            while (vm.exactPosition() < until) {
                lifecycle.awaitShown()
                delay(LOOK_EVERY_MS)
            }
            // The song may have skipped past several lines.
            val at = vm.exactPosition()
            var next = lines.sungAfter(line)
            while (next != null && lines.lines[next].timeMs?.let { at >= it + PASSED_MS } == true) next = lines.sungAfter(next)
            picked = next
        }
    }

    private companion object {
        const val MOST_UNDOS = 100
        const val LEAD_MS = 2_500L

        /** How far past a line's time the song goes before the next line is up, when tapping along. */
        const val PASSED_MS = 2_000L

        /** How long the player can take to go somewhere else in the song. */
        const val MOVES_WITHIN_MS = 1_000L
        const val LOOK_EVERY_MS = 50L
    }
}

@Composable
fun <T : Any> rememberLineTimer(vm: MainViewModel, trackId: Long, linesOf: (T) -> Lyrics, save: (T) -> Unit): LineTimer<T> {
    val picked = rememberSaveable { mutableStateOf<Int?>(null) }
    val chosen = rememberSaveable { mutableStateOf(false) }
    val begun = rememberSaveable { mutableStateOf(false) }
    return remember(vm, trackId) { LineTimer(vm, trackId, linesOf, save, picked, chosen, begun) }
}

/** The big button to tap as a line begins, with ways to go back, skip and undo. [whole] says what else can be done once every line has a time. */
@Composable
fun TapAlong(vm: MainViewModel, timer: LineTimer<*>, wide: Boolean, whole: String, onTap: (line: Int, at: Long) -> Unit, onDone: () -> Unit) {
    val lines = timer.lines
    val picked = timer.picked
    val hint = when {
        picked == null && lines.firstUntimed() == null -> whole
        picked == null && lines.synced ->
            (if (lines.untimed == 1) "1 line has no time yet, so it won't light up." else "${lines.untimed} lines have no time yet, so they won't light up.") + " Tap a line to time or change it."
        picked == null -> "Tap a line to change it, or to go on timing from there."
        timer.outside -> "The song isn't between the lines around this one. Tap the line to go there, or clear the times from here on."
        !timer.chosen -> "Tap as each line begins. If you miss one, go back a line, or tap any line to go there."
        else -> "Tap as this line begins, or set its time above. The other lines keep theirs."
    }
    val says = @Composable { modifier: Modifier ->
        // Always as tall, so that the button to tap stays where it is.
        Text(hint, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, minLines = 2, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
    // A tap counts from when the finger comes down, not from when it's lifted.
    val pressed = remember { LongArray(2) }
    val tap = @Composable { modifier: Modifier ->
        val before = lines.sungBefore(picked ?: lines.lines.size)
        val after = picked?.let(lines::sungAfter)
        IconButton(onClick = { before?.let(timer::pick) }, enabled = before != null) { Icon(EarshotIcons.Up, contentDescription = "Back a line") }
        MainButton(
            "This line starts now",
            {
                val at = if (SystemClock.uptimeMillis() - pressed[1] < LONGEST_TAP_MS) pressed[0] else vm.exactPosition()
                pressed[1] = 0
                if (picked != null) onTap(picked, at.coerceAtLeast(0))
            },
            modifier.pointerInput(vm) {
                awaitPointerEventScope {
                    while (true) {
                        if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.changedToDownIgnoreConsumed() }) {
                            pressed[0] = vm.exactPosition()
                            pressed[1] = SystemClock.uptimeMillis()
                        }
                    }
                }
            },
            enabled = picked != null && !timer.outside,
        )
        IconButton(onClick = { after?.let(timer::pick) }, enabled = after != null) { Icon(EarshotIcons.Down, contentDescription = "Skip this line") }
    }
    val rest = @Composable {
        val undo = timer.undo
        TextButton(onClick = { undo?.invoke() }, enabled = undo != null) { Text("Undo") }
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
}

/** A loop would keep the song from getting to the other lines. */
@Composable
fun StopLooping(vm: MainViewModel, practice: Practice) {
    if (practice.loopStartMs != null || practice.loopEndMs != null) {
        TextButton(onClick = { vm.practice.change { it.withParts(emptyList()) } }) { Text("Stop looping") }
    }
}

private const val LONGEST_TAP_MS = 1_000L
