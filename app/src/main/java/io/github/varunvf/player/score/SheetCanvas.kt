package io.github.varunvf.player.score

import alphaTab.Environment
import alphaTab.RenderEngineFactory
import alphaTab.Settings
import alphaTab.model.Color
import alphaTab.model.Font
import alphaTab.model.MusicFontSymbol
import alphaTab.platform.ICanvas
import alphaTab.platform.MeasuredText
import alphaTab.platform.TextAlign
import alphaTab.platform.TextBaseline
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import io.github.varunvf.player.R
import kotlin.math.roundToInt
import alphaTab.collections.List as TabList

/**
 * Draws scores for alphaTab, in Earshot's lettering. alphaTab's own drawing on Android's canvas leaves the notes in the
 * wrong places on anything but a low-resolution screen.
 */
internal class SheetCanvas private constructor(private val fonts: Fonts) : ICanvas {
    private class Fonts(val music: Typeface, val plain: Typeface, val bold: Typeface)

    override lateinit var settings: Settings
    override var color = Color(255.0, 255.0, 255.0)
    override var lineWidth = 1.0
    override var font = Font("sans-serif", 10.0)
    override var textAlign = TextAlign.Left
    override var textBaseline = TextBaseline.Top

    private var bitmap: Bitmap? = null
    private var canvas = Canvas()
    private var scale = 1f
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)

    override fun beginRender(width: Double, height: Double) {
        scale = settings.display.scale.toFloat()
        val made = Bitmap.createBitmap(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        bitmap = made
        canvas = Canvas(made).apply { scale(scale, scale) }
        textBaseline = TextBaseline.Top
    }

    override fun endRender(): Any? = bitmap.also { bitmap = null }

    override fun onRenderFinished(): Any? = null

    override fun destroy() { bitmap = null }

    private fun paint(style: Paint.Style): Paint {
        paint.style = style
        paint.setARGB(color.a.toInt(), color.r.toInt(), color.g.toInt(), color.b.toInt())
        paint.strokeWidth = lineWidth.toFloat()
        return paint
    }

    /** To the nearest whole pixel, so that staff lines come out even. */
    private fun snap(at: Double): Float = (at * scale).roundToInt() / scale

    override fun fillRect(x: Double, y: Double, w: Double, h: Double) {
        if (w <= 0 || h <= 0) return
        val thinnest = 1 / scale
        val left = snap(x)
        val top = snap(y)
        canvas.drawRect(left, top, maxOf(snap(x + w), left + thinnest), maxOf(snap(y + h), top + thinnest), paint(Paint.Style.FILL))
    }

    override fun strokeRect(x: Double, y: Double, w: Double, h: Double) =
        canvas.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), paint(Paint.Style.STROKE))

    override fun fillCircle(x: Double, y: Double, radius: Double) =
        canvas.drawCircle(x.toFloat(), y.toFloat(), radius.toFloat(), paint(Paint.Style.FILL))

    override fun strokeCircle(x: Double, y: Double, radius: Double) =
        canvas.drawCircle(x.toFloat(), y.toFloat(), radius.toFloat(), paint(Paint.Style.STROKE))

    override fun beginGroup(identifier: String) = Unit
    override fun endGroup() = Unit
    override fun beginPath() = path.rewind()
    override fun closePath() = path.close()
    override fun moveTo(x: Double, y: Double) = path.moveTo(x.toFloat(), y.toFloat())
    override fun lineTo(x: Double, y: Double) = path.lineTo(x.toFloat(), y.toFloat())
    override fun quadraticCurveTo(cpx: Double, cpy: Double, x: Double, y: Double) =
        path.quadTo(cpx.toFloat(), cpy.toFloat(), x.toFloat(), y.toFloat())

    override fun bezierCurveTo(cp1X: Double, cp1Y: Double, cp2X: Double, cp2Y: Double, x: Double, y: Double) =
        path.cubicTo(cp1X.toFloat(), cp1Y.toFloat(), cp2X.toFloat(), cp2Y.toFloat(), x.toFloat(), y.toFloat())

    override fun fill() = drawPath(Paint.Style.FILL)
    override fun stroke() = drawPath(Paint.Style.STROKE)

    private fun drawPath(style: Paint.Style) {
        canvas.drawPath(path, paint(style))
        path.rewind()
    }

    private fun lettering(): Paint = paint(Paint.Style.FILL).apply {
        typeface = if (font.isBold) fonts.bold else fonts.plain
        textSize = font.size.toFloat()
        textSkewX = if (font.isItalic) SLANT else 0f
        this.textAlign = Paint.Align.LEFT
    }

    override fun fillText(text: String, x: Double, y: Double) {
        if (text.isEmpty()) return
        val paint = lettering()
        val down = when (textBaseline) {
            TextBaseline.Top -> -paint.ascent() * CAPITALS
            TextBaseline.Middle -> (-paint.ascent() * CAPITALS) / 2
            TextBaseline.Bottom -> -paint.descent()
            TextBaseline.Alphabetic -> 0f
        }
        val back = when (textAlign) {
            TextAlign.Left -> 0f
            TextAlign.Center -> paint.measureText(text) / 2
            TextAlign.Right -> paint.measureText(text)
        }
        canvas.drawText(text, x.toFloat() - back, y.toFloat() + down, paint)
    }

    override fun measureText(text: String): MeasuredText {
        if (text.isEmpty()) return MeasuredText(0.0, 0.0)
        val paint = lettering()
        return MeasuredText(paint.measureText(text).toDouble(), (paint.descent() - paint.ascent()).toDouble())
    }

    override fun fillMusicFontSymbol(x: Double, y: Double, relativeScale: Double, symbol: MusicFontSymbol, centerAtPosition: Boolean?) =
        fillMusicFontSymbols(x, y, relativeScale, TabList(symbol), centerAtPosition)

    override fun fillMusicFontSymbols(
        x: Double, y: Double, relativeScale: Double, symbols: TabList<MusicFontSymbol>, centerAtPosition: Boolean?,
    ) {
        val text = buildString { for (symbol in symbols) if (symbol != MusicFontSymbol.None) appendCodePoint(symbol.value) }
        if (text.isEmpty()) return
        val paint = paint(Paint.Style.FILL).apply {
            typeface = fonts.music
            textSize = (settings.display.resources.engravingSettings.musicFontSize * relativeScale).toFloat()
            textSkewX = 0f
            this.textAlign = if (centerAtPosition == true) Paint.Align.CENTER else Paint.Align.LEFT
        }
        canvas.drawText(text, x.toFloat(), y.toFloat(), paint)
    }

    override fun beginRotate(centerX: Double, centerY: Double, angle: Double) {
        canvas.save()
        canvas.translate(centerX.toFloat(), centerY.toFloat())
        canvas.rotate(angle.toFloat())
    }

    override fun endRotate() = canvas.restore()

    companion object {
        const val ENGINE = "earshot"

        /** How tall capitals and digits are, next to the room above them. */
        private const val CAPITALS = 0.75f
        private const val SLANT = -0.2f

        /** Lets alphaTab draw with this. */
        fun register(context: Context) {
            if (Environment.renderEngines.has(ENGINE)) return
            val fonts = Fonts(
                music = Typeface.createFromAsset(context.assets, "Bravura.otf"),
                plain = ResourcesCompat.getFont(context, R.font.inter_regular)!!,
                bold = ResourcesCompat.getFont(context, R.font.inter_semibold)!!,
            )
            Environment.renderEngines.set(ENGINE, RenderEngineFactory(true) { SheetCanvas(fonts) })
        }
    }
}
