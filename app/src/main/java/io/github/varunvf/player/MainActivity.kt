package io.github.varunvf.player

import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.provider.MediaStore
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.varunvf.player.ui.EarshotRoot
import io.github.varunvf.player.ui.MainViewModel
import io.github.varunvf.player.ui.theme.EarshotTheme

class MainActivity : ComponentActivity() {
    /** Gets keys before anything on the screen does. Stage mode uses it for foot pedals. */
    var keyHandler: ((KeyEvent) -> Boolean)? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        playFromSearch(intent)
    }

    private fun playFromSearch(intent: Intent) {
        if (intent.action != MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        (application as EarshotApp).playRequest.value = intent.getStringExtra(SearchManager.QUERY).orEmpty()
    }

    @SuppressLint("RestrictedApi") // Lint means the version in AndroidX. This is Activity's own, which is public.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        keyHandler?.invoke(event) == true || super.dispatchKeyEvent(event)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) playFromSearch(intent)
        volumeControlStream = AudioManager.STREAM_MUSIC
        setContent {
            val vm: MainViewModel = viewModel()
            val wallpaperColours by vm.wallpaperColours.collectAsStateWithLifecycle()
            EarshotTheme(wallpaperColours) {
                EarshotRoot(vm)
            }
        }
    }
}
