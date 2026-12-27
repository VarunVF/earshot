package io.github.varunvf.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.github.varunvf.player.data.Section
import io.github.varunvf.player.data.SongShape
import io.github.varunvf.player.data.WaveformLoader
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Grip { Start, End, Position }

/**
 * The song's shape, with its sections named above, the parts that repeat lit up, and the section
 * that's playing marked. Tap or drag to move through the song, or drag either edge of the loop to
 * move it.
 */
@Composable
fun Waveform(
    /** Null until there's anything to say about it. */
    shape: SongShape?,
    durationMs: Long,
    position: () -> Long,
    parts: List<LongRange>,
    sections: List<Section>,
    /** The section that's playing. */
    current: Section?,
    onSeek: (Long) -> Unit,
    onMoveStart: (Long) -> Unit,
    onMoveEnd: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val idle = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    val lit = MaterialTheme.colorScheme.secondary
    val playing = MaterialTheme.colorScheme.primary
    val head = MaterialTheme.colorScheme.onSurface
    val duration = durationMs.coerceAtLeast(1)
    var dragging by remember { mutableStateOf<Pair<Grip, Long>?>(null) }

    val shown = dragging.let { drag ->
        when (drag?.first) {
            Grip.Start -> listOf(drag.second..(parts.lastOrNull()?.last ?: duration))
            Grip.End -> listOf((parts.firstOrNull()?.first ?: 0)..drag.second)
            else -> parts
        }
    }
    val currentParts by rememberUpdatedState(parts)
    val seek by rememberUpdatedState(onSeek)
    val moveStart by rememberUpdatedState(onMoveStart)
    val moveEnd by rememberUpdatedState(onMoveEnd)

    val levels = when (shape) {
        is SongShape.Reading -> shape.levels
        is SongShape.Whole -> shape.levels
        else -> ByteArray(0)
    }
    val note = when (shape) {
        is SongShape.Reading -> "Reading the song…"
        SongShape.TooLong -> "Songs over ${WaveformLoader.LONGEST_MS / 60_000} minutes are too long to draw"
        SongShape.Unreadable -> "Earshot couldn't draw this song's shape"
        is SongShape.Whole, null -> null
    }

    Box(modifier.fillMaxWidth().height(112.dp), contentAlignment = Alignment.BottomCenter) {
        Canvas(
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = "The song's shape. Tap to move through it" }
                .pointerInput(duration) {
                    detectTapGestures { seek((it.x / size.width * duration).toLong().coerceIn(0, duration)) }
                }
                .pointerInput(duration) {
                    fun time(x: Float) = (x / size.width * duration).toLong().coerceIn(0, duration)
                    fun x(ms: Long) = ms.toFloat() / duration * size.width
                    detectHorizontalDragGestures(
                        onDragStart = { at ->
                            val start = currentParts.firstOrNull()?.let { abs(x(it.first) - at.x) }
                            val end = currentParts.lastOrNull()?.let { abs(x(it.last) - at.x) }
                            val near = 24.dp.toPx()
                            val grip = when {
                                end != null && end < near && end <= (start ?: end) -> Grip.End
                                start != null && start < near -> Grip.Start
                                else -> Grip.Position
                            }
                            dragging = grip to time(at.x)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragging = dragging?.copy(second = time(change.position.x))
                        },
                        onDragEnd = {
                            dragging?.let { (grip, ms) ->
                                when (grip) {
                                    Grip.Start -> moveStart(ms)
                                    Grip.End -> moveEnd(ms)
                                    Grip.Position -> seek(ms)
                                }
                            }
                            dragging = null
                        },
                        onDragCancel = { dragging = null },
                    )
                },
        ) {
            val top = 22.dp.toPx()
            fun x(ms: Long) = ms.toFloat() / duration * size.width

            sections.forEachIndexed { i, section ->
                val left = x(section.startMs)
                val room = x(minOf(section.endMs, sections.getOrNull(i + 1)?.startMs?.takeIf { it > section.startMs } ?: section.endMs)) - left
                val pad = 4.dp.toPx()
                val on = shown.any { section.startMs >= it.first && section.endMs <= it.last }
                val colour = if (section.id == current?.id) playing else if (on) lit else null
                drawLine(colour ?: idle, Offset(left, 0f), Offset(left, top - pad), strokeWidth = 1.dp.toPx())
                if (room > pad * 4) {
                    val text = measurer.measure(
                        section.name,
                        style,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                        constraints = Constraints(maxWidth = (room - pad).coerceAtMost(size.width).roundToInt()),
                    )
                    drawText(text, colour ?: quiet, Offset(left + pad, 0f))
                }
            }

            // Where the other sections start and end, quietly.
            for (section in sections) {
                if (section.id == current?.id) continue
                val left = x(section.startMs)
                val right = x(section.endMs)
                drawRect(quiet.copy(alpha = 0.07f), Offset(left, top), Size(right - left, size.height - top))
                for (edge in listOf(left, right)) {
                    drawLine(quiet.copy(alpha = 0.55f), Offset(edge, top), Offset(edge, size.height), strokeWidth = 1.dp.toPx())
                }
            }
            if (current != null) {
                val corner = Offset(x(current.startMs), top)
                val area = Size(x(current.endMs) - corner.x, size.height - top)
                drawRoundRect(playing.copy(alpha = 0.14f), corner, area, CornerRadius(6.dp.toPx()))
                drawRoundRect(playing, corner, area, CornerRadius(6.dp.toPx()), Stroke(1.5.dp.toPx()))
            }

            // As many bars as fit, each as tall as the loudest part of the song it stands for.
            val step = 4.dp.toPx()
            val count = (size.width / step).toInt().coerceAtLeast(1)
            val tallest = size.height - top
            for (i in 0 until count) {
                val from = i * WaveformLoader.BARS / count
                // Only the first bars are there while the song is being read.
                val level = (from until maxOf(from + 1, (i + 1) * WaveformLoader.BARS / count)).maxOf { levels.getOrNull(it)?.toInt() ?: 0 }
                val height = (level / 100f * tallest).coerceAtLeast(2.dp.toPx())
                val ms = ((i + 0.5f) / count * duration).toLong()
                drawRoundRect(
                    if (current != null && ms in current.startMs..current.endMs) playing else if (shown.any { ms in it }) lit else idle,
                    topLeft = Offset(i * step, top + (tallest - height) / 2),
                    size = Size(step * 0.6f, height),
                    cornerRadius = CornerRadius(step * 0.3f),
                )
            }

            if (shown.isNotEmpty()) {
                for (edge in listOf(shown.first().first, shown.last().last)) {
                    val at = x(edge)
                    drawLine(lit, Offset(at, top), Offset(at, size.height), strokeWidth = 2.dp.toPx())
                    drawCircle(lit, radius = 5.dp.toPx(), center = Offset(at.coerceIn(5.dp.toPx(), size.width - 5.dp.toPx()), size.height - 5.dp.toPx()))
                }
            }
            val now = dragging?.takeIf { it.first == Grip.Position }?.second ?: position()
            drawLine(head, Offset(x(now), top), Offset(x(now), size.height), strokeWidth = 2.dp.toPx())
        }
        if (note != null) {
            Text(
                note,
                style = style,
                color = quiet,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.background, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}
