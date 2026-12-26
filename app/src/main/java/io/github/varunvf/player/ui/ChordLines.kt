package io.github.varunvf.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.varunvf.player.chords.Chord
import io.github.varunvf.player.chords.ChordLine
import io.github.varunvf.player.chords.ChordShape

/**
 * A line of a chord sheet. Each chord stays above its word, however the line wraps. [chord] shows one of the
 * line's chords, and [word] can add to a word, where the last one is the end of the line.
 */
@Composable
fun ChordWords(
    line: ChordLine,
    size: Int,
    colour: Color,
    modifier: Modifier = Modifier,
    word: @Composable (Int) -> Modifier = { Modifier },
    /** Whether to have a place after the last word even if there's no chord there. */
    showsEnd: Boolean = false,
    chord: @Composable (Int) -> Unit,
) {
    val style = MaterialTheme.typography.titleMedium.copy(fontSize = size.sp, lineHeight = (size * 1.4f).sp)
    if (line.hasOnlyChords) {
        FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) { line.chords.indices.forEach { chord(it) } }
        return
    }
    val words = line.words
    // The rest of Earshot goes from left to right, but the words of a song go the way its language does.
    CompositionLocalProvider(LocalLayoutDirection provides if (goesLeft(words)) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        FlowRow(modifier, itemVerticalAlignment = Alignment.Bottom) {
            for (i in 0..words.size) {
                val above = line.chords.indices.filter { line.chords[it].word == i }
                if (i == words.size && above.isEmpty() && !showsEnd) continue
                Column {
                    // Keeps the names of chords above short words apart.
                    if (above.isNotEmpty()) Row(Modifier.padding(end = 6.dp), Arrangement.spacedBy(4.dp)) { above.forEach { chord(it) } }
                    Text(if (i == words.size) "   " else words[i] + " ", word(i), style = style, color = colour)
                }
            }
        }
    }
}

/** Whether these words are read from the right, as Arabic and Hebrew are. The first letter decides. */
internal fun goesLeft(words: List<String>): Boolean {
    for (letter in words.joinToString(" ")) when (Character.getDirectionality(letter)) {
        Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
        Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
    }
    return false
}

/** A chord's name above a word, filled in while it's the one to play. */
@Composable
fun ChordName(name: String, size: Int, now: Boolean, modifier: Modifier = Modifier) {
    val colours = MaterialTheme.colorScheme
    Text(
        Chord.pretty(name),
        modifier
            .background(if (now) colours.primary else Color.Transparent, RoundedCornerShape(6.dp))
            // Lines the name up with its word, whether it's filled in or not.
            .padding(horizontal = if (now) 4.dp else 0.dp),
        style = MaterialTheme.typography.titleMedium.copy(fontSize = (size * 0.9f).sp, lineHeight = (size * 1.3f).sp),
        fontWeight = FontWeight.Bold,
        color = if (now) colours.onPrimary else colours.secondary,
        maxLines = 1,
    )
}

/** Where to put the fingers, with the strings from top to bottom and the lowest on the left. */
@Composable
fun ShapeDiagram(shape: ChordShape, modifier: Modifier = Modifier, colour: Color = MaterialTheme.colorScheme.onSurface) {
    val lines = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val strings = shape.frets.size
    val first = if (shape.highestFret <= FRETS) 1 else shape.lowestFret
    val rows = maxOf(FRETS, shape.highestFret - first + 1)
    val spoken = "Strings from the lowest: " + shape.frets.joinToString { if (it == null) "not played" else if (it == 0) "open" else "fret $it" }
    Canvas(modifier.aspectRatio(ACROSS / DOWN).semantics { contentDescription = spoken }) {
        // Room at the top for which strings are open, and at the left for the number of the fret.
        val left = size.width * 0.17f
        val top = size.height * 0.16f
        val across = (size.width - left * 1.55f) / (strings - 1)
        val down = (size.height - top * 1.15f) / rows
        fun x(string: Int) = left + string * across
        val thin = 1.dp.toPx()
        val right = x(strings - 1)
        for (row in 0..rows) drawLine(lines, Offset(left, top + row * down), Offset(right, top + row * down), thin, alpha = 0.6f)
        for (string in 0 until strings) drawLine(lines, Offset(x(string), top), Offset(x(string), top + rows * down), thin, alpha = 0.6f)
        if (first == 1) {
            drawLine(colour, Offset(left - thin / 2, top), Offset(right + thin / 2, top), 3.dp.toPx())
        } else {
            val number = measurer.measure("$first", TextStyle(fontSize = (down * 0.62f).toSp(), color = lines))
            drawText(number, topLeft = Offset(left - minOf(across, down) * 0.5f - number.size.width, top + (down - number.size.height) / 2))
        }
        val dot = minOf(across, down) * 0.4f
        val mark = minOf(across * 0.27f, top * 0.27f)
        val barre = shape.barre
        if (barre != null) {
            val y = top + (shape.lowestFret - first + 0.5f) * down
            drawRoundRect(colour, Offset(x(barre.first) - dot, y - dot), Size(x(barre.last) - x(barre.first) + dot * 2, dot * 2), CornerRadius(dot))
        }
        shape.frets.forEachIndexed { string, fret ->
            val at = Offset(x(string), top * 0.5f)
            when (fret) {
                null -> {
                    drawLine(lines, at - Offset(mark, mark), at + Offset(mark, mark), 1.5.dp.toPx(), StrokeCap.Round)
                    drawLine(lines, at + Offset(-mark, mark), at + Offset(mark, -mark), 1.5.dp.toPx(), StrokeCap.Round)
                }
                0 -> drawCircle(lines, mark, at, style = Stroke(1.5.dp.toPx()))
                else -> drawCircle(colour, dot, Offset(x(string), top + (fret - first + 0.5f) * down))
            }
        }
    }
}

private const val FRETS = 4
private const val ACROSS = 5f
private const val DOWN = 5.4f
