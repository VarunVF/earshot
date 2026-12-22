package io.github.varunvf.player.playback

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.PracticeDao
import kotlin.math.pow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PracticeState(
    val practice: Practice,
    /** The speed now, which the speed trainer raises as it goes. */
    val speed: Int,
    val repeatsDone: Int = 0,
    val countingIn: Boolean = false,
)

/**
 * Practice mode for the song that's playing: its own speed and key, and a part that repeats.
 * The next song plays normally. Runs on the main thread, like the player.
 */
@OptIn(UnstableApi::class)
class PracticeController(
    private val dao: PracticeDao,
    private val scope: CoroutineScope,
    private val clicker: Clicker = AudioClicker(),
    looper: Looper = Looper.getMainLooper(),
) : Player.Listener {
    private val _state = MutableStateFlow<PracticeState?>(null)

    /** Null when practice mode is off. */
    val state: StateFlow<PracticeState?> = _state.asStateFlow()

    /** Whether songs stop at their end when practice mode is off, as the sleep timer can ask for. */
    var stopAfterSong = false
        set(value) {
            field = value
            if (_state.value == null) player?.pauseAtEndOfMediaItems = value
        }

    private val handler = Handler(looper)
    private var player: ExoPlayer? = null
    private var loopEnd: PlayerMessage? = null
    private val startMusic = Runnable {
        setCountingIn(false)
        player?.play()
    }

    fun attach(player: ExoPlayer) {
        this.player = player
        player.addListener(this)
    }

    fun detach() {
        stop()
        player?.removeListener(this)
        player = null
    }

    /** Turns practice mode on for the current song, set up as it was last time. */
    fun start() {
        val trackId = currentTrackId() ?: return
        scope.launch {
            val practice = dao.get(trackId) ?: Practice(trackId)
            if (currentTrackId() != trackId) return@launch
            _state.value = PracticeState(practice, practice.speedAfter(0))
            player?.pauseAtEndOfMediaItems = true
            applySpeed()
            watchLoopEnd()
        }
    }

    fun stop() {
        if (_state.value == null) return
        cancelCountIn()
        _state.value = null
        loopEnd?.cancel()
        loopEnd = null
        player?.playbackParameters = PlaybackParameters.DEFAULT
        player?.pauseAtEndOfMediaItems = stopAfterSong
    }

    fun change(edit: (Practice) -> Practice) {
        val old = _state.value ?: return
        val new = edit(old.practice).sensible()
        // Changing the speed or the loop starts the trainer over.
        val restart = listOf<(Practice) -> Any?>({ it.speed }, { it.loopStartMs }, { it.loopEndMs }, { it.trainer })
            .any { it(old.practice) != it(new) }
        val repeats = if (restart) 0 else old.repeatsDone
        _state.value = old.copy(practice = new, repeatsDone = repeats, speed = new.speedAfter(repeats))
        applySpeed()
        watchLoopEnd()
        scope.launch { dao.save(new) }
    }

    /** Moves to the start of the part that repeats. */
    fun goToLoopStart() {
        val practice = _state.value?.practice ?: return
        player?.seekTo(practice.loopStartMs ?: 0)
    }

    /** Starts the music, after the count-in if there is one. */
    fun play() {
        val state = _state.value
        val player = player ?: return
        if (state == null || state.practice.countInBeats == 0) {
            player.play()
            return
        }
        cancelCountIn()
        val beatMs = CountIn.beatMs(state.practice.bpm, state.speed)
        setCountingIn(true)
        clicker.play(state.practice.countInBeats, beatMs)
        handler.postDelayed(startMusic, beatMs * state.practice.countInBeats)
    }

    fun cancelCountIn() {
        handler.removeCallbacks(startMusic)
        clicker.stop()
        setCountingIn(false)
    }

    private fun setCountingIn(on: Boolean) {
        _state.value = _state.value?.copy(countingIn = on)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (mediaItem?.mediaId?.toLongOrNull() != _state.value?.practice?.trackId) stop()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) repeat()
        // Something else started the music, such as a headset button.
        if (playWhenReady && _state.value?.countingIn == true) cancelCountIn()
    }

    /** Goes back to the start of the loop. */
    private fun repeat() {
        val state = _state.value ?: return
        val player = player ?: return
        val repeats = state.repeatsDone + 1
        _state.value = state.copy(repeatsDone = repeats, speed = state.practice.speedAfter(repeats))
        applySpeed()
        if (state.practice.countInBeats > 0) player.pause()
        player.seekTo(state.practice.loopStartMs ?: 0)
        play()
    }

    /** Asks the player to say when it reaches the end of the loop. The end of the song is reported anyway. */
    private fun watchLoopEnd() {
        loopEnd?.cancel()
        loopEnd = null
        val player = player ?: return
        val end = _state.value?.practice?.loopEndMs ?: return
        if (player.duration != C.TIME_UNSET && end >= player.duration) return
        loopEnd = player.createMessage { _, _ -> repeat() }
            .setLooper(handler.looper)
            .setPosition(player.currentMediaItemIndex, end)
            .setDeleteAfterDelivery(false)
            .send()
    }

    private fun applySpeed() {
        val state = _state.value ?: return
        player?.playbackParameters = PlaybackParameters(state.speed / 100f, 2f.pow(state.practice.semitones / 12f))
    }

    private fun currentTrackId(): Long? = player?.currentMediaItem?.mediaId?.toLongOrNull()

    companion object {
        val SPEEDS = 25..200
        val SEMITONES = -12..12
        const val SHORTEST_LOOP_MS = 500L

        /** Keeps every value in range, and drops a loop end that isn't after its start. */
        fun Practice.sensible(): Practice {
            val start = loopStartMs?.coerceAtLeast(0)
            return copy(
                speed = speed.coerceIn(SPEEDS),
                semitones = semitones.coerceIn(SEMITONES),
                loopStartMs = start,
                loopEndMs = loopEndMs?.takeIf { it >= (start ?: 0) + SHORTEST_LOOP_MS },
                bpm = bpm.coerceIn(30, 300),
                trainerTarget = trainerTarget.coerceIn(SPEEDS),
                trainerStep = trainerStep.coerceIn(1, 50),
                trainerRepeats = trainerRepeats.coerceIn(1, 50),
            )
        }
    }
}
