package io.github.varunvf.player

import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.varunvf.player.playback.PlaybackService
import io.github.varunvf.player.ui.EarshotRoot
import io.github.varunvf.player.ui.MainViewModel
import io.github.varunvf.player.ui.theme.EarshotTheme

class MainActivity : ComponentActivity() {
    /** Gets keys before anything on the screen does. Stage mode uses it for foot pedals. */
    var keyHandler: ((KeyEvent) -> Boolean)? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        playFromSearch(intent)
        openFile(intent)
    }

    private fun playFromSearch(intent: Intent) {
        if (intent.action != MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        (application as EarshotApp).playRequest.value = intent.getStringExtra(SearchManager.QUERY).orEmpty()
    }

    /** Plays a file picked in another app, such as a file manager. */
    private fun openFile(intent: Intent) {
        val file = intent.data?.takeIf { intent.action == Intent.ACTION_VIEW } ?: return
        // Coming back from the list of recent apps brings the same file again, but nobody has just picked it.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        keepReadable(file)
        (application as EarshotApp).openRequest.value = file
    }

    /** Android lets this screen read the file only until it closes. Passing that on lets the music outlast it. */
    private fun keepReadable(file: Uri) {
        if (file.scheme != ContentResolver.SCHEME_CONTENT) return
        val service = Intent(this, PlaybackService::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        service.clipData = ClipData.newRawUri(null, file)
        runCatching { startService(service) } // Not every app lets the file be passed on. It plays all the same.
    }

    @SuppressLint("RestrictedApi") // Lint means the version in AndroidX. This is Activity's own, which is public.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        keyHandler?.invoke(event) == true || super.dispatchKeyEvent(event)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            playFromSearch(intent)
            openFile(intent)
        }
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
