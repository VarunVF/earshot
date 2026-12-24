package io.github.varunvf.player.score

import android.content.Context
import android.net.Uri
import io.github.varunvf.player.data.SavedScore
import io.github.varunvf.player.data.ScoreDao
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.decodeText
import io.github.varunvf.player.data.readUpTo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A song's tab or score, opened. [text] is what it was read from if it's a text tab, for changing it. */
class OpenScore(val sheet: Sheet, val saved: SavedScore, val text: String?)

/**
 * Keeps the tabs and scores that go with songs. Earshot has its own copy of each file, named after what's in it, and the
 * database says which song it's for and where its bars fall.
 */
class ScoreShelf(
    private val context: Context,
    private val scores: ScoreDao,
    private val folder: File = File(context.filesDir, "scores"),
) {
    /** Held while a file may be saved but not with a song yet, so that it isn't cleared away as unused. */
    private val lock = Mutex()

    /** Null if the song has none, or its file can't be read. */
    suspend fun open(track: Track): OpenScore? = withContext(Dispatchers.Default) {
        val saved = scores.get(track.id) ?: return@withContext null
        runCatching { read(File(folder, saved.file).readBytes(), saved, track) }.getOrNull()
    }

    /** Copies a picked file in. Throws if it isn't a tab or score. */
    suspend fun add(track: Track, uri: Uri): OpenScore =
        add(track) { context.contentResolver.openInputStream(uri)!!.use { it.readUpTo(BIGGEST) } }

    /** Keeps a tab that was typed or pasted. Throws if there isn't one in it. */
    suspend fun add(track: Track, text: String): OpenScore = add(track) { text.toByteArray() }

    private suspend fun add(track: Track, bytes: () -> ByteArray): OpenScore = change {
        val file = bytes()
        val before = open(track)
        val fresh = read(file, SavedScore(track.id, nameOf(file)), track)
        // Correcting a text tab doesn't move its bars.
        val same = before?.text != null && fresh.text != null && before.sheet.bars.size == fresh.sheet.bars.size
        val saved = if (same) fresh.saved.copy(marks = before.saved.marks, notation = before.saved.notation) else fresh.saved
        save(file)
        scores.save(saved)
        sounds(track.id).forEach { it.delete() }
        OpenScore(fresh.sheet, saved, fresh.text)
    }

    suspend fun remove(trackId: Long) = change {
        scores.delete(trackId)
        sounds(trackId).forEach { it.delete() }
    }

    suspend fun saveMarks(trackId: Long, marks: List<BarMark>) = scores.setMarks(trackId, BarMark.write(marks))

    suspend fun saveShown(trackId: Long, part: Int, notation: Notation) = scores.setShown(trackId, part, notation.name)

    /** Runs [block], which can save files and say which songs they're for, then deletes any that no song uses. */
    suspend fun <T> change(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                block()
            } finally {
                val used = scores.filesInUse().toSet()
                folder.listFiles().orEmpty().filter { it.name !in used }.forEach { it.deleteRecursively() }
            }
        }
    }

    suspend fun deleteUnused() = change {}

    /** A file for a backup, made smaller. Null if it isn't there. */
    fun packed(file: String): ByteArray? = runCatching {
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(File(folder, file).readBytes()) } }.toByteArray()
    }.getOrNull()

    /** Keeps a file from a backup and returns its name, or null if it's damaged. Call it within [change]. */
    fun unpack(packed: ByteArray): String? =
        runCatching { GZIPInputStream(packed.inputStream()).use { it.readUpTo(BIGGEST) } }.getOrNull()?.let(::save)

    private fun nameOf(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun save(bytes: ByteArray): String {
        val name = nameOf(bytes)
        val file = File(folder, name)
        if (file.exists()) return name
        folder.mkdirs()
        // Written under another name first, so a score is never half there.
        val part = File(folder, "$name.part")
        part.writeBytes(bytes)
        if (!part.renameTo(file)) throw IOException("Couldn't save the score")
        return name
    }

    private fun read(bytes: ByteArray, saved: SavedScore, track: Track): OpenScore {
        var text: String? = null
        val sheet = Sheet.read(bytes) {
            text = decodeText(bytes)
            TextTab.toAlphaTex(text, track.title, TEXT_TAB_BPM)
        }
        return OpenScore(sheet, saved, text)
    }

    /** Some of the parts as sound that can take the recording's place. Made once and kept in the cache. */
    suspend fun sound(trackId: Long, sheet: Sheet, parts: Set<Int>, timing: ScoreTiming, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.Default) {
            val name = "$trackId-${parts.sorted().joinToString("+")}-${Integer.toHexString(timing.bars.map { timing.songMs(it.startMs).toInt() }.hashCode())}.wav"
            val file = File(cache, name)
            if (!file.exists()) {
                // Earlier ones were for other parts, or lined up differently, and they're big.
                sounds(trackId).forEach { it.delete() }
                val making = File(cache, "making-$name")
                try {
                    sheet.play(context, parts, timing, making, onProgress) { ensureActive() }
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
        const val BIGGEST = 20_000_000

        /** Text tabs don't say. Lining the tab up with the song sorts it out. */
        const val TEXT_TAB_BPM = 120
    }
}
