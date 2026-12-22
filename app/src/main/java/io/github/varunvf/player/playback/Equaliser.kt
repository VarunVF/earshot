package io.github.varunvf.player.playback

import android.media.audiofx.Equalizer
import kotlin.math.ln
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How much to turn each part of the sound up or down, in decibels. Phones split the sound into
 * different bands, so this is kept as points on a curve and fitted to the bands the phone has.
 */
data class EqualiserCurve(val levels: List<Float>) {
    /** The level at a frequency, on a straight line between the nearest points. */
    fun levelAt(hz: Float): Float {
        val next = POINTS.indexOfFirst { it >= hz }
        if (next == 0) return levels.first()
        if (next < 0) return levels.last()
        val low = ln(POINTS[next - 1])
        val share = (ln(hz) - low) / (ln(POINTS[next]) - low)
        return levels[next - 1] + share * (levels[next] - levels[next - 1])
    }

    fun with(point: Int, level: Float) = EqualiserCurve(levels.toMutableList().also { it[point] = level })

    override fun toString() = levels.joinToString(",")

    companion object {
        /** In hertz, from deep bass to the highest treble. */
        val POINTS = listOf(60f, 230f, 910f, 3600f, 14_000f)
        const val MAX_DB = 12f

        val Flat = EqualiserCurve(List(POINTS.size) { 0f })
        val presets = listOf(
            "Flat" to Flat,
            "More bass" to EqualiserCurve(listOf(6f, 4f, 0f, 0f, 0f)),
            "More treble" to EqualiserCurve(listOf(0f, 0f, 0f, 3f, 6f)),
            "Clearer voices" to EqualiserCurve(listOf(-3f, 0f, 4f, 3f, 0f)),
            "Small speaker" to EqualiserCurve(listOf(-6f, 3f, 2f, 2f, 3f)),
            "Quiet listening" to EqualiserCurve(listOf(5f, 2f, 0f, 2f, 4f)),
        )

        fun parse(text: String): EqualiserCurve? =
            text.split(',').mapNotNull { it.toFloatOrNull()?.coerceIn(-MAX_DB, MAX_DB) }
                .takeIf { it.size == POINTS.size }?.let(::EqualiserCurve)
    }
}

data class EqualiserSettings(val on: Boolean, val curve: EqualiserCurve)

/** Applies the equaliser to the player's sound. */
class Equaliser {
    private val _available = MutableStateFlow<Boolean?>(null)

    /** Whether this phone has an equaliser. Null until the player has started up. */
    val available: StateFlow<Boolean?> = _available.asStateFlow()

    private var effect: Equalizer? = null
    private var settings = EqualiserSettings(false, EqualiserCurve.Flat)

    fun attach(audioSessionId: Int) {
        release()
        effect = runCatching { Equalizer(0, audioSessionId) }.getOrNull()
        _available.value = effect != null
        apply(settings)
    }

    fun apply(new: EqualiserSettings) {
        settings = new
        val eq = effect ?: return
        // Another app can take the effect over, which makes these calls fail.
        runCatching {
            val (min, max) = eq.bandLevelRange.let { it[0] to it[1] }
            for (band in 0 until eq.numberOfBands) {
                val hz = eq.getCenterFreq(band.toShort()) / 1000f
                val millibels = (new.curve.levelAt(hz) * 100).toInt().coerceIn(min.toInt(), max.toInt())
                eq.setBandLevel(band.toShort(), millibels.toShort())
            }
            eq.setEnabled(new.on)
        }
    }

    fun release() {
        runCatching { effect?.release() }
        effect = null
    }
}
