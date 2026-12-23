package io.github.varunvf.player.score

import android.content.Context
import android.net.Uri
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.decodeText
import io.github.varunvf.player.data.readUpTo
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The user's choice of what to hear along with a score. */
enum class Hearing { Recording, Part, Others }

/**
 * Keeps the tabs and scores that go with songs, and where their bars fall. For the trial these are files of their own:
 * they aren't in backups yet.
 */
class ScoreShelf(private val context: Context) {
    private fun folder(trackId: Long) = File(File(context.filesDir, "scores"), "$trackId")

    fun has(trackId: Long): Boolean = File(folder(trackId), SCORE).exists()

    suspend fun open(track: Track): Sheet? = withContext(Dispatchers.Default) {
        val file = File(folder(track.id), SCORE)
        if (file.exists()) runCatching { read(file.readBytes(), track) }.getOrNull() else null
    }

    /** Copies a picked file in. Throws if it isn't a tab or score. */
    suspend fun add(track: Track, uri: Uri): Sheet = withContext(Dispatchers.Default) {
        val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readUpTo(BIGGEST) }
        val sheet = read(bytes, track)
        remove(track.id)
        folder(track.id).mkdirs()
        File(folder(track.id), SCORE).writeBytes(bytes)
        sheet
    }

    fun remove(trackId: Long) {
        folder(trackId).deleteRecursively()
        sounds(trackId).forEach { it.delete() }
    }

    private fun read(bytes: ByteArray, track: Track) = Sheet.read(bytes) { TextTab.toAlphaTex(decodeText(bytes), track.title, TEXT_TAB_BPM) }

    suspend fun marks(trackId: Long): List<BarMark> = withContext(Dispatchers.IO) {
        runCatching { File(folder(trackId), MARKS).readLines() }.getOrDefault(emptyList()).mapNotNull { line ->
            val (played, ms) = line.split(' ').takeIf { it.size == 2 } ?: return@mapNotNull null
            BarMark(played.toIntOrNull() ?: return@mapNotNull null, ms.toDoubleOrNull() ?: return@mapNotNull null)
        }
    }

    suspend fun saveMarks(trackId: Long, marks: List<BarMark>) = withContext(Dispatchers.IO) {
        File(folder(trackId), MARKS).writeText(marks.joinToString("\n") { "${it.played} ${it.songMs}" })
    }

    /** One part, or everything else, as sound that can take the recording's place. Made once and kept in the cache. */
    suspend fun sound(trackId: Long, sheet: Sheet, part: Int, others: Boolean, timing: ScoreTiming, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.Default) {
            val name = "$trackId-$part-$others-${Integer.toHexString(timing.bars.map { timing.songMs(it.startMs).toInt() }.hashCode())}.wav"
            val file = File(cache, name)
            if (!file.exists()) {
                // Earlier ones were for other parts, or lined up differently, and they're big.
                sounds(trackId).forEach { it.delete() }
                val making = File(cache, "making-$name")
                try {
                    sheet.play(context, part, others, timing, making, onProgress) { ensureActive() }
                    making.renameTo(file)
                } finally {
                    making.delete()
                }
            }
            file
        }

    private val cache get() = File(context.cacheDir, "parts").apply { mkdirs() }

    private fun sounds(trackId: Long) = cache.listFiles { file -> file.name.startsWith("$trackId-") }.orEmpty().toList()

    private companion object {
        const val SCORE = "score"
        const val MARKS = "marks"
        const val BIGGEST = 20_000_000

        /** Text tabs don't say. Lining the tab up with the song sorts it out. */
        const val TEXT_TAB_BPM = 120
    }
}
