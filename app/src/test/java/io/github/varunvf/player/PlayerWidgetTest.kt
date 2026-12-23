package io.github.varunvf.player

import android.graphics.Bitmap
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerWidgetTest {
    private val app = ApplicationProvider.getApplicationContext<EarshotApp>()
    private fun views(title: String?, artist: String?, played: Float = 0f, cover: Bitmap? = null) =
        PlayerWidget.views(app, title, artist, cover, playing = true, played)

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
}
