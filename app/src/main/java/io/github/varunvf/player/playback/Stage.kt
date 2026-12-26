package io.github.varunvf.player.playback

import android.os.Bundle
import android.view.KeyEvent
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline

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

/** The buttons on a headset, which stage mode can give other jobs. */
enum class HeadsetButton(val label: String, val usual: PedalAction, private val keys: Set<Int>) {
    Play(
        "Play button",
        PedalAction.PlayPause,
        setOf(
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
        ),
    ),
    Next("Next button", PedalAction.Next, setOf(KeyEvent.KEYCODE_MEDIA_NEXT)),
    Previous("Previous button", PedalAction.Previous, setOf(KeyEvent.KEYCODE_MEDIA_PREVIOUS)),
    ;

    companion object {
        fun forKey(keyCode: Int): HeadsetButton? = entries.firstOrNull { keyCode in it.keys }
    }
}

/** How stage mode plays one song of a setlist. It travels with the song to the player. */
data class StageOptions(val startMs: Long = 0, val trimDb: Int = 0, val playsOn: Boolean? = null) {
    fun toBundle() = Bundle().apply {
        putLong(START, startMs)
        putInt(TRIM, trimDb)
        playsOn?.let { putBoolean(PLAYS_ON, it) }
    }

    companion object {
        private const val START = "earshot.stage.start"
        private const val TRIM = "earshot.stage.trim"
        private const val PLAYS_ON = "earshot.stage.plays_on"
        val TRIMS = -12..12

        /** Whether the song was queued for stage mode. */
        fun isOn(item: MediaItem?): Boolean = item?.mediaMetadata?.extras?.containsKey(START) == true

        fun of(item: MediaItem?): StageOptions {
            val extras = item?.mediaMetadata?.extras ?: return StageOptions()
            return StageOptions(
                extras.getLong(START),
                extras.getInt(TRIM),
                if (extras.containsKey(PLAYS_ON)) extras.getBoolean(PLAYS_ON) else null,
            )
        }
    }
}

/**
 * Plays a setlist the way each song asks. After a song it either waits with the next one ready,
 * or goes straight on. Songs that start partway in are moved there before they're heard.
 */
class StageDirector(
    private val player: Player,
    private val setTrim: (Int) -> Unit,
    private val setStopAfterSong: (Boolean) -> Unit,
    /** Whether something else, such as the sleep timer, wants the music to end with this song. */
    private val mustStop: () -> Boolean = { false },
) : Player.Listener {
    var isOnStage = false
        set(value) {
            field = value
            refresh()
        }

    /** What songs do that don't say. */
    var playsOn = false
        set(value) {
            field = value
            refresh()
        }

    private val current get() = StageOptions.of(player.currentMediaItem)

    private fun next(): StageOptions? =
        player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let { StageOptions.of(player.getMediaItemAt(it)) }

    private fun refresh() {
        setTrim(if (isOnStage) current.trimDb else 0)
        // Stopping first also gives time to skip the start of the next song. Otherwise there's no gap.
        setStopAfterSong(isOnStage && (!(current.playsOn ?: playsOn) || (next()?.startMs ?: 0) > 0))
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) = refresh()

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        refresh()
        val start = StageOptions.of(mediaItem).startMs
        if (isOnStage && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && player.currentPosition < start) player.seekTo(start)
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        val songEnded = !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
        if (!songEnded || !isOnStage || !player.hasNextMediaItem()) return
        val goOn = (current.playsOn ?: playsOn) && !mustStop()
        player.seekToNextMediaItem()
        if (goOn) player.play()
    }
}
