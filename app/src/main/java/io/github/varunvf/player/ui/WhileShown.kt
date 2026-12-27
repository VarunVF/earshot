package io.github.varunvf.player.ui

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.WeakHashMap
import kotlinx.coroutines.flow.first

/**
 * Waits until the app can be seen, or doesn't wait if it can be. Anything on a screen that looks again and again
 * where the song is calls this each time, as it would otherwise go on using the battery with the phone locked.
 */
suspend fun Lifecycle.awaitShown() {
    currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
}

/** What to call [awaitShown] on. */
@Composable
fun shownLifecycle(): Lifecycle = LocalLifecycleOwner.current.lifecycle

/** How many screens want the phone kept awake. While one fades into the next, both are there. */
private val awake = WeakHashMap<View, Int>()

/** Keeps the phone's screen on for as long as this is shown. */
@Composable
fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        awake[view] = (awake[view] ?: 0) + 1
        view.keepScreenOn = true
        onDispose {
            val left = (awake[view] ?: 1) - 1
            awake[view] = left
            view.keepScreenOn = left > 0
        }
    }
}
