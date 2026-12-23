package io.github.varunvf.player.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle

/**
 * What a song without a cover gets: its initials over a pattern. The colours and pattern come
 * from its name, so they stay the same, and songs with the same initials still look different.
 */
class CoverDesign private constructor(val initials: String, seed: Int) {
    private var state = seed

    val colours: Pair<Color, Color> = backgrounds[next(backgrounds.size)]
    val pattern: CoverPattern = CoverPattern.entries[next(CoverPattern.entries.size)]
    val quarterTurns: Int = next(4)

    /** Which way each tile of a tiled pattern faces, from 0 to 3. */
    val tiles: List<Int> = List(TILES * TILES) { next(4) }

    /** Scrambles the seed at each step, so names that differ by one letter look nothing alike. */
    private fun next(bound: Int): Int {
        state += 0x9E3779B9.toInt()
        var x = state
        x = (x xor (x ushr 16)) * 0x85EBCA6B.toInt()
        x = (x xor (x ushr 13)) * 0xC2B2AE35.toInt()
        return Math.floorMod(x xor (x ushr 16), bound)
    }

    companion object {
        const val TILES = 3

        fun of(title: String, artist: String?) = CoverDesign(initials(title), "$title\n${artist.orEmpty()}".hashCode())

        private val word = Regex("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}]*")

        /** The first letters of the first two words. Numbers count only if there are no words, as many files start with one. */
        fun initials(title: String): String {
            val words = word.findAll(title).map { it.value }.toList()
            return words.filter { Character.isLetter(it.codePointAt(0)) }.take(2)
                .joinToString("") { String(Character.toChars(Character.toUpperCase(it.codePointAt(0)))) }
                .ifEmpty { words.firstOrNull().orEmpty().take(2) }
        }

        /** Dark enough for white letters. */
        private val backgrounds = listOf(
            Color(0xFFB93A26) to Color(0xFFD0562F),
            Color(0xFF9A5A0B) to Color(0xFFB9720F),
            Color(0xFF5C6B12) to Color(0xFF76851C),
            Color(0xFF23703C) to Color(0xFF348A4C),
            Color(0xFF0E6F6A) to Color(0xFF198A80),
            Color(0xFF136A8E) to Color(0xFF2485A9),
            Color(0xFF2455B0) to Color(0xFF3F74CF),
            Color(0xFF4A46B8) to Color(0xFF6A66D2),
            Color(0xFF7338A8) to Color(0xFF9152C4),
            Color(0xFF9C2F86) to Color(0xFFB6489D),
            Color(0xFFB02C5A) to Color(0xFFCB4A72),
            Color(0xFF7A4B2A) to Color(0xFF966040),
        )
    }
}

enum class CoverPattern { Rings, Stripes, Quarters, Triangles, Dots, Circles, Hills, Blocks }

@Composable
fun DefaultCover(title: String, artist: String?, modifier: Modifier = Modifier) {
    val design = remember(title, artist) { CoverDesign.of(title, artist) }
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val style = MaterialTheme.typography.headlineMedium.copy(color = Color.White, fontWeight = FontWeight.Bold)
    Spacer(
        modifier.drawWithCache {
            // Sized to the cover rather than to the user's text size.
            val fontSize = (size.minDimension * 0.38f).toSp()
            val text = measurer.measure(
                design.initials,
                style.copy(
                    fontSize = fontSize,
                    lineHeight = fontSize,
                    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
                ),
                softWrap = false,
                maxLines = 1,
            )
            val background = Brush.linearGradient(listOf(design.colours.first, design.colours.second))
            onDrawBehind {
                drawRect(background)
                rotate(design.quarterTurns * 90f) { drawPattern(design) }
                drawText(text, topLeft = center - Offset(text.size.width / 2f, text.size.height / 2f))
            }
        },
    )
}

private fun DrawScope.drawPattern(design: CoverDesign) {
    val light = Color.White.copy(alpha = 0.16f)
    val dark = Color.Black.copy(alpha = 0.16f)
    val side = size.minDimension
    val tile = side / CoverDesign.TILES
    fun eachTile(draw: (corner: Offset, facing: Int) -> Unit) = design.tiles.forEachIndexed { i, facing ->
        draw(Offset(i % CoverDesign.TILES * tile, i / CoverDesign.TILES * tile), facing)
    }
    when (design.pattern) {
        CoverPattern.Rings -> for (ring in 1..5) {
            drawCircle(if (ring % 2 == 0) dark else light, side * 0.24f * ring, Offset.Zero, style = Stroke(side * 0.1f))
        }
        CoverPattern.Stripes -> for (stripe in 0..4) {
            val x = side * (stripe * 0.4f - 0.3f)
            drawLine(if (stripe % 2 == 0) light else dark, Offset(x, side * 1.1f), Offset(x + side * 0.6f, -side * 0.1f), side * 0.13f)
        }
        CoverPattern.Quarters -> eachTile { corner, facing ->
            // A circle around one corner of the tile, cut off at the tile's edges.
            val at = corner + Offset(if (facing % 2 == 0) 0f else tile, if (facing < 2) 0f else tile)
            val start = when (facing) { 0 -> 0f; 1 -> 90f; 2 -> 270f; else -> 180f }
            drawArc(if (facing % 2 == 0) light else dark, start, 90f, true, at - Offset(tile, tile), Size(tile * 2, tile * 2))
        }
        CoverPattern.Triangles -> eachTile { corner, facing ->
            val corners = listOf(Offset.Zero, Offset(tile, 0f), Offset(tile, tile), Offset(0f, tile)).map { it + corner }
            val path = Path().apply {
                for (i in 0..2) corners[(facing + i) % 4].let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
                close()
            }
            drawPath(path, if (facing % 2 == 0) light else dark)
        }
        CoverPattern.Dots -> eachTile { corner, facing ->
            drawCircle(if (facing == 0) dark else light, tile * (0.14f + 0.08f * facing), corner + Offset(tile / 2, tile / 2))
        }
        CoverPattern.Circles -> {
            drawCircle(light, side * 0.46f, Offset(side * 0.2f, side * 0.25f))
            drawCircle(dark, side * 0.4f, Offset(side * 0.85f, side * 0.6f))
            drawCircle(light, side * 0.24f, Offset(side * 0.4f, side * 0.95f))
        }
        CoverPattern.Hills -> {
            drawCircle(light, side * 0.6f, Offset(side * 0.15f, side * 1.05f))
            drawCircle(dark, side * 0.55f, Offset(side * 0.9f, side * 1.15f))
            drawCircle(light, side * 0.13f, Offset(side * 0.78f, side * 0.24f))
        }
        CoverPattern.Blocks -> eachTile { corner, facing ->
            if (facing != 0) drawRect(if (facing == 1) dark else light.copy(alpha = 0.07f * facing), corner, Size(tile, tile))
        }
    }
}
