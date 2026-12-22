package io.github.varunvf.player.playback

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface SleepState {
    data object Off : SleepState
    data object EndOfSong : SleepState

    /** [endsAt] is on the clock that counts time since the phone started. */
    data class At(val endsAt: Long) : SleepState
}

/** Pauses the music later. The music fades out first when it's set by time. */
class SleepTimer(private val clock: () -> Long = SystemClock::elapsedRealtime) {
    private val _state = MutableStateFlow<SleepState>(SleepState.Off)
    val state: StateFlow<SleepState> = _state.asStateFlow()

    fun startMinutes(minutes: Int) {
        _state.value = SleepState.At(clock() + minutes * 60_000L)
    }

    fun startEndOfSong() {
        _state.value = SleepState.EndOfSong
    }

    fun cancel() {
        _state.value = SleepState.Off
    }

    fun remainingMs(): Long? = (_state.value as? SleepState.At)?.let { (it.endsAt - clock()).coerceAtLeast(0) }

    /** How loud to play now, from 1 down to 0 when it's time to stop. */
    fun fade(): Float = remainingMs()?.let { (it / FADE_MS).coerceIn(0f, 1f) } ?: 1f

    private companion object {
        const val FADE_MS = 15_000f
    }
}
