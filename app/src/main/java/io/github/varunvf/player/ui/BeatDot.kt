package io.github.varunvf.player.ui

import android.os.SystemClock
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import io.github.varunvf.player.playback.Beats
import io.github.varunvf.player.playback.CountInBeats
import io.github.varunvf.player.playback.PracticeState

/** A dot that lights up on every beat, of the count-in or of the music. */
@Composable
fun BeatDot(state: PracticeState, playing: Boolean, position: () -> Long, modifier: Modifier = Modifier) {
    val at by rememberUpdatedState(position)
    var strength by remember { mutableFloatStateOf(0f) }
    val counting = state.countIn
    LaunchedEffect(counting, playing, state.beats) {
        strength = 0f
        if (counting == null && (!playing || state.beats.isEmpty())) return@LaunchedEffect
        while (true) withInfiniteAnimationFrameMillis {
            strength = if (counting != null) Beats.fade(counting.beatsGone() % 1) else Beats.pulse(state.beats, at())
        }
    }
    val lit = MaterialTheme.colorScheme.primary
    val rim = MaterialTheme.colorScheme.outline
    Canvas(modifier.size(28.dp)) {
        drawCircle(rim, radius = 8.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        // Only read here, so that a beat redraws the dot and nothing else.
        if (strength > 0f) drawCircle(lit.copy(alpha = strength), radius = (8 + 6 * strength).dp.toPx())
    }
}

/** The number of the beat being counted in, large enough to see from behind an instrument. */
@Composable
fun CountInNumber(count: CountInBeats, modifier: Modifier = Modifier) {
    var beat by remember(count) { mutableIntStateOf(1) }
    var strength by remember(count) { mutableFloatStateOf(1f) }
    LaunchedEffect(count) {
        while (true) withInfiniteAnimationFrameMillis {
            val gone = count.beatsGone()
            beat = (gone.toInt() + 1).coerceAtMost(count.beats)
            strength = Beats.fade(gone % 1)
        }
    }
    val lit = MaterialTheme.colorScheme.primary
    // The clicks already say this out loud.
    Box(modifier.size(76.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) { drawCircle(lit, radius = size.minDimension / 2 * (0.8f + 0.2f * strength)) }
        Text("$beat", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onPrimary)
    }
}

private fun CountInBeats.beatsGone(): Float = (SystemClock.uptimeMillis() - startedAtMs).coerceAtLeast(0) / beatMs.toFloat()
