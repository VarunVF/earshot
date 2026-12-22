package io.github.varunvf.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.KeyEvent
import android.widget.RemoteViews
import androidx.media3.common.Player
import io.github.varunvf.player.data.CoverLoader.CoverSize
import io.github.varunvf.player.playback.PlayButtonReceiver
import kotlinx.coroutines.launch

/** Shows what's playing on the home screen, with buttons. */
class PlayerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        // These only work while the player is running. Play starts it if it isn't.
        val player = (context.applicationContext as EarshotApp).livePlayer ?: return
        when (intent.action) {
            ACTION_PREVIOUS -> player.seekToPrevious()
            ACTION_NEXT -> player.seekToNext()
        }
    }

    companion object {
        private const val ACTION_PREVIOUS = "io.github.varunvf.player.widget.PREVIOUS"
        private const val ACTION_NEXT = "io.github.varunvf.player.widget.NEXT"

        /** Redraws every copy of the widget. Call it on the main thread. */
        fun refresh(context: Context) {
            val app = context.applicationContext as EarshotApp
            val manager = AppWidgetManager.getInstance(app)
            val widgets = ComponentName(app, PlayerWidget::class.java)
            if (manager.getAppWidgetIds(widgets).isEmpty()) return
            val player = app.livePlayer
            val playing = player?.isPlaying == true
            val playingId = player?.currentMediaItem?.mediaId?.toLongOrNull()
            app.scope.launch {
                val track = if (playingId != null) {
                    app.database.trackDao().get(playingId)
                } else {
                    app.queues.peekLastUsed()?.let { (queue, tracks) -> tracks.getOrNull(queue.currentIndex) }
                }
                val cover = track?.let { app.covers.load(it, CoverSize.Row).bitmap }
                manager.updateAppWidget(widgets, views(app, track?.title, track?.artist, cover, playing))
            }
        }

        private fun views(context: Context, title: String?, artist: String?, cover: Bitmap?, playing: Boolean) =
            RemoteViews(context.packageName, R.layout.widget_player).apply {
                setTextViewText(R.id.widget_title, title ?: context.getString(R.string.app_name))
                setTextViewText(R.id.widget_artist, artist ?: if (title == null) context.getString(R.string.widget_idle) else "")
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

    /** Redraws the widget when the song changes, or starts or stops. */
    class Updater(private val context: Context) : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED)) refresh(context)
        }
    }
}
