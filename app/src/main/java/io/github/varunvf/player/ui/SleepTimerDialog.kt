package io.github.varunvf.player.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.playback.SleepState
import io.github.varunvf.player.playback.SleepTimer
import kotlinx.coroutines.delay

@Composable
fun SleepTimerDialog(timer: SleepTimer, onDismiss: () -> Unit) {
    val state by timer.state.collectAsStateWithLifecycle()
    val lifecycle = shownLifecycle()
    val left by produceState(timer.remainingMs(), state) {
        while (true) {
            lifecycle.awaitShown()
            value = timer.remainingMs()
            delay(1_000)
        }
    }
    fun choose(action: () -> Unit) {
        onDismiss()
        action()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sleep timer") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (state) {
                    SleepState.Off -> Text("Pause the music after")
                    SleepState.EndOfSong -> Text("The music stops at the end of this song")
                    is SleepState.At -> Text("The music fades out in ${formatPosition(left ?: 0)}")
                }
                for (minutes in listOf(15, 30, 45, 60, 90)) {
                    TextButton(onClick = { choose { timer.startMinutes(minutes) } }, Modifier.fillMaxWidth()) {
                        Text("$minutes minutes", Modifier.fillMaxWidth())
                    }
                }
                TextButton(onClick = { choose(timer::startEndOfSong) }, Modifier.fillMaxWidth()) {
                    Text("The end of this song", Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            if (state != SleepState.Off) TextButton(onClick = { choose(timer::cancel) }) { Text("Turn off") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
