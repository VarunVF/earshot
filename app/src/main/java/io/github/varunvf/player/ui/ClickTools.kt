package io.github.varunvf.player.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.formatDuration
import io.github.varunvf.player.playback.MetronomeSettings
import io.github.varunvf.player.playback.TapTempo
import io.github.varunvf.player.score.Clicks
import kotlinx.coroutines.delay

/** The metronome that plays a PDF or pictures without a song: its beat, its tempo and how many bars go by before each page turns. */
@Composable
fun ClickTools(vm: MainViewModel, scores: ScoreViewModel, clicks: Clicks, onSet: () -> Unit) = FlowRow(
    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    itemVerticalAlignment = Alignment.CenterVertically,
) {
    Beats(vm, clicks)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        val taps = remember { TapTempo() }
        var tapped by remember { mutableStateOf<Int?>(null) }
        var count by remember { mutableIntStateOf(0) }
        val current by rememberUpdatedState(clicks)
        LaunchedEffect(count) {
            val bpm = tapped ?: return@LaunchedEffect
            // Every tap makes it more exact, so this waits for the last one.
            delay(SETTLE_MS)
            tapped = null
            // It's the tempo that the user wants to hear now.
            vm.practice.change { it.copy(speed = 100, trainer = false) }
            scores.changeClicks(current.copy(bpm = bpm))
        }
        TextButton(
            onClick = {
                vm.player.pause() // Clicks at the old tempo would only be in the way.
                tapped = taps.tap(SystemClock.elapsedRealtime())?.bpm ?: tapped
                count++
            },
        ) { Text(tapped?.let { "$it bpm" } ?: "Tap tempo", maxLines = 1) }
        val usual = clicks.usualBars
        val bars = if (usual == 1) "1 bar" else "$usual bars"
        // "About" because some pages have fewer or more.
        TextButton(onClick = onSet, Modifier.semantics { contentDescription = "Metronome, $bars on each page" }) {
            Text(if (clicks.bars.all { it == usual }) "$bars each" else "About $bars each", maxLines = 1)
        }
    }
}

/** A dot for each beat of the bar, where the one that's playing is lit. */
@Composable
private fun Beats(vm: MainViewModel, clicks: Clicks) {
    val player by vm.player.state.collectAsStateWithLifecycle()
    var beat by remember { mutableIntStateOf(-1) }
    LaunchedEffect(player.isPlaying, clicks) {
        beat = -1
        while (player.isPlaying) withFrameNanos { beat = clicks.beatAt(vm.exactPosition()) }
    }
    val on = MaterialTheme.colorScheme.primary
    val off = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    val step = if (clicks.beats > 6) 9.dp else 16.dp
    Canvas(Modifier.size(step * clicks.beats, 16.dp).semantics { contentDescription = "${clicks.beats} beats in a bar" }) {
        val across = step.toPx()
        for (i in 0 until clicks.beats) drawCircle(if (i == beat) on else off, across * 0.34f, Offset(across * (i + 0.5f), size.height / 2))
    }
}

/** For saying how fast the music goes, and how much of it is on each page. */
@Composable
fun ClicksDialog(clicks: Clicks, arePictures: Boolean, onSet: (Clicks) -> Unit, onDismiss: () -> Unit) {
    var bpm by rememberSaveable { mutableIntStateOf(clicks.bpm) }
    var beats by rememberSaveable { mutableIntStateOf(clicks.beats) }
    var bars by rememberSaveable { mutableStateOf(ArrayList(clicks.bars)) }
    var differ by rememberSaveable { mutableStateOf(clicks.bars.distinct().size > 1) }
    val page = if (arePictures) "picture" else "page"
    val new = Clicks(bpm, beats, bars)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Metronome") },
        text = {
            LazyColumn {
                item {
                    Text("Earshot can't read notes from ${if (arePictures) "pictures" else "a PDF"}, so it clicks in time and turns to each $page when it's due.", Modifier.padding(bottom = 8.dp))
                }
                item { Count("Tempo", bpm, MetronomeSettings.TEMPOS, "bpm") { bpm = it } }
                item { Count("Beats in a bar", beats, MetronomeSettings.BEATS) { beats = it } }
                if (!differ) item { Count("Bars on each $page", new.usualBars, Clicks.BARS) { count -> bars = ArrayList(bars.map { count }) } }
                if (bars.size > 1) item {
                    Row(
                        Modifier.fillMaxWidth().toggleable(differ, role = Role.Checkbox) {
                            differ = it
                            if (!it) bars = ArrayList(bars.map { new.usualBars })
                        }.padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(differ, onCheckedChange = null)
                        Text("Some have more bars than others")
                    }
                }
                if (differ) items(bars.size) { i ->
                    Count("Bars on $page ${i + 1}", bars[i], Clicks.BARS) { count -> bars = ArrayList(bars).apply { set(i, count) } }
                }
                item {
                    if (new.fits) Text("${formatDuration(new.lengthMs)} in all", Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else Text("That's more than 3 hours, which is too long to play", Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSet(new); onDismiss() }, enabled = new.fits) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A number with buttons to nudge it. Tapping it lets the user type one. */
@Composable
private fun Count(label: String, value: Int, range: IntRange, unit: String = "", onSet: (Int) -> Unit) {
    var typing by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        StepButton(label, more = false, enabled = value > range.first) { onSet(value - 1) }
        TypedValue(label, "$value $unit".trim(), Modifier.widthIn(min = 48.dp)) { typing = true }
        StepButton(label, more = true, enabled = value < range.last) { onSet(value + 1) }
    }
    if (typing) NumberDialog(label, value, range, unit, onSet) { typing = false }
}

private const val SETTLE_MS = 1_200L
