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
import kotlinx.coroutines.flow.Flow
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
    /** Uses the microphone for as long as this is collected. */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun listen(): Flow<Heard> = flow {
        val recorder = open()
        if (recorder == null) {
            emit(Heard.Blocked)
            return@flow
        }
        try {
            recorder.startRecording()
            val finder = PitchFinder(SAMPLE_RATE)
            val filter = NoteFilter(SAMPLE_RATE)
            val new = ShortArray(STEP)
            val window = FloatArray(PitchFinder.WINDOW)
            var silentSteps = 0
            while (currentCoroutineContext().isActive) {
                if (!recorder.fill(new)) {
                    emit(Heard.Blocked)
                    return@flow
                }
                window.copyInto(window, 0, STEP)
                for (i in new.indices) window[window.size - STEP + i] = filter.next(new[i] / 32_768f)
                // A real microphone always has a little noise.
                silentSteps = if (new.all { it == 0.toShort() }) silentSteps + 1 else 0
                val hz = finder.find(window)
                emit(if (silentSteps > SILENT_STEPS) Heard.Blocked else if (hz == null) Heard.Quiet else Heard.Pitch(hz))
            }
        } finally {
            recorder.release()
        }
    }.flowOn(Dispatchers.IO)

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
    }
}
