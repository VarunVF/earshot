@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.playback.Beats
import io.github.varunvf.player.playback.Metronome
import io.github.varunvf.player.playback.MetronomeSettings
import io.github.varunvf.player.playback.Stress
import io.github.varunvf.player.playback.TapTempo
import kotlin.math.roundToInt

/** Clicks at a steady tempo, without a song. It stops when the screen is left. */
@Composable
fun MetronomeScreen(vm: MainViewModel, onBack: () -> Unit, metronome: Metronome = vm.metronome) {
    val running by metronome.running.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    LifecycleStartEffect(metronome) {
        // Turning the phone starts the screen again, which shouldn't break the beat.
        onStopOrDispose { if (activity?.isChangingConfigurations != true) metronome.stop() }
    }
    val view = LocalView.current
    DisposableEffect(view, running) {
        view.keepScreenOn = running
        onDispose { view.keepScreenOn = false }
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text("Metronome") }, navigationIcon = { BackButton(onBack) }) },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        val settings = vm.metronomeSettings ?: return@Scaffold
        fun change(new: MetronomeSettings) {
            vm.setMetronome(new)
            metronome.settings = new
        }
        val beat = @Composable { modifier: Modifier ->
            Column(
                modifier.widthIn(max = 560.dp).padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Bar(metronome, running, settings.bar) { i -> change(settings.copy(bar = settings.bar.mapIndexed { n, it -> if (n == i) it.next else it })) }
                Text(
                    "Tap a beat to make it loud, normal or silent",
                    Modifier.padding(top = 4.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Tempo(settings.bpm) { change(settings.copy(bpm = it)) }
            }
        }
        val controls = @Composable { modifier: Modifier ->
            Column(modifier.widthIn(max = 560.dp).padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.Center) {
                val taps = remember { TapTempo() }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietButton(
                        "Tap the beat",
                        { taps.tap(SystemClock.elapsedRealtime())?.let { change(settings.copy(bpm = it.bpm)) } },
                        Modifier.weight(1f),
                    )
                    MainButton(
                        if (running) "Stop" else "Start",
                        {
                            if (running) {
                                metronome.stop()
                            } else {
                                vm.player.pause()
                                if (!metronome.start()) vm.message = "Can't play right now. Your phone may be in a call"
                            }
                        },
                        Modifier.weight(1f),
                        if (running) EarshotIcons.Stop else EarshotIcons.Play,
                    )
                }
                Spacer(Modifier.height(16.dp))
                Stepper(
                    "Beats in a bar",
                    settings.bar.size,
                    MetronomeSettings.BEATS,
                    { change(settings.withBeats(settings.bar.size + it)) },
                    { change(settings.withBeats(it)) },
                )
                Text("Clicks in a beat", Modifier.padding(top = 12.dp, bottom = 4.dp))
                ChipRow(MetronomeSettings.CLICKS.toList(), settings.clicks, ::clicksName, { change(settings.copy(clicks = it)) }, edge = 0.dp)
            }
        }
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            // Side by side on a phone held sideways, or a tablet.
            if (maxWidth >= 600.dp && maxWidth > maxHeight) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    for (half in listOf(beat, controls)) {
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            Box(Modifier.verticalScroll(rememberScrollState())) { half(Modifier) }
                        }
                    }
                }
            } else {
                val room = maxHeight
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = room),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    beat(Modifier.padding(vertical = 24.dp))
                    controls(Modifier)
                }
            }
        }
    }
}

private fun clicksName(clicks: Int) = when (clicks) {
    1 -> "One"
    2 -> "Eighths"
    3 -> "Triplets"
    else -> "Sixteenths"
}

/** The beats of the bar. The one that's heard lights up. Loud ones are bigger, and silent ones are hollow. */
@Composable
private fun Bar(metronome: Metronome, running: Boolean, bar: List<Stress>, onTap: (Int) -> Unit) {
    var lit by remember { mutableIntStateOf(-1) }
    var strength by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running) {
        lit = -1
        while (running) withInfiniteAnimationFrameMillis {
            val now = metronome.sounding()
            lit = now?.beat ?: -1
            strength = now?.let { Beats.strength(it.sinceMs, it.beatMs) } ?: 0f
        }
    }
    val colours = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // Even rows, rather than full ones and a few left over.
        val fit = ((maxWidth + 4.dp) / 52.dp).toInt().coerceIn(1, 6)
        val rows = (bar.size + fit - 1) / fit
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            maxItemsInEachRow = (bar.size + rows - 1) / rows,
        ) {
            bar.forEachIndexed { i, stress ->
                Canvas(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(onClickLabel = "Make it ${stress.next.name.lowercase()}", role = Role.Button) { onTap(i) }
                        .semantics {
                            contentDescription = "Beat ${i + 1}"
                            stateDescription = stress.name
                        },
                ) {
                    // Only read here, so that a beat redraws the lights and nothing else.
                    val glow = if (i == lit) strength else 0f
                    val radius = if (stress == Stress.Loud) 19.dp.toPx() else 13.dp.toPx()
                    if (stress == Stress.Silent) {
                        val line = Stroke(2.dp.toPx())
                        drawCircle(colours.outline, radius, style = line)
                        drawCircle(colours.primary, radius, alpha = glow, style = line)
                    } else {
                        drawCircle(colours.surfaceContainerHighest, radius)
                        drawCircle(colours.primary, radius, alpha = glow)
                    }
                }
            }
        }
    }
}

/** The tempo in large type, with buttons to nudge it and a slider for bigger changes. Tapping the number lets the user type one. */
@Composable
private fun Tempo(bpm: Int, onSet: (Int) -> Unit) {
    val range = MetronomeSettings.TEMPOS
    var typing by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepButton("Tempo", more = false, enabled = bpm > range.first) { onSet(bpm - 1) }
        Column(
            Modifier
                .widthIn(min = 180.dp)
                .clip(RoundedCornerShape(18.dp))
                .clickable(onClickLabel = "Type it in", role = Role.Button) { typing = true }
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("$bpm", style = MaterialTheme.typography.displayLarge, maxLines = 1)
            Text("bpm", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StepButton("Tempo", more = true, enabled = bpm < range.last) { onSet(bpm + 1) }
    }
    Slider(
        value = bpm.toFloat(),
        onValueChange = { if (it.roundToInt() != bpm) onSet(it.roundToInt()) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = "Tempo"
            stateDescription = "$bpm bpm"
        },
    )
    if (typing) NumberDialog("Tempo", bpm, range, "bpm", onSet) { typing = false }
}
