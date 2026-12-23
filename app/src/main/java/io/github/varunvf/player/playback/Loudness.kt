package io.github.varunvf.player.playback

import android.media.audiofx.LoudnessEnhancer
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/** Sets how loud the player is, from the song's ReplayGain tags, stage mode and the sleep timer's fade. */
@OptIn(UnstableApi::class)
class Loudness(private val player: ExoPlayer) : Player.Listener {
    var mode = GainMode.Off
        set(value) {
            field = value
            apply()
        }

    /** 1 for normal, down to 0 for silent. */
    var fade = 1f
        set(value) {
            field = value
            apply()
        }

    /** Decibels to add on top, which stage mode sets for each song. */
    var trimDb = 0
        set(value) {
            field = value
            apply()
        }

    private var tags = GainTags()
    private var enhancer: LoudnessEnhancer? = null

    override fun onTracksChanged(tracks: Tracks) {
        tags = ReplayGain.read(tracks)
        apply()
    }

    override fun onAudioSessionIdChanged(audioSessionId: Int) {
        release()
        apply()
    }

    private fun apply() {
        val gain = ReplayGain.gainFor(tags, mode).trimmed(trimDb)
        player.volume = gain.volume * fade
        // The effect isn't available on every phone. Without it, quiet songs just stay quiet.
        runCatching {
            if (gain.boostMillibels > 0 && enhancer == null) enhancer = LoudnessEnhancer(player.audioSessionId)
            enhancer?.setTargetGain(gain.boostMillibels)
            enhancer?.setEnabled(gain.boostMillibels > 0)
        }
    }

    fun release() {
        runCatching { enhancer?.release() }
        enhancer = null
    }
}
