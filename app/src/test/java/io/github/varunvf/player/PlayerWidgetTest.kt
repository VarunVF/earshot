package io.github.varunvf.player

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.Looper
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.toMediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class PlayerWidgetTest {
    private val app = ApplicationProvider.getApplicationContext<EarshotApp>()
    private fun views(title: String?, artist: String?, played: Float = 0f, cover: Bitmap? = null, tall: Boolean = true) =
        PlayerWidget.views(app, title, artist, cover, playing = true, played, tall)

    @Test
    fun longTitlesCanScrollInALauncherThatKeepsFocusFromWidgets() {
        val home = FrameLayout(app).apply { descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS }
        val widget = views("A long title", "Kavi").apply(app, home)
        home.addView(widget)
        val title = widget.findViewById<TextView>(R.id.widget_title)
        assertEquals(TextUtils.TruncateAt.MARQUEE, title.ellipsize)
        assertTrue(title.isFocused)
        // And still after the song changes.
        views("Another", "Kavi").reapply(app, widget)
        assertTrue(title.isFocused)
        assertEquals("Another", title.text.toString())
    }

    @Test
    fun showsHowFarTheSongHasGotAndHidesAMissingArtist() {
        val widget = views("Tide", null, played = 0.25f).apply(app, FrameLayout(app))
        assertEquals(250, widget.findViewById<ProgressBar>(R.id.widget_line).progress)
        assertEquals(View.GONE, widget.findViewById<View>(R.id.widget_artist).visibility)
        views(null, null).reapply(app, widget)
        assertEquals("Tap to pick a song", widget.findViewById<TextView>(R.id.widget_artist).text.toString())
        assertEquals(View.VISIBLE, widget.findViewById<View>(R.id.widget_artist).visibility)
    }

    /** Shows a widget of this height, in dp, and gives a way to tap it. */
    private fun placed(height: Int, title: String? = "Tide"): (Float, Float) -> Unit {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val home = FrameLayout(activity)
        val density = app.resources.displayMetrics.density
        val widget = views(title, "Kavi", played = 0.5f, tall = height >= 80).apply(app, home)
        home.addView(widget, (WIDTH * density).toInt(), (height * density).toInt())
        activity.setContentView(home)
        shadowOf(Looper.getMainLooper()).idle()
        return { x, y ->
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                widget.dispatchTouchEvent(MotionEvent.obtain(0, 10, action, x * density, y * density, 0))
            }
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    /** The parts of the song that taps have asked to go to since the last time. */
    private fun asked() = shadowOf(app).broadcastIntents.filter { it.action.orEmpty().endsWith(".GO_TO") }.map { it.getFloatExtra("played", -1f) }
        .also { shadowOf(app).clearBroadcastIntents() }

    private fun opened() = shadowOf(app).nextStartedActivity != null

    @Test
    fun tappingAlongTheLineGoesToThatPartOfTheSong() {
        for (height in listOf(80, 102)) {
            val tap = placed(height)
            tap(16f + (WIDTH - 32) * 0.76f, height - 12f)
            assertEquals(0.76f, asked().single(), 0.03f)
            // Well above and below the line itself.
            tap(16f + (WIDTH - 32) * 0.31f, height - 28f)
            tap(17f, height - 2f)
            asked().let {
                assertEquals(2, it.size)
                assertEquals(0.31f, it[0], 0.03f)
                assertEquals(0f, it[1], 0f)
            }
            assertFalse(opened())
        }
    }

    @Test
    fun aTapJustOffTheLineDoesNothing() {
        // Between the bottom of the cover and where the places to tap begin.
        for ((height, gap) in listOf(80 to 47f, 90 to 55f, 102 to 64f)) {
            val tap = placed(height)
            for (x in listOf(30f, 150f, 250f)) tap(x, gap)
            assertEquals(emptyList<Float>(), asked())
            assertFalse(opened())
        }
    }

    @Test
    fun theLineStaysCloseToTheSongInATallerWidget() {
        val density = app.resources.displayMetrics.density
        for (height in listOf(80, 90, 102, 130)) {
            val home = FrameLayout(app)
            val widget = views("Tide", "Kavi", played = 0.5f).apply(app, home) as ViewGroup
            fun exactly(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * density).toInt(), View.MeasureSpec.EXACTLY)
            widget.measure(exactly(WIDTH), exactly(height))
            widget.layout(0, 0, widget.measuredWidth, widget.measuredHeight)
            fun place(id: Int) = Rect().also { widget.findViewById<View>(id).run { getDrawingRect(it); widget.offsetDescendantRectToMyCoords(this, it) } }
            val gap = (place(R.id.widget_line).exactCenterY() - place(R.id.widget_cover).bottom) / density
            assertEquals("at $height", 18f, gap, 1.5f)
            assertTrue("room to tap at $height", place(R.id.widget_parts).height() / density >= 29)
        }
    }

    @Test
    fun theCoverAndTitleOpenTheApp() {
        for (height in listOf(50, 80, 102)) {
            val tap = placed(height)
            for (x in listOf(30f, 100f)) {
                tap(x, 20f)
                assertTrue("at $x of $height", opened())
            }
        }
    }

    @Test
    fun aShortWidgetOnlyShowsThePosition() {
        val tap = placed(50)
        tap(150f, 44f)
        assertEquals(emptyList<Float>(), asked())
        assertFalse(opened())
    }

    @Test
    fun withoutASongThereIsNothingToMoveThrough() {
        placed(102, title = null)(150f, 90f)
        assertEquals(emptyList<Float>(), asked())
    }

    @Test
    fun goesToThePartThatWasTapped() {
        val player = object : ForwardingPlayer(ExoPlayer.Builder(app).build()) {
            override fun getDuration() = 200_000L
        }
        player.setMediaItem(track(1, "Tide").toMediaItem())
        app.livePlayer = player
        try {
            placed(102)(16f + (WIDTH - 32) * 0.5f, 90f)
            val go = shadowOf(app).broadcastIntents.single { it.action.orEmpty().endsWith(".GO_TO") }
            PlayerWidget().onReceive(app, go)
            assertTrue("${player.currentPosition}", player.currentPosition in 90_000..110_000)
        } finally {
            app.livePlayer = null
            player.release()
        }
    }

    /** Puts a widget on the home screen, and gives its number. */
    private fun added(): Int = shadowOf(AppWidgetManager.getInstance(app)).run {
        setAlwaysRecreateViewsDuringUpdate(true)
        createWidget(PlayerWidget::class.java, R.layout.widget_player_short)
    }

    /** The widget once it has been redrawn. */
    private fun redrawn(id: Int): View {
        val job = PlayerWidget.refresh(app)!!
        val giveUpAt = System.nanoTime() + 10_000_000_000
        while (!job.isCompleted && System.nanoTime() < giveUpAt) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue("redrawn", job.isCompleted && !job.isCancelled)
        return shadowOf(AppWidgetManager.getInstance(app)).getViewFor(id)
    }

    // On an older phone, as Robolectric only keeps track of widgets that are drawn one by one.
    @Test
    @Config(sdk = [26])
    fun staysOnPauseWhileASongLoadsAfterAJump() {
        var wanted = true
        var state = Player.STATE_BUFFERING
        val player = object : ForwardingPlayer(ExoPlayer.Builder(app).build()) {
            override fun getPlayWhenReady() = wanted
            override fun getPlaybackState() = state
        }
        app.livePlayer = player
        try {
            val id = added()
            fun button() = redrawn(id).findViewById<View>(R.id.widget_play).contentDescription
            assertEquals("Pause", button())
            wanted = false
            assertEquals("Play", button())
            wanted = true
            state = Player.STATE_IDLE // As after an error.
            assertEquals("Play", button())
        } finally {
            app.livePlayer = null
            player.release()
        }
    }

    @Test
    fun aNewerPictureStopsAnOlderOne() {
        added()
        val older = PlayerWidget.refresh(app)!!
        val newer = PlayerWidget.refresh(app)!!
        assertTrue(older.isCancelled)
        assertFalse(newer.isCancelled)
    }

    @Test
    @Config(sdk = [26])
    fun olderPhonesGetTheHeightThatFits() {
        val manager = AppWidgetManager.getInstance(app)
        for ((height, tall) in listOf(50 to false, 79 to false, 80 to true, 102 to true)) {
            val id = added()
            manager.updateAppWidgetOptions(
                id,
                Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
                },
            )
            assertEquals("at $height", tall, redrawn(id).findViewById<View>(R.id.widget_parts) != null)
        }
    }

    private companion object {
        /** Four columns of a phone's home screen. */
        const val WIDTH = 276
    }
}
