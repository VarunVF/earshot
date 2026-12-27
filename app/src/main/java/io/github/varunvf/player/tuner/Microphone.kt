package io.github.varunvf.player.tuner

import android.Manifest
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive

/** What the microphone picks up at one moment. */
sealed interface Heard {
    /** A clear note. */
    data class Pitch(val hz: Double) : Heard

    /** Nothing, or nothing like a note. */
    data object Quiet : Heard

    /** The microphone can't be used, or Android gives only silence because it's switched off or another app has it. */
    data object Blocked : Heard
}

/** Listens for notes. The sound is worked on as it comes in, and never kept. */
class Microphone(private val context: Context) {
    /** Uses the microphone for as long as this is collected. It hears [strings] better, with [a] as the pitch of A, if it's given them. */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun listen(strings: Tuning?, a: Int): Flow<Heard> = flow {
        while (currentCoroutineContext().isActive) {
            listenUntilItStops(strings, a)
            // Such as when a call takes the microphone. It may be free again in a moment.
            emit(Heard.Blocked)
            delay(TRY_AGAIN_MS)
        }
    }.flowOn(Dispatchers.IO)

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private suspend fun FlowCollector<Heard>.listenUntilItStops(strings: Tuning?, a: Int) {
        val recorder = open() ?: return
        try {
            recorder.startRecording()
            val follower = NoteFollower(SAMPLE_RATE, strings, a)
            val new = ShortArray(STEP)
            var silentSteps = 0
            while (currentCoroutineContext().isActive) {
                if (!recorder.fill(new)) return
                // A real microphone always has a little noise.
                silentSteps = if (new.all { it == 0.toShort() }) silentSteps + 1 else 0
                val hz = follower.next(FloatArray(STEP) { new[it] / 32_768f })
                emit(if (silentSteps > SILENT_STEPS) Heard.Blocked else if (hz == null) Heard.Quiet else Heard.Pitch(hz))
            }
        } finally {
            recorder.release()
        }
    }

    private fun AudioRecord.fill(into: ShortArray): Boolean {
        var have = 0
        while (have < into.size) {
            val got = read(into, have, into.size - have)
            if (got <= 0) return false
            have += got
        }
        return true
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun open(): AudioRecord? {
        // Phones change ordinary recordings to suit speech, which can take out low notes and cut off fading ones.
        val untouched = context.getSystemService(AudioManager::class.java)
            .getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val sources = listOfNotNull(
            MediaRecorder.AudioSource.UNPROCESSED.takeIf { untouched },
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
        val least = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        for (source in sources) {
            val recorder = runCatching {
                AudioRecord(
                    source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(least, STEP * 2 * BUFFERED_STEPS),
                )
            }.getOrNull() ?: continue
            if (recorder.state == AudioRecord.STATE_INITIALIZED) return recorder
            recorder.release()
        }
        return null
    }

    private companion object {
        /** Every phone can record at this rate. */
        const val SAMPLE_RATE = 44_100

        /** How much new sound there is each time, which makes about 20 readings a second. */
        const val STEP = 2048
        const val BUFFERED_STEPS = 4

        /** About a second and a half. */
        const val SILENT_STEPS = 30
        const val TRY_AGAIN_MS = 1_000L
    }
}
