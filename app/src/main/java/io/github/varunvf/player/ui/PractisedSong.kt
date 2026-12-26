package io.github.varunvf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.Track

/** The song of a screen that's open while it's practised. Null if another one is playing. */
class PractisedSong(val song: Track?, val leave: () -> Unit)

/**
 * Turns practice mode on for a screen, set up as the song was last left, and keeps the phone awake. Leaving goes back
 * to playing normally, unless the song was being practised before. [onLeave] comes first, for putting things back.
 */
@Composable
fun rememberPractisedSong(vm: MainViewModel, trackId: Long, onBack: () -> Unit, onLeave: () -> Unit = {}): PractisedSong {
    val track by vm.currentTrack.collectAsStateWithLifecycle()
    val practice by vm.practice.state.collectAsStateWithLifecycle()
    val song = track?.takeIf { it.id == trackId }
    // Practice mode ends when the next song starts, and this is for the song that was practised.
    val over = song == null || practice == null
    val shown = remember { mutableStateOf(false) }
    val left = remember { mutableStateOf(false) }
    var started by rememberSaveable { mutableStateOf(false) }
    val leave = {
        // Closing practice mode below makes it over while this screen fades out, which mustn't go back a second time.
        shown.value = false
        left.value = true
        onLeave()
        if (started) vm.practice.close()
        onBack()
    }
    LaunchedEffect(Unit) {
        if (vm.practice.state.value?.practice?.trackId != trackId) {
            started = true
            vm.startPractising(trackId)
            // Another song has come on since, such as while the tuner was open. There's nothing to show here.
            // Going back while practice mode is starting stops it too, and that mustn't go back a second time.
            if (!left.value && vm.practice.state.value?.practice?.trackId != trackId) leave()
        }
    }
    BackHandler { leave() }
    LaunchedEffect(over) { if (over && shown.value) leave() else if (!over) shown.value = true }
    KeepScreenOn()
    return PractisedSong(song, leave)
}
