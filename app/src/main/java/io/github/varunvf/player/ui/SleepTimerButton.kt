package io.github.varunvf.player.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.playback.SleepState
import io.github.varunvf.player.playback.SleepTimer
import kotlinx.coroutines.delay

@Composable
fun SleepTimerButton(timer: SleepTimer) {
    val state by timer.state.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val on = state != SleepState.Off
    IconButton(onClick = { open = true }) {
        Icon(
            if (on) Icons.Filled.Bedtime else Icons.Outlined.Bedtime,
            contentDescription = if (on) "Sleep timer is on" else "Sleep timer",
            tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (!open) return

    val left by produceState(timer.remainingMs(), state) {
        while (true) {
            value = timer.remainingMs()
            delay(1_000)
        }
    }
    fun choose(action: () -> Unit) {
        open = false
        action()
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Sleep timer") },
        text = {
            Column {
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
            if (on) TextButton(onClick = { choose(timer::cancel) }) { Text("Turn off") }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Close") } },
    )
}
