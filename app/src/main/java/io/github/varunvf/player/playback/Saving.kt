package io.github.varunvf.player.playback

import android.database.SQLException
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Writes something down while music plays. That can fail, such as when the phone is full, which mustn't stop the music. */
suspend fun trySave(save: suspend () -> Unit) {
    try {
        save()
    } catch (e: SQLException) {
        Log.w("Earshot", "Couldn't save", e)
    }
}

/** Like [trySave], without waiting for it. */
fun CoroutineScope.launchSave(save: suspend () -> Unit): Job = launch { trySave(save) }
