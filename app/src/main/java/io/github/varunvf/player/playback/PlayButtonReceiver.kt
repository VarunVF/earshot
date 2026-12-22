package io.github.varunvf.player.playback

import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.content.IntentCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.MediaButtonReceiver
import io.github.varunvf.player.EarshotApp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** Lets a headset's play button start Earshot again after it was closed. */
@OptIn(UnstableApi::class)
class PlayButtonReceiver : MediaButtonReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        // Already running, so there's no service to start. The home screen widget gets here too.
        val player = (context.applicationContext as EarshotApp).livePlayer
        if (player == null || player.mediaItemCount == 0) {
            super.onReceive(context, intent)
            return
        }
        val key = intent?.let { IntentCompat.getParcelableExtra(it, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) } ?: return
        if (key.action != KeyEvent.ACTION_DOWN || key.repeatCount != 0) return
        when (key.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY -> Util.handlePlayButtonAction(player)
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> Util.handlePlayPauseButtonAction(player)
        }
    }

    /** Android stops apps that start a music service and then play nothing, so check there's something. */
    override fun shouldStartForegroundService(context: Context, intent: Intent): Boolean {
        val queues = (context.applicationContext as EarshotApp).queues
        return runBlocking { withTimeoutOrNull(1_000) { queues.hasSomethingToPlay() } } ?: false
    }
}
