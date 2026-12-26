package io.github.varunvf.player.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import io.github.varunvf.player.EarshotApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel

/** What the screens work with. Unlike with the usual [viewModelScope], a full phone doesn't close the app when something can't be saved. */
abstract class EarshotViewModel(app: Application) : AndroidViewModel(app) {
    protected val viewModelScope: CoroutineScope = (app as EarshotApp).saveProblems.screenScope()

    init {
        addCloseable { viewModelScope.cancel() }
    }
}
