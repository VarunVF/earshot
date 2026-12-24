package io.github.varunvf.player.score

import io.github.varunvf.player.data.SongTuning
import io.github.varunvf.player.tuner.Instrument
import io.github.varunvf.player.tuner.Tuning

/** How the strings of a text tab are tuned: as the letters beside them say, or as the user says the song is. */
class TabTuning(
    private val stringCount: Int,
    /** What the letters say. Null if there aren't any. */
    val written: Tuning?,
    private val song: SongTuning?,
    /** Whether the user would rather use the song's tuning than the letters, for this tab. */
    val prefersSong: Boolean,
) {
    /** The song's tuning, if it's for as many strings as the tab has. A bass tab can't use a guitar's. */
    val songs: Tuning? = song?.tuning?.takeIf { it.strings.size == stringCount }

    /** Whether the letters say something other than the song does. They don't say how high the strings are. */
    val differs: Boolean = songs != null && written != null && songs.strings.map { it.mod(12) } != written.strings.map { it.mod(12) }

    /** Null for the instrument's usual tuning. */
    val used: Tuning? = if (songs != null && (!differs || prefersSong)) songs else written

    /** Letters can't show a capo, so it's always the song's. Without a tuning, it's taken to be for a guitar. */
    val capo: Int = if (songs != null || song?.tuning == null && stringCount == GUITAR_STRINGS) song?.capo ?: 0 else 0

    val instrument: Instrument get() = (used ?: songs)?.instrument ?: if (stringCount == GUITAR_STRINGS) Instrument.Guitar else Instrument.Bass

    private companion object {
        const val GUITAR_STRINGS = 6
    }
}
