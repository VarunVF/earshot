package io.github.varunvf.player.playback

import android.database.SQLException
import android.util.Log
import java.io.IOException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

/** Writes something down while music plays. That can fail, such as when the phone is full, which mustn't stop the music. */
suspend fun trySave(save: suspend () -> Unit) {
    try {
        save()
    } catch (e: Exception) {
        if (e !is SQLException && e !is IOException) throw e
        Log.w("Earshot", "Couldn't save", e)
    }
}

/**
 * Stops anything that couldn't be saved from closing the app, such as when the phone is full, and says that it
 * [happened] so that a screen can tell the user. Any other mistake still closes the app, as it would without this.
 */
class SaveProblems : AbstractCoroutineContextElement(CoroutineExceptionHandler), CoroutineExceptionHandler {
    private val _happened = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val happened: SharedFlow<Unit> = _happened

    override fun handleException(context: CoroutineContext, exception: Throwable) {
        if (exception is SQLException || exception is IOException) {
            Log.w("Earshot", "Couldn't save", exception)
            _happened.tryEmit(Unit)
        } else {
            val thread = Thread.currentThread()
            thread.uncaughtExceptionHandler?.uncaughtException(thread, exception)
        }
    }

    /** For the work of a screen, which stops when the screen closes. */
    fun screenScope() = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + this)
}

/** Like [trySave], without waiting for it. */
fun CoroutineScope.launchSave(save: suspend () -> Unit): Job = launch { trySave(save) }
