package io.github.varunvf.player.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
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
