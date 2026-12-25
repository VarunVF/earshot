package io.github.varunvf.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.PowerManager
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.createBitmap
import androidx.media3.common.Player
import io.github.varunvf.player.data.CoverLoader.CoverSize
import io.github.varunvf.player.playback.PlayButtonReceiver
import io.github.varunvf.player.playback.outsideSong
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Shows what's playing on the home screen, the way the mini-player does in the app. */
class PlayerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        refresh(context)?.let(::stayAwakeFor)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val forward = when (intent.action) {
            ACTION_PREVIOUS -> false
            ACTION_NEXT -> true
            else -> return
        }
        val app = context.applicationContext as EarshotApp
        val player = app.livePlayer?.takeIf { it.mediaItemCount > 0 }
        if (player != null) {
            if (forward) player.seekToNext() else player.seekToPrevious()
            return
        }
        // Earshot was closed. Picks the song without starting it, as when the player is paused.
        stayAwakeFor(
            app.scope.launch {
                app.queues.skip(forward)
                refresh(app)?.join()
            },
        )
    }

    /** Android can close the app as soon as a broadcast has been handled, so this says to wait. */
    private fun stayAwakeFor(job: Job) {
        val pending = goAsync() ?: return
        job.invokeOnCompletion { pending.finish() }
    }

    companion object {
        private const val ACTION_PREVIOUS = "io.github.varunvf.player.widget.PREVIOUS"
        private const val ACTION_NEXT = "io.github.varunvf.player.widget.NEXT"

        /** Redraws every copy of the widget. Call it on the main thread. */
        fun refresh(context: Context): Job? {
            val app = context.applicationContext as EarshotApp
            val manager = AppWidgetManager.getInstance(app)
            val widgets = ComponentName(app, PlayerWidget::class.java)
            if (manager.getAppWidgetIds(widgets).isEmpty()) return null
            val player = app.livePlayer
            val playing = player?.isPlaying == true
            val position = player?.currentPosition ?: 0
            val playingId = player?.currentMediaItem?.mediaId?.toLongOrNull()
            val outside = player?.currentMediaItem?.outsideSong()
            return app.scope.launch {
                val saved = if (playingId == null && outside == null) app.queues.peekLastUsed() else null
                val track = outside ?: if (playingId != null) app.database.trackDao().get(playingId) else saved?.run { tracks.getOrNull(queue.currentIndex) }
                val played = fraction(saved?.queue?.positionMs ?: position, track?.durationMs ?: 0)
                val cover = track?.let { app.covers.load(it, CoverSize.Row).bitmap?.let(::rounded) }
                manager.updateAppWidget(widgets, views(app, track?.title, track?.artist, cover, playing, played))
            }
        }

        /** How much of a song has played, from 0 to 1. */
        private fun fraction(positionMs: Long, durationMs: Long): Float =
            if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

        /** The middle of [cover], with corners as round as the mini-player's. Widgets can't round an image themselves. */
        private fun rounded(cover: Bitmap): Bitmap {
            val side = minOf(cover.width, cover.height)
            val image = createBitmap(side, side)
            val shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            shader.setLocalMatrix(Matrix().apply { setTranslate((side - cover.width) / 2f, (side - cover.height) / 2f) })
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
            val corner = side * 10f / 44f
            Canvas(image).drawRoundRect(0f, 0f, side.toFloat(), side.toFloat(), corner, corner, paint)
            return image
        }

        internal fun views(context: Context, title: String?, artist: String?, cover: Bitmap?, playing: Boolean, played: Float) =
            RemoteViews(context.packageName, R.layout.widget_player).apply {
                setTextViewText(R.id.widget_title, title ?: context.getString(R.string.app_name))
                val under = artist ?: if (title == null) context.getString(R.string.widget_idle) else null
                setTextViewText(R.id.widget_artist, under.orEmpty())
                setViewVisibility(R.id.widget_artist, if (under == null) View.GONE else View.VISIBLE)
                setProgressBar(R.id.widget_line, 1000, (played * 1000).toInt(), false)
                if (cover != null) setImageViewBitmap(R.id.widget_cover, cover)
                else setImageViewResource(R.id.widget_cover, R.drawable.widget_cover)
                setImageViewResource(R.id.widget_play, if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
                setContentDescription(
                    R.id.widget_play,
                    context.getString(if (playing) R.string.widget_pause else R.string.widget_play),
                )
                setOnClickPendingIntent(R.id.widget_root, openApp(context))
                setOnClickPendingIntent(R.id.widget_play, playPause(context))
                setOnClickPendingIntent(R.id.widget_previous, action(context, ACTION_PREVIOUS))
                setOnClickPendingIntent(R.id.widget_next, action(context, ACTION_NEXT))
            }

        private fun openApp(context: Context) =
            PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

        private fun playPause(context: Context): PendingIntent {
            val press = Intent(Intent.ACTION_MEDIA_BUTTON)
                .setComponent(ComponentName(context, PlayButtonReceiver::class.java))
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            return PendingIntent.getBroadcast(context, 2, press, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        private fun action(context: Context, name: String) = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, PlayerWidget::class.java).setAction(name),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** Redraws the widget when the song changes, starts or stops, and now and then to move its line along. */
    class Updater(private val context: Context, private val player: Player) : Player.Listener {
        private val power = context.getSystemService(PowerManager::class.java)
        private var drawnAt = 0L
        private var drawnPosition = 0L

        override fun onEvents(player: Player, events: Player.Events) {
            val moved = events.contains(Player.EVENT_POSITION_DISCONTINUITY) && !player.isPlaying
            if (moved || events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED)) draw()
        }

        /** Call every second or so while music plays. */
        fun onTick() {
            if (!power.isInteractive) return
            val since = SystemClock.elapsedRealtime() - drawnAt
            val jumped = abs(player.currentPosition - drawnPosition - since) > JUMP_MS
            if (since >= if (jumped) SOON_MS else LINE_EVERY_MS) draw()
        }

        private fun draw() {
            drawnAt = SystemClock.elapsedRealtime()
            drawnPosition = player.currentPosition
            refresh(context)
        }

        private companion object {
            /** Each redraw starts a long title's scrolling over, so this leaves time to read it. */
            const val LINE_EVERY_MS = 20_000L
            const val SOON_MS = 5_000L
            const val JUMP_MS = 15_000L
        }
    }
}
