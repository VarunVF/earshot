package io.github.varunvf.player.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Plays music in the background. Media3 turns the session into the media notification,
 * lock screen controls, and headset and Bluetooth button handling.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val app get() = application as EarshotApp
    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var loudness: Loudness
    private lateinit var keeper: PlaybackKeeper
    private val scope = MainScope()

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true) // Pause when headphones are unplugged.
            .setWakeMode(C.WAKE_MODE_LOCAL) // Keep the CPU awake while the screen is off.
            .build()

        val trackDao = app.database.trackDao()
        loudness = Loudness(player)
        keeper = PlaybackKeeper(
            player,
            app.queues,
            scope,
            onPlayed = { trackDao.markPlayed(it, System.currentTimeMillis()) },
            onTick = ::checkSleepTimer,
        )
        player.addListener(SkipUnplayable(player))
        player.addListener(loudness)
        player.addListener(keeper)
        player.addListener(SleepAtEndOfSong()) // Before practice mode, which would start the song again.
        app.practice.attach(player)

        scope.launch { app.settings.gainMode.collect { loudness.mode = it } }
        scope.launch {
            app.settings.resumeFromMinutes.collect { keeper.resumeFromMs = if (it > 0) it * 60_000L else null }
        }
        scope.launch {
            app.sleepTimer.state.collect { state ->
                loudness.fade = app.sleepTimer.fade()
                app.practice.stopAfterSong = state == SleepState.EndOfSong
            }
        }

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(Callback(app, scope))
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away keeps music going; stop only if nothing is playing.
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        app.practice.detach()
        keeper.save()
        loudness.release()
        session?.release()
        session = null
        player.release()
        scope.cancel()
        super.onDestroy()
    }

    private fun checkSleepTimer() {
        val left = app.sleepTimer.remainingMs() ?: return
        if (left == 0L) {
            app.practice.cancelCountIn()
            player.pause()
            app.sleepTimer.cancel() // Also brings the volume back for next time.
        } else {
            loudness.fade = app.sleepTimer.fade()
        }
    }

    private inner class SleepAtEndOfSong : Player.Listener {
        /** Turns the "end of this song" timer off once it has done its job. */
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                if (app.sleepTimer.state.value != SleepState.EndOfSong) return
                app.practice.stop()
                app.sleepTimer.cancel()
            }
        }

        /** A timer that ran out while the music was paused shouldn't stop it now. */
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying && app.sleepTimer.remainingMs() == 0L) app.sleepTimer.cancel()
        }
    }

    /** Moves on when a file can't be played, unless nothing in the queue seems to work. */
    private class SkipUnplayable(private val player: Player) : Player.Listener {
        private var failuresInARow = 0

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) failuresInARow = 0
        }

        override fun onPlayerError(error: PlaybackException) {
            failuresInARow++
            if (player.hasNextMediaItem() && failuresInARow < minOf(player.mediaItemCount, 10)) {
                player.seekToNextMediaItem()
                player.prepare()
            }
        }
    }

    private class Callback(private val app: EarshotApp, private val scope: CoroutineScope) : MediaSession.Callback {
        /** Media items from the UI carry their file address in requestMetadata; give it to the player. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val resolved = mediaItems.map { item ->
                val uri = item.requestMetadata.mediaUri ?: item.localConfiguration?.uri
                if (uri == null) item else item.buildUpon().setUri(uri).build()
            }.toMutableList()
            return Futures.immediateFuture(resolved)
        }

        /** Play pressed on a headset or in the notification area after Earshot was closed. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch {
                val saved = runCatching { app.queues.loadLastUsed() }.getOrNull()
                if (saved == null) {
                    future.setException(UnsupportedOperationException("Nothing to carry on with"))
                } else {
                    future.set(
                        MediaSession.MediaItemsWithStartPosition(
                            saved.tracks.map { it.toMediaItem() },
                            saved.queue.currentIndex,
                            saved.queue.positionMs,
                        ),
                    )
                }
            }
            return future
        }
    }
}
