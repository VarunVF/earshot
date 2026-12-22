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
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.MainActivity
import io.github.varunvf.player.PlayerWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Plays music in the background. Media3 turns the session into the media notification,
 * lock screen controls, and headset and Bluetooth button handling. Android Auto browses the
 * library through it too.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val app get() = application as EarshotApp
    private var session: MediaLibrarySession? = null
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
            app.scope,
            onPlayed = { trackDao.markPlayed(it, System.currentTimeMillis()) },
            onHeard = { app.database.listenDao().save(it.trackId, it.startedAt, it.heardMs, it.counted) },
            onTick = ::checkSleepTimer,
        )
        player.addListener(SkipUnplayable(player))
        player.addListener(loudness)
        player.addListener(keeper)
        player.addListener(SleepAtEndOfSong()) // Before practice mode, which would start the song again.
        player.addListener(ReadyNextSong(player) { app.stopAfterEachSong.value && app.practice.state.value == null })
        app.practice.attach(player)
        player.addListener(EqualiserAttacher())
        if (player.audioSessionId != C.AUDIO_SESSION_ID_UNSET) app.equaliser.attach(player.audioSessionId)
        app.livePlayer = player
        player.addListener(PlayerWidget.Updater(this))

        scope.launch { app.settings.gainMode.collect { loudness.mode = it } }
        scope.launch { app.settings.equaliser.collect(app.equaliser::apply) }
        scope.launch {
            app.settings.resumeFromMinutes.collect { keeper.resumeFromMs = if (it > 0) it * 60_000L else null }
        }
        scope.launch {
            combine(app.sleepTimer.state, app.stopAfterEachSong) { sleep, each -> each || sleep == SleepState.EndOfSong }
                .collect {
                    loudness.fade = app.sleepTimer.fade()
                    app.practice.stopAfterSong = it
                }
        }

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaLibrarySession.Builder(this, player, Callback(app, scope))
            .setSessionActivity(openApp)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away keeps music going; stop only if nothing is playing.
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        app.practice.detach()
        keeper.release()
        loudness.release()
        app.equaliser.release()
        app.livePlayer = null
        PlayerWidget.refresh(this)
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

    private inner class EqualiserAttacher : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) = app.equaliser.attach(audioSessionId)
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

    private class Callback(private val app: EarshotApp, private val scope: CoroutineScope) : MediaLibrarySession.Callback {
        private val browser = LibraryBrowser(app.database)

        private fun isEarshot(controller: MediaSession.ControllerInfo) = controller.packageName == app.packageName

        /** Android Auto, the system and apps the user trusts with their notifications. Not just any app. */
        private fun MediaSession.mayBrowse(controller: MediaSession.ControllerInfo) =
            isEarshot(controller) || controller.isTrusted || isAutoCompanionController(controller) || isAutomotiveController(controller)

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = answer {
            resolve(mediaSession, controller, mediaItems)?.tracksAsItems()?.toMutableList() ?: fromEarshot(controller, mediaItems)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = answer {
            val picked = resolve(mediaSession, controller, mediaItems)
            if (picked == null) {
                MediaSession.MediaItemsWithStartPosition(fromEarshot(controller, mediaItems), startIndex, startPositionMs)
            } else {
                app.queues.start(picked.name, asNew = false)
                MediaSession.MediaItemsWithStartPosition(picked.tracksAsItems(), picked.index, C.TIME_UNSET)
            }
        }

        /** Media items from Earshot's screens carry their file address in requestMetadata; give it to the player. */
        private fun fromEarshot(controller: MediaSession.ControllerInfo, items: List<MediaItem>): MutableList<MediaItem> {
            if (!isEarshot(controller)) throw UnsupportedOperationException("Only songs from the library can be played")
            return items.map { it.buildUpon().setUri(it.requestMetadata.mediaUri).build() }.toMutableList()
        }

        /** The songs for something picked or asked for in Android Auto. */
        private suspend fun resolve(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            items: List<MediaItem>,
        ): Selection? {
            val item = items.singleOrNull() ?: return null
            if (item.requestMetadata.mediaUri != null || !session.mayBrowse(controller)) return null
            val query = item.requestMetadata.searchQuery
            return if (query != null) browser.selectBySearch(query) else browser.select(item.mediaId)
        }

        private fun Selection.tracksAsItems() = tracks.map { it.toMediaItem() }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> = answer {
            if (session.mayBrowse(browser)) LibraryResult.ofItem(this.browser.root, params)
            else LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = answer {
            val item = if (session.mayBrowse(browser)) this.browser.item(mediaId) else null
            item?.let { LibraryResult.ofItem(it, null) } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = answer {
            val children = if (session.mayBrowse(browser)) this.browser.children(parentId) else null
            children?.let { LibraryResult.ofItemList(it.page(page, pageSize), params) }
                ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = answer {
            if (session.mayBrowse(browser)) {
                session.notifySearchResultChanged(browser, query, this.browser.search(query).size, params)
                LibraryResult.ofVoid()
            } else {
                LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED)
            }
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = answer {
            if (session.mayBrowse(browser)) LibraryResult.ofItemList(this.browser.search(query).page(page, pageSize), params)
            else LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED)
        }

        private fun <T> List<T>.page(page: Int, size: Int): List<T> =
            drop((page.toLong() * size).coerceAtMost(this.size.toLong()).toInt()).take(size)

        /** Play pressed on a headset or in the notification area after Earshot was closed. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = answer {
            val saved = app.queues.loadLastUsed() ?: throw UnsupportedOperationException("Nothing to carry on with")
            MediaSession.MediaItemsWithStartPosition(
                saved.tracks.map { it.toMediaItem() },
                saved.queue.currentIndex,
                saved.queue.positionMs,
            )
        }

        /** Answers at once if [work] has nothing to wait for, or else when it's done. */
        private fun <T> answer(work: suspend () -> T): ListenableFuture<T> {
            val future = SettableFuture.create<T>()
            scope.launch(Dispatchers.Main.immediate) { runCatching { work() }.fold(future::set, future::setException) }
            return future
        }
    }
}
