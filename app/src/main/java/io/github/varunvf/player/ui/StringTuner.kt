package io.github.varunvf.player.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import io.github.varunvf.player.R
import io.github.varunvf.player.tuner.Reading
import io.github.varunvf.player.tuner.Tuning
import kotlin.math.abs
import kotlin.math.roundToInt

/** Marks what's in tune. */
@Composable
internal fun inTuneColour() = if (isSystemInDarkTheme()) IN_TUNE_ON_DARK else Color(0xFF1E7B3A)

/** Whether the tuner finds the string by itself. */
@Composable
internal fun AutoSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.clip(CircleShape).toggleable(on, role = Role.Switch, onValueChange = onChange).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Auto", style = MaterialTheme.typography.titleSmall)
        EarshotSwitch(on)
    }
}

/**
 * How far a string is from its note, and what to do about it. A record moves left when it's flat and right when it's sharp, and
 * leaves a [trail] of where it's been, with the newest first and null for silence. Its ring fills up while the string
 * stays in tune, as far as [held] goes from 0 to 1.
 */
@Composable
internal fun StringMeter(reading: Reading?, held: Float, details: String, waiting: String, trail: List<Float?>, modifier: Modifier) {
    val colours = MaterialTheme.colorScheme
    val good = inTuneColour()
    val tint = if (reading?.inTune == true) good else colours.primary
    val spot by animateFloatAsState(place(reading?.cents ?: 0.0), tween(READING_MS), label = "Cents")
    // The trail moves down one step for each reading, and slides there so that it doesn't jerk.
    val slide = remember { Animatable(1f) }
    LaunchedEffect(trail) {
        if (trail.isEmpty()) return@LaunchedEffect
        slide.snapTo(0f)
        slide.animateTo(1f, tween(READING_MS, easing = LinearEasing))
    }
    Column(modifier.padding(horizontal = 16.dp).widthIn(max = 560.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            val half = maxWidth / 2 - RECORD / 2
            Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
                fun x(place: Float) = size.width / 2 + place * half.toPx()
                for (step in -4..4) {
                    if (step != 0) drawLine(colours.outlineVariant.copy(alpha = 0.4f), Offset(x(step / 4f), 0f), Offset(x(step / 4f), size.height), 1.dp.toPx())
                }
                val wide = x(place(Reading.IN_TUNE_CENTS)) - x(place(-Reading.IN_TUNE_CENTS))
                drawLine(good.copy(alpha = if (reading?.inTune == true) 0.4f else 0.18f), Offset(x(0f), 0f), Offset(x(0f), size.height), wide)
                drawLine(colours.outline, Offset(x(0f), 0f), Offset(x(0f), size.height), 2.dp.toPx())

                val top = (RECORD_TOP + RECORD / 2).toPx()
                val step = (size.height - top) / TRAIL_READINGS
                fun y(i: Int) = if (i == 0) top else top + (i - 1 + slide.value) * step
                for (i in 0 until trail.lastIndex) {
                    val from = trail[i] ?: continue
                    val to = trail[i + 1] ?: continue
                    val both = abs(from) <= Reading.IN_TUNE_CENTS && abs(to) <= Reading.IN_TUNE_CENTS
                    val start = if (i == 0 && reading != null) spot else place(from.toDouble())
                    drawLine(
                        (if (both) good else colours.primary).copy(alpha = 0.6f * (1 - i / TRAIL_READINGS.toFloat()).coerceIn(0f, 1f)),
                        Offset(x(start), y(i)),
                        Offset(x(place(to.toDouble())), y(i + 1)),
                        4.dp.toPx(),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.SpaceBetween) {
                for (sign in listOf("♭", "♯")) {
                    Text(sign, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.headlineSmall, color = colours.onSurfaceVariant)
                }
            }
            if (reading != null) {
                Record(reading, held, Modifier.offset(x = half * spot, y = RECORD_TOP).size(RECORD).clearAndSetSemantics {})
            }
        }
        Text(
            if (reading == null) waiting else advice(reading),
            Modifier.padding(top = 8.dp).semantics {
                if (reading != null && !reading.inTune) contentDescription = "${reading.words}, ${if (reading.cents < 0) "tune up" else "tune down"}"
            },
            style = MaterialTheme.typography.titleLarge,
            color = if (reading == null) colours.onSurfaceVariant else if (reading.inTune) good else colours.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(details, style = MaterialTheme.typography.bodySmall, color = colours.onSurfaceVariant)
    }
}

/** A record like the one in Earshot's icon, with the number of cents on its label. */
@Composable
private fun Record(reading: Reading, held: Float, modifier: Modifier) {
    val ink = colorResource(R.color.ink)
    val cream = colorResource(R.color.cream)
    val edge = MaterialTheme.colorScheme.outline
    val label = if (reading.inTune) IN_TUNE_ON_DARK else colorResource(R.color.coral)
    val ring by animateFloatAsState(held, tween(READING_MS, easing = LinearEasing), label = "In tune for")
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val wide = 5.dp.toPx()
            val inset = 6.dp.toPx()
            drawCircle(ink)
            drawCircle(edge, size.minDimension / 2 - 0.75.dp.toPx(), style = Stroke(1.5.dp.toPx()))
            drawCircle(cream.copy(alpha = 0.18f), size.minDimension / 2 - inset, style = Stroke(1.5.dp.toPx()))
            if (ring > 0) {
                drawArc(cream, -90f, 360 * ring, false, Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), style = Stroke(wide, cap = StrokeCap.Round))
            }
            drawCircle(label, LABEL.toPx() / 2)
        }
        val cents = reading.cents.roundToInt()
        if (held >= 1) Icon(EarshotIcons.Tick, contentDescription = null, Modifier.size(26.dp), tint = ink)
        else Text(
            if (cents > 0) "+$cents" else if (cents < 0) "−${-cents}" else "0",
            style = if (abs(cents) < 100) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelMedium,
            color = ink,
            maxLines = 1,
        )
    }
}

/** What to do with the string. Far from its note, it also says about how far. */
private fun advice(reading: Reading): String {
    if (reading.inTune) return "In tune"
    val way = if (reading.cents < 0) "Tune up" else "Tune down"
    val semitones = (abs(reading.cents) / 100).roundToInt()
    return if (abs(reading.cents) < 100) way else "$way $semitones ${if (semitones == 1) "semitone" else "semitones"}"
}

/** Where a reading goes across the meter, from -1 at the left to 1 at the right. */
private fun place(cents: Double) = (cents / EDGE_CENTS).coerceIn(-1.0, 1.0).toFloat()

/** Where the strings go on an instrument's head, from the middle of its top edge. */
private class Head(private val count: Int, val oneSided: Boolean) {
    /** From top to bottom. The lowest string is at the bottom left, and the highest at the bottom right or the top. */
    val left = (0 until if (oneSided) count else (count + 1) / 2).reversed().toList()
    val right = (left.size until count).toList()
    val row = if (left.size > 4) 48.dp else 60.dp
    val height = row * left.size + 20.dp

    fun nut(string: Int): Dp = if (count == 1) 0.dp else NUT * ((string / (count - 1f) - 0.5f) * 2)

    fun post(string: Int): DpOffset {
        val onLeft = string in left
        val y = row * ((if (onLeft) left else right).indexOf(string) + 0.5f)
        return DpOffset(if (oneSided) nut(string) else if (onLeft) -POST else POST, y)
    }

    fun outline(density: Density): Path = with(density) {
        fun Path.to(x: Dp, y: Dp) = lineTo(x.toPx(), y.toPx())
        Path().apply {
            moveTo(-NECK.toPx(), height.toPx())
            if (oneSided) {
                // The edge by the pegs slants along with them.
                to(-54.dp, height - 26.dp)
                to(-4.dp, 10.dp)
                quadraticTo(40.dp.toPx(), -10.dp.toPx(), 56.dp.toPx(), 18.dp.toPx())
                to(46.dp, height - 50.dp)
            } else {
                to(-62.dp, height - 26.dp)
                to(-68.dp, 14.dp)
                quadraticTo(0f, -8.dp.toPx(), 68.dp.toPx(), 14.dp.toPx())
                to(62.dp, height - 26.dp)
            }
            to(NECK, height)
            close()
        }
    }
}

/**
 * The strings as pegs around an instrument's head. The [name] of the one being tuned is in large type, and ones that have
 * been in tune have a tick.
 */
@Composable
internal fun Pegs(tuning: Tuning, name: String?, oneSided: Boolean, current: Int?, picked: Int?, sounding: Int?, tuned: List<Int>, onTap: (Int) -> Unit) {
    val colours = MaterialTheme.colorScheme
    val good = inTuneColour()
    val count = tuning.strings.size
    val names = tuning.names
    val head = remember(count, oneSided) { Head(count, oneSided) }
    Box(Modifier.widthIn(max = 420.dp).fillMaxWidth().height(head.height)) {
        Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
            translate(left = size.width / 2) {
                val outline = head.outline(this)
                drawPath(outline, colours.surfaceContainer)
                drawPath(outline, colours.outlineVariant, style = Stroke(2.dp.toPx()))
                for (string in 0 until count) {
                    val at = head.post(string)
                    val post = Offset(at.x.toPx(), at.y.toPx())
                    val peg = Offset((if (string in head.left) -PEG_OUT else PEG_OUT).toPx(), post.y)
                    val colour = if (string == sounding) colours.primary else if (string == current) colours.secondary else colours.outline
                    drawLine(colour, post, peg, 4.dp.toPx(), StrokeCap.Round)
                    drawLine(colour, post, Offset(head.nut(string).toPx(), size.height), if (string == current) 3.dp.toPx() else 1.5.dp.toPx(), StrokeCap.Round)
                    drawCircle(colour, 6.dp.toPx(), post)
                }
            }
        }
        if (name != null) {
            Text(
                name,
                // On the head, or beside it where the strings leave no room.
                if (oneSided) Modifier.align(Alignment.Center).offset(x = PEG_OUT) else Modifier.align(Alignment.TopCenter).padding(top = 28.dp),
                style = if (oneSided) MaterialTheme.typography.displayLarge else MaterialTheme.typography.displaySmall,
                maxLines = 1,
            )
        }
        val peg = head.row - 6.dp
        for ((side, strings) in listOf(-1 to head.left, 1 to head.right)) {
            strings.forEachIndexed { row, string ->
                val on = string == current
                val fill = if (string == sounding) colours.primary else if (on) colours.secondaryContainer else colours.surfaceContainerHigh
                Box(
                    Modifier.align(Alignment.TopCenter).offset(x = PEG_OUT * side, y = head.row * row + (head.row - peg) / 2).size(peg),
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(fill)
                            .then(if (on && string != sounding) Modifier.border(3.dp, colours.secondary, CircleShape) else Modifier)
                            .clickable(
                                onClickLabel = if (string == sounding) "Stop the note" else if (sounding != null) "Hear this string" else "Tune only this string",
                                role = Role.Button,
                            ) { onTap(string) }
                            .semantics(mergeDescendants = true) {
                                selected = string == picked
                                contentDescription = "String ${count - string}, ${names[string]}"
                                if (string in tuned) stateDescription = "In tune"
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            names[string],
                            style = MaterialTheme.typography.titleLarge,
                            color = if (string == sounding) colours.onPrimary else if (on) colours.onSecondaryContainer else colours.onSurface,
                            maxLines = 1,
                        )
                    }
                    if (string in tuned) {
                        Icon(
                            EarshotIcons.Tick,
                            contentDescription = null,
                            Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).size(22.dp).background(good, CircleShape).padding(3.dp),
                            tint = colours.surface,
                        )
                    }
                }
            }
        }
    }
}

private val IN_TUNE_ON_DARK = Color(0xFF7BD88F)

/** About how long there is between readings. */
private const val READING_MS = 50

/** How many readings the trail keeps, which is a bit over two seconds. */
internal const val TRAIL_READINGS = 50

/** The furthest from the note that the meter shows. */
private const val EDGE_CENTS = 50.0

private val RECORD: Dp = 68.dp
private val LABEL: Dp = 40.dp
private val RECORD_TOP: Dp = 8.dp
/** From the middle of the head to its edge at the neck, to the outer strings there, and to the posts on each side. */
private val NECK: Dp = 34.dp
private val NUT: Dp = 26.dp
private val POST: Dp = 42.dp

/** From the middle of the head to the middle of a peg. */
private val PEG_OUT: Dp = 124.dp
