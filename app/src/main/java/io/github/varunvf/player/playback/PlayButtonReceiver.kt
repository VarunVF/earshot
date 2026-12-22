package io.github.varunvf.player.playback

import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver
import io.github.varunvf.player.EarshotApp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** Lets a headset's play button start Earshot again after it was closed. */
@OptIn(UnstableApi::class)
class PlayButtonReceiver : MediaButtonReceiver() {
    /** Android stops apps that start a music service and then play nothing, so check there's something. */
    override fun shouldStartForegroundService(context: Context, intent: Intent): Boolean {
        val queues = (context.applicationContext as EarshotApp).queues
        return runBlocking { withTimeoutOrNull(1_000) { queues.hasSomethingToPlay() } } ?: false
    }
}
