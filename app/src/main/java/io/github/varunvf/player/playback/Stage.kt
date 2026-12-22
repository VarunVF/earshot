package io.github.varunvf.player.playback

import android.view.KeyEvent
import androidx.media3.common.Player

enum class PedalAction(val label: String) {
    PlayPause("Play or pause"),
    Next("Next song"),
    Previous("Previous song"),
    Restart("Back to the start of the song"),
    ScrollDown("Scroll the lyrics down"),
    ScrollUp("Scroll the lyrics up"),
    Nothing("Nothing"),
}

/** The two pedals of a page turner, which types keys like a keyboard does. */
enum class Pedal(val label: String, val usual: PedalAction, private val keys: Set<Int>) {
    Forward(
        "Right pedal",
        PedalAction.PlayPause,
        setOf(
            KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_ENTER,
        ),
    ),
    Back(
        "Left pedal",
        PedalAction.Restart,
        setOf(
            KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DEL,
        ),
    ),
    ;

    companion object {
        /** Which pedal types this key. Pedals differ, and many can be switched between sets of keys. */
        fun forKey(keyCode: Int): Pedal? = entries.firstOrNull { keyCode in it.keys }
    }
}

/** On stage, moves to the next song without starting it, so it's ready when the performer is. */
class ReadyNextSong(private val player: Player, private val isOnStage: () -> Boolean) : Player.Listener {
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        val songEnded = !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
        if (songEnded && isOnStage()) player.seekToNextMediaItem()
    }
}
