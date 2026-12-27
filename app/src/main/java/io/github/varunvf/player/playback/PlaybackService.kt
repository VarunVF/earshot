package io.github.varunvf.player.playback

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Bundle
import android.os.PowerManager
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.MainActivity
import io.github.varunvf.player.PlayerWidget
import io.github.varunvf.player.R
import io.github.varunvf.player.data.SCORE_PREFIX
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Plays music in the background. Media3 turns the session into the media notification,
 * lock screen controls, and headset and Bluetooth button handling. Android Auto browses the
 * library through it too.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalCoroutinesApi::class)
class PlaybackService : MediaLibraryService() {
    private val app get() = application as EarshotApp
    private var session: MediaLibrarySession? = null
    private lateinit var player: ExoPlayer
    private lateinit var loudness: Loudness
    private lateinit var keeper: PlaybackKeeper
    private lateinit var stage: StageDirector
    private lateinit var widget: PlayerWidget.Updater
    private val headset = HashMap<HeadsetButton, PedalAction>()
    private val scope = MainScope()

    override fun onCreate() {
        super.onCreate()
        val renderers = PreciseRenderers(this) { app.practice.state.value != null }
        player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(app.scoreSounds.sources(this))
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

        widget = PlayerWidget.Updater(this, player)
        val trackDao = app.database.trackDao()
        loudness = Loudness(player)
        keeper = PlaybackKeeper(
            player,
            app.queues,
            app.scope,
            onPlayed = { trackDao.markPlayed(it, System.currentTimeMillis()) },
            onHeard = { app.database.listenDao().save(it.trackId, it.startedAt, it.heardMs, it.counted) },
            onTick = {
                checkSleepTimer()
                widget.onTick()
            },
            isOnStage = { app.onStage.value },
        )
        player.addListener(SkipUnplayable(player, app.unplayable::tryEmit))
        player.addListener(loudness)
        player.addListener(keeper)
        val stageStops = MutableStateFlow(false)
        stage = StageDirector(
            player,
            setTrim = { loudness.trimDb = it },
            setStopAfterSong = { stageStops.value = it },
            mustStop = { app.sleepTimer.state.value == SleepState.EndOfSong },
        )
        player.addListener(stage) // Before the sleep timer, which turns itself off at the end of the song.
        player.addListener(SleepAtEndOfSong()) // Before practice mode, which would start the song again.
        val shuffler = Shuffler(player)
        player.addListener(shuffler)
        app.practice.attach(player, renderers.loopSink?.let { SmoothLoops(player, it, scope, HeadRecorder(this)::record) })
        app.practice.isTimeToSleep = { (app.sleepTimer.remainingMs() == 0L).also { if (it) app.sleepTimer.cancel() } }
        // A loop never gets to the end of the song, so the end of the loop has to do.
        app.practice.isLastRepeat = { (app.sleepTimer.state.value == SleepState.EndOfSong).also { if (it) app.sleepTimer.cancel() } }
        ContextCompat.registerReceiver(this, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "earshot:practice")
        awake.setReferenceCounted(false)
        app.practice.stayAwake = { if (it) awake.acquire(LONGEST_WAIT_MS) else awake.release() }
        player.addListener(EqualiserAttacher())
        if (player.audioSessionId != C.AUDIO_SESSION_ID_UNSET) app.equaliser.attach(player.audioSessionId)
        app.livePlayer = player
        player.addListener(widget)

        scope.launch { app.settings.gainMode.collect { loudness.mode = it } }
        scope.launch { app.settings.equaliser.collect(app.equaliser::apply) }
        scope.launch {
            app.settings.resumeFromMinutes.collect {
                keeper.resumeFromMs = if (it > 0) it * 60_000L else null
                shuffler.longFromMs = keeper.resumeFromMs ?: Shuffler.USUAL_LONG_MS
            }
        }
        // Practice mode repeats the song itself, so the setlist waits.
        scope.launch {
            combine(app.onStage, app.practice.state) { on, practice -> on && practice == null }
                .distinctUntilChanged()
                .collect { stage.isOnStage = it }
        }
        scope.launch { app.settings.stagePlaysOn.collect { stage.playsOn = it } }
        for (button in HeadsetButton.entries) {
            scope.launch { app.settings.headsetAction(button).collect { headset[button] = it } }
        }
        scope.launch {
            combine(app.sleepTimer.state, stageStops) { sleep, each -> each || sleep == SleepState.EndOfSong }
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
        session = MediaLibrarySession.Builder(this, player, Callback(app, scope, ::onStageButton))
            .setSessionActivity(openApp)
            .setBitmapLoader(CacheBitmapLoader(CoverBitmapLoader(this, app.customCovers)))
            .build()

        val current = MutableStateFlow(player.currentMediaItem?.mediaId)
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                current.value = mediaItem?.mediaId
            }
        })
        scope.launch {
            current.flatMapLatest { id -> id?.toLongOrNull()?.let(trackDao::observeFavourite) ?: flowOf(null) }
                .distinctUntilChanged()
                .collect { session?.setMediaButtonPreferences(listOfNotNull(it?.let(::heart))) }
        }
    }

    /** The player pauses when headphones are unplugged, but not in the wait before a loop, when it's paused already. */
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (app.practice.state.value?.countingIn == true) app.practice.cancelCountIn()
        }
    }

    /** The heart in the notification and on the lock screen. */
    private fun heart(favourite: Boolean): CommandButton =
        CommandButton.Builder(if (favourite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
            .setDisplayName(getString(if (favourite) R.string.remove_favourite else R.string.add_favourite))
            .setSessionCommand(TOGGLE_FAVOURITE)
            .build()

    /** Does what stage mode has a headset button set to. Returns false to leave it to the player. */
    private fun onStageButton(key: KeyEvent): Boolean {
        if (app.practice.state.value?.countingIn == true && key.keyCode in PAUSE_KEYS) {
            app.practice.cancelCountIn() // The player is paused already, so it would take no notice.
            return true
        }
        if (!app.onStage.value) return false
        val button = HeadsetButton.forKey(key.keyCode) ?: return false
        val action = headset[button] ?: button.usual
        if (action == button.usual) return false
        if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) app.stageActions.tryEmit(action)
        return true
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        app.practice.close() // Its screen has gone too.
        // Swiping the app away keeps music going; stop only if nothing is playing. That includes a queue that has reached its end.
        val isOver = player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE
        if (!player.playWhenReady || player.mediaItemCount == 0 || isOver) stopSelf()
    }

    override fun onDestroy() {
        app.practice.detach()
        app.practice.isTimeToSleep = { false }
        app.practice.isLastRepeat = { false }
        unregisterReceiver(unplugged)
        app.practice.stayAwake = {}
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
        private var wasOver = true

        /** Once the queue is over, the player still means to play, so picking a song then only shows up here. */
        override fun onPlaybackStateChanged(playbackState: Int) {
            val isOver = playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED
            if (wasOver && !isOver && player.playWhenReady) startAfresh()
            wasOver = isOver
        }

        /** Turns the "end of this song" timer off once it has done its job. */
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) startAfresh()
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                if (app.sleepTimer.state.value != SleepState.EndOfSong) return
                app.practice.stop()
                app.sleepTimer.cancel()
            }
        }

        /** A timer that ran out while the music was paused shouldn't stop it now. */
        private fun startAfresh() {
            if (app.sleepTimer.remainingMs() == 0L) app.sleepTimer.cancel()
        }
    }

    private inner class EqualiserAttacher : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) = app.equaliser.attach(audioSessionId)
    }

    /** Moves on when a file can't be played, unless nothing in the queue seems to work. */
    private class SkipUnplayable(private val player: Player, private val onFailure: (Unplayable) -> Unit) : Player.Listener {
        private var failuresInARow = 0

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) failuresInARow = 0
        }

        override fun onPlayerError(error: PlaybackException) {
            failuresInARow++
            val isScore = player.currentMediaItem?.requestMetadata?.mediaUri.toString().startsWith(SCORE_PREFIX)
            player.mediaMetadata.title?.let { onFailure(Unplayable(it.toString(), isScore)) }
            if (player.hasNextMediaItem() && failuresInARow < minOf(player.mediaItemCount, 10)) {
                player.seekToNextMediaItem()
                player.prepare()
            }
        }
    }

    private class Callback(
        private val app: EarshotApp,
        private val scope: CoroutineScope,
        private val onButton: (KeyEvent) -> Boolean,
    ) : MediaLibrarySession.Callback {
        private val browser = LibraryBrowser(app.database)

        // The older onConnect can't build on its default result: that one is only a marker, and allows nothing.
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            if (session.mayBrowse(controller) || session.isMediaNotificationController(controller)) {
                val usual = result.build().availableSessionCommands
                result.setAvailableSessionCommands(usual.buildUpon().add(TOGGLE_FAVOURITE).build())
            }
            return Futures.immediateFuture(result.build())
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> = answer {
            val id = session.player.currentMediaItem?.mediaId?.toLongOrNull()
            if (customCommand != TOGGLE_FAVOURITE || id == null) return@answer SessionResult(SessionError.ERROR_NOT_SUPPORTED)
            app.database.trackDao().toggleFavourite(id)
            SessionResult(SessionResult.RESULT_SUCCESS)
        }

        override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
            val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
            return onButton(key)
        }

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
            val saved = app.queues.takeIf { it.hasSomethingToPlay() }?.loadLastUsed() ?: throw UnsupportedOperationException("Nothing to carry on with")
            if (isForPlayback) {
                mediaSession.player.shuffleModeEnabled = saved.queue.shuffle
                mediaSession.player.repeatMode = saved.queue.repeatMode
            }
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

    private companion object {
        val PAUSE_KEYS = setOf(KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP)

        /** More than the longest gap and count-in take. */
        const val LONGEST_WAIT_MS = 5 * 60_000L
        val TOGGLE_FAVOURITE = SessionCommand("io.github.varunvf.player.TOGGLE_FAVOURITE", Bundle.EMPTY)
    }
}
