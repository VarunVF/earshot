package io.github.varunvf.player.ui

import android.os.SystemClock
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import io.github.varunvf.player.playback.Beats
import io.github.varunvf.player.playback.CountInBeats
import io.github.varunvf.player.playback.PracticeState
import io.github.varunvf.player.playback.SongClock

/**
 * A thin light across the screen that flashes on every beat, of the count-in or of the music. It draws nothing
 * between beats, so that it doesn't look like something to press.
 */
@Composable
fun BeatLight(state: PracticeState, playing: Boolean, position: () -> Long, modifier: Modifier = Modifier) {
    val at by rememberUpdatedState(position)
    var strength by remember { mutableFloatStateOf(0f) }
    val counting = state.countIn
    LaunchedEffect(counting, playing, state.beats, state.speed) {
        strength = 0f
        if (counting == null && (!playing || state.beats.isEmpty())) return@LaunchedEffect
        val clock = SongClock()
        while (true) withInfiniteAnimationFrameMillis {
            strength = if (counting != null) {
                val gone = counting.beatsGone()
                if (gone < counting.beats) Beats.strength(gone % 1 * counting.beatMs, counting.beatMs.toFloat()) else 0f
            } else {
                Beats.strength(state.beats, clock.read(at(), SystemClock.uptimeMillis(), state.speed), state.speed)
            }
        }
    }
    val colour = MaterialTheme.colorScheme.primary
    Canvas(modifier.fillMaxWidth().height(5.dp)) {
        // Only read here, so that a beat redraws the light and nothing else.
        if (strength > 0) drawRoundRect(colour, alpha = strength, cornerRadius = CornerRadius(size.height / 2))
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
