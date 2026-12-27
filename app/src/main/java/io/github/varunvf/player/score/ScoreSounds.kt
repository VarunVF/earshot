package io.github.varunvf.player.score

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import io.github.varunvf.player.data.SCORE_PREFIX
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.TrackDao
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InterruptedIOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Makes the sound of scores that have no recording when something wants to play them, which can take a while for a long one.
 * The player lets go and asks again whenever the user moves through a song, so a sound is still made for a moment after that.
 */
@OptIn(UnstableApi::class)
class ScoreSounds(
    private val shelf: ScoreShelf,
    private val tracks: TrackDao,
    private val scope: CoroutineScope,
) : ResolvingDataSource.Resolver {
    private class Making(val sound: Deferred<File>) {
        var waiting = 0
        var givingUp: Job? = null
    }

    /** By the name of the sound. */
    private val making = HashMap<String, Making>()

    /** Each takes a lot of memory. */
    private val oneAtATime = Mutex()
    private val made = MutableStateFlow<Map<Long, Float>>(emptyMap())

    /** How much of a score's sound has been made, or null when that isn't going on. */
    fun progress(trackId: Long): Flow<Float?> = made.map { it[trackId] }.distinctUntilChanged()

    /** The sound of a score that has no recording. Throws an [IOException] if it can't be made. */
    suspend fun of(track: Track): File {
        val name = shelf.wholeName(track.id) ?: throw FileNotFoundException("There's no score to play")
        shelf.whole(name)?.let { return it }
        val mine = synchronized(making) {
            making.getOrPut(name) { Making(make(track, name)) }.also {
                it.waiting++
                it.givingUp?.cancel()
            }
        }
        try {
            return mine.sound.await()
        } finally {
            synchronized(making) {
                if (--mine.waiting == 0 && mine.sound.isActive) mine.givingUp = scope.launch { giveUp(name, mine) }
            }
        }
    }

    private suspend fun giveUp(name: String, unwanted: Making) {
        delay(GIVE_UP_MS)
        synchronized(making) {
            if (unwanted.waiting > 0) return
            making.remove(name, unwanted)
            unwanted.sound.cancel()
        }
    }

    private fun make(track: Track, name: String): Deferred<File> = scope.async(Dispatchers.Default) {
        val self = currentCoroutineContext().job
        try {
            made.update { it + (track.id to 0f) }
            oneAtATime.withLock { shelf.whole(name) ?: shelf.makeWhole(track, name) { done -> made.update { it + (track.id to done) } } }
        } catch (e: OutOfMemoryError) {
            throw IOException("That's too much for this phone to play", e)
        } catch (e: ScoreException) {
            throw IOException("Couldn't play the score", e)
        } finally {
            made.update { it - track.id }
            synchronized(making) { making.values.removeAll { it.sound === self } }
        }
    }

    /** The sound at a score's address, made first if need be. Null if [uri] is something else's. Throws as [of] does. */
    suspend fun find(uri: Uri): File? {
        if ("${uri.scheme}:" != SCORE_PREFIX) return null
        return withContext(Dispatchers.IO) {
            of(tracks.getByUri(SCORE_PREFIX + uri.schemeSpecificPart) ?: throw FileNotFoundException("The score has gone"))
        }
    }

    /** Called on the thread that loads what's played, which can wait. */
    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val file = try {
            runBlocking { find(dataSpec.uri) } ?: return dataSpec
        } catch (_: InterruptedException) {
            throw InterruptedIOException()
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw FileNotFoundException("Couldn't play the score").apply { initCause(e) }
        }
        return dataSpec.withUri(file.toUri())
    }

    /** For a player, so that it can play these as well as files. */
    fun sources(context: Context): MediaSource.Factory =
        DefaultMediaSourceFactory(ResolvingDataSource.Factory(DefaultDataSource.Factory(context), this))

    /** The address of the sound as it is now, for a player that would otherwise go on with how it was before a change. */
    suspend fun address(track: Track): Uri = "${track.uri}#${shelf.wholeName(track.id)}".toUri()

    private companion object {
        /** Long enough for the user to move on and come back, or for the player to ask again. */
        const val GIVE_UP_MS = 5_000L
    }
}
