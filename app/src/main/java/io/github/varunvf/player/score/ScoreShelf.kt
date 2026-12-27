package io.github.varunvf.player.score

import android.content.Context
import android.net.Uri
import io.github.varunvf.player.data.SavedScore
import io.github.varunvf.player.data.ScoreDao
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.TuningDao
import io.github.varunvf.player.data.decodeText
import io.github.varunvf.player.data.isPicture
import io.github.varunvf.player.data.readUpTo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Several files were picked, and some aren't pictures. */
class NotAllPicturesException : IOException("Only pictures can go together")

/** It's a text tab, but none of it can be read. */
class BrokenTabException(val skipped: TextTab.Skipped) : IOException("$skipped")

/** A song's tab or score, opened. */
sealed interface OpenScore {
    val saved: SavedScore
}

/** One that Earshot reads and draws itself. [text] is what it was read from if it's a text tab, for changing it, and [tuning] is how it's tuned. */
class OpenSheet(val sheet: Sheet, override val saved: SavedScore, val text: String?, val tuning: TabTuning?) : OpenScore

/** A PDF or pictures. [pages] is null if Earshot only has its page turns, as after restoring a backup that it was too big for. */
class OpenPages(override val saved: SavedScore, val pages: ScorePages?) : OpenScore

/**
 * Keeps the tabs and scores that go with songs. Earshot has its own copy of each file, named after what's in it, and the
 * database says which song it's for and where its bars fall.
 */
class ScoreShelf(
    private val context: Context,
    private val scores: ScoreDao,
    private val tunings: TuningDao,
    private val folder: File = File(context.filesDir, "scores"),
) {
    /** Held while a file may be saved but not with a song yet, so that it isn't cleared away as unused. */
    private val lock = Mutex()

    /** Null if the song has none, or its file can't be read. */
    suspend fun open(track: Track): OpenScore? = withContext(Dispatchers.Default) {
        val saved = scores.get(track.id)?.let { if (track.isScoreOnly) withClicks(it) else it } ?: return@withContext null
        if (saved.isPaged) return@withContext OpenPages(saved, pagesOf(saved))
        runCatching { read(File(folder, saved.file).readBytes(), saved, track.title) }.getOrNull()
    }

    /**
     * Scores that have no song and came without their metronome, from a backup that an older Earshot restored. They have a
     * guess now, and the user should set it.
     */
    val guessed: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val guessing = Mutex()

    /** For a score without a song. If it's a PDF or pictures, they need a metronome. */
    private suspend fun withClicks(saved: SavedScore): SavedScore {
        if (!saved.isPaged || Clicks.read(saved.clicks) != null) return saved
        return withContext(Dispatchers.IO) {
            guessing.withLock {
                // It may have been set meanwhile.
                val now = scores.get(saved.trackId) ?: saved
                val clicks = if (Clicks.read(now.clicks) == null) pagesOf(now)?.use(Clicks::guess) else null
                if (clicks == null) return@withLock now
                saveClicks(now.trackId, clicks)
                guessed += now.trackId
                now.copy(clicks = clicks.write())
            }
        }
    }

    private fun pagesOf(saved: SavedScore): ScorePages? =
        runCatching { File(folder, saved.file).let { if (saved.arePictures) PicturePages(it) else ScorePages.openPdf(it) } }.getOrNull()

    /** Copies in a picked file, or several pictures. Throws if it isn't a tab or score. */
    suspend fun add(track: Track, uris: List<Uri>): OpenScore = change {
        val pictures = uris.count { isPicture(context, it) }
        if (uris.size > 1 && pictures < uris.size) throw NotAllPicturesException()
        if (pictures > 0) addPictures(track, uris.asSequence().map { PicturePages.read(context, it) }, turns = ::turnsFor) else addFile(track, uris.single())
    }

    /**
     * Changes which pictures a song has. [order] is the ones to keep, by where they are now, and [adding] go after them.
     * Page turns stay with their pictures. Null if there are none left.
     */
    suspend fun changePictures(track: Track, order: List<Int>, adding: List<Uri>): OpenPages? {
        if (order.isEmpty() && adding.isEmpty()) {
            remove(track.id)
            return null
        }
        return change {
            if (adding.any { !isPicture(context, it) }) throw NotAllPicturesException()
            val saved = scores.get(track.id)?.takeIf { it.arePictures } ?: throw IOException("The pictures have gone")
            PicturePages(File(folder, saved.file)).use { now ->
                val pictures = order.asSequence().map(now::bytes) + adding.asSequence().map { PicturePages.read(context, it) }
                addPictures(track, pictures, order) { _, _ -> PageTurns.read(saved.marks).reordered(order) }
            }
        }
    }

    private suspend fun addFile(track: Track, uri: Uri): OpenScore =
        (context.contentResolver.openInputStream(uri) ?: throw IOException("Couldn't open the file")).use { file ->
            val start = file.readStart(ScorePages.START_BYTES)
            val whole = SequenceInputStream(start.inputStream(), file)
            if (ScorePages.isPdf(start)) addPages(track, PDF, ScorePages.openPdf, turns = ::turnsFor) { copyPdf(whole, it) }
            else addSheet(track, whole.readUpTo(BIGGEST))
        }

    /** Keeps a tab that was typed or pasted. Throws if there isn't one in it. */
    suspend fun add(track: Track, text: String): OpenScore = change { addSheet(track, text.toByteArray()) }

    /**
     * Keeps a score that has no song. [name] is for one that doesn't say what it's called. [place] is given what was read, and
     * says which of the library's scores without a song it's for: a new one, or the one that has this file already.
     */
    suspend fun addAlone(uri: Uri, name: String, place: suspend (OpenScore, sizeBytes: Long) -> Long): OpenScore = change {
        if (isPicture(context, uri)) return@change addPicturesAlone(listOf(uri), place)
        (context.contentResolver.openInputStream(uri) ?: throw IOException("Couldn't open the file")).use { input ->
            val start = input.readStart(ScorePages.START_BYTES)
            val whole = SequenceInputStream(start.inputStream(), input)
            if (ScorePages.isPdf(start)) addPagesAlone(PDF, ScorePages.openPdf, place) { copyPdf(whole, it) }
            else addAlone(whole.readUpTo(BIGGEST), name, place)
        }
    }

    /** Like the other, for several pictures in order. */
    suspend fun addAlone(pictures: List<Uri>, place: suspend (OpenScore, sizeBytes: Long) -> Long): OpenScore = change { addPicturesAlone(pictures, place) }

    private suspend fun addPicturesAlone(pictures: List<Uri>, place: suspend (OpenScore, Long) -> Long) =
        addPagesAlone(PICTURES, ::PicturePages, place) { out -> PicturePages.write(pictures.asSequence().map { PicturePages.read(context, it) }, out) }

    private suspend fun addPagesAlone(ending: String, open: (File) -> ScorePages, place: suspend (OpenScore, Long) -> Long, write: (OutputStream) -> Unit): OpenPages {
        val (file, pages) = keepPages(ending, open, write)
        try {
            val fresh = SavedScore(0, file, clicks = Clicks.guess(pages).write())
            val id = place(OpenPages(fresh, pages), fileBytes(file) ?: 0)
            return OpenPages(scores.get(id) ?: fresh.copy(trackId = id).also { scores.save(it) }, pages)
        } catch (e: Throwable) {
            pages.close()
            throw e
        }
    }

    /** Like the other, for a tab that was typed or pasted. */
    suspend fun addAlone(text: String, name: String, place: suspend (OpenScore, sizeBytes: Long) -> Long): OpenScore =
        change { addAlone(text.toByteArray(), name, place) }

    private suspend fun addAlone(file: ByteArray, name: String, place: suspend (OpenScore, Long) -> Long): OpenSheet {
        val fresh = read(file, SavedScore(0, nameOf(file)), name)
        save(file)
        val id = place(fresh, file.size.toLong())
        val saved = scores.get(id) ?: fresh.saved.copy(trackId = id).also { scores.save(it) }
        return OpenSheet(fresh.sheet, saved, fresh.text, fresh.tuning)
    }

    private suspend fun addSheet(track: Track, file: ByteArray): OpenSheet {
        val known = scores.get(track.id)
        if (known?.file == nameOf(file)) {
            // The same one again, so its bars stay where they are. Android's own backup leaves files out, and this brings it back.
            val opened = read(file, known, track.title)
            save(file)
            return opened
        }
        val before = known?.takeIf { !it.isPaged }?.let { open(track) } as? OpenSheet
        var fresh = read(file, SavedScore(track.id, nameOf(file)), track.title)
        // The choice of tuning stands for as long as the letters do.
        if (before?.saved?.prefersSongTuning == true && before.tuning?.written == fresh.tuning?.written) fresh = read(file, fresh.saved.copy(prefersSongTuning = true), track.title)
        // Correcting a text tab doesn't move its bars.
        val same = before?.text != null && fresh.text != null && before.sheet.bars.size == fresh.sheet.bars.size
        val saved = if (same) fresh.saved.copy(marks = before.saved.marks, notation = before.saved.notation) else fresh.saved
        save(file)
        scores.save(saved)
        sounds(track.id).forEach { it.delete() }
        return OpenSheet(fresh.sheet, saved, fresh.text, fresh.tuning)
    }

    /** PDFs can be big, so they're never held in memory whole. */
    private fun copyPdf(input: InputStream, out: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            size += n
            if (size > BIGGEST_PDF) throw IOException("The file is too big")
            out.write(buffer, 0, n)
        }
    }

    private suspend fun addPictures(track: Track, pictures: Sequence<ByteArray>, order: List<Int>? = null, turns: (SavedScore?, Int) -> PageTurns): OpenPages =
        addPages(track, PICTURES, ::PicturePages, order, turns) { PicturePages.write(pictures, it) }

    /**
     * [turns] is given the score that the song had, and how many pages the new one has. If they're its pages in a new
     * [order], that's where each was before.
     */
    private suspend fun addPages(
        track: Track,
        ending: String,
        open: (File) -> ScorePages,
        order: List<Int>? = null,
        turns: (SavedScore?, Int) -> PageTurns,
        write: (OutputStream) -> Unit,
    ): OpenPages {
        val (file, pages) = keepPages(ending, open, write)
        try {
            val before = scores.get(track.id)
            val count = pages.sizes.size
            val saved = if (track.isScoreOnly) {
                val clicks = Clicks.read(before?.clicks)?.run { reordered(order ?: bars.indices.toList(), count) }?.takeIf { it.fits } ?: Clicks.guess(pages)
                SavedScore(track.id, file, clicks = clicks.write())
            } else SavedScore(track.id, file, marks = turns(before, count).toString())
            scores.save(saved)
            sounds(track.id).forEach { it.delete() }
            return OpenPages(saved, pages)
        } catch (e: Throwable) {
            pages.close()
            throw e
        }
    }

    /** Keeps the file that [write] makes, and returns its name and its pages. */
    private fun keepPages(ending: String, open: (File) -> ScorePages, write: (OutputStream) -> Unit): Pair<String, ScorePages> {
        folder.mkdirs()
        val part = File(folder, "adding.part")
        val digest = MessageDigest.getInstance("SHA-256")
        DigestOutputStream(part.outputStream().buffered(), digest).use(write)
        val pages = open(part)
        val name = hex(digest) + ending
        if (!part.renameTo(File(folder, name))) {
            pages.close()
            throw IOException("Couldn't save the score")
        }
        return name to pages
    }

    /** The turns to begin with when a score of [count] pages takes the place of [before]. */
    private fun turnsFor(before: SavedScore?, count: Int): PageTurns {
        if (before?.isPaged != true) return PageTurns()
        val countBefore = pagesOf(before)?.use { it.sizes.size }
        // It's most likely the same music, scanned or printed again. If the old one isn't here, this is it coming back.
        val same = countBefore == null || countBefore == count
        return if (same) PageTurns.read(before.marks).upTo(count) else PageTurns()
    }

    suspend fun remove(trackId: Long) = change {
        scores.delete(trackId)
        sounds(trackId).forEach { it.delete() }
    }

    suspend fun saveMarks(trackId: Long, marks: List<BarMark>) = scores.setMarks(trackId, BarMark.write(marks))

    suspend fun saveTurns(trackId: Long, turns: PageTurns) = scores.setMarks(trackId, turns.toString())

    suspend fun saveClicks(trackId: Long, clicks: Clicks) = scores.setClicks(trackId, clicks.write())

    /** The tempo that a score without a song is written in, or that the user gave its metronome. Null if its file is missing. */
    suspend fun bpm(track: Track): Int? {
        val saved = scores.get(track.id)?.let { if (track.isScoreOnly) withClicks(it) else it } ?: return null
        return if (saved.isPaged) Clicks.read(saved.clicks)?.bpm else (open(track) as? OpenSheet)?.sheet?.bpm?.roundToInt()
    }

    suspend fun saveShown(trackId: Long, part: Int, notation: Notation) = scores.setShown(trackId, part, notation.name)

    /** For a text tab. Open it again to have it in the other tuning. */
    suspend fun savePrefersSongTuning(trackId: Long, prefers: Boolean) = scores.setPrefersSongTuning(trackId, prefers)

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

    /** How big a score's file is, or null if it isn't there. */
    fun fileBytes(file: String): Long? = File(folder, file).takeIf { it.isFile }?.length()

    /** A PDF or a song's pictures for a backup. They're already about as small as they get. */
    fun paged(file: String): ByteArray? = runCatching { File(folder, file).readBytes() }.getOrNull()

    /** Keeps a PDF from a backup, if it is one. Call it within [change]. */
    fun addPdf(bytes: ByteArray) {
        if (ScorePages.isPdf(bytes.copyOf(minOf(bytes.size, ScorePages.START_BYTES)))) save(bytes, PDF)
    }

    /** Keeps a song's pictures from a backup. If they're damaged, they show as missing. Call it within [change]. */
    fun addPictures(bytes: ByteArray) {
        save(bytes, PICTURES)
    }

    private fun nameOf(bytes: ByteArray) = hex(MessageDigest.getInstance("SHA-256").apply { update(bytes) })

    private fun hex(digest: MessageDigest) = digest.digest().joinToString("") { "%02x".format(it) }

    /** Reads the first [most] bytes, or fewer if that's all there is. */
    private fun InputStream.readStart(most: Int): ByteArray {
        val start = ByteArray(most)
        var size = 0
        while (size < most) {
            val n = read(start, size, most - size)
            if (n < 0) break
            size += n
        }
        return start.copyOf(size)
    }

    private fun save(bytes: ByteArray, ending: String = ""): String {
        val name = nameOf(bytes) + ending
        val file = File(folder, name)
        if (file.exists()) return name
        folder.mkdirs()
        // Written under another name first, so a score is never half there.
        val part = File(folder, "$name.part")
        part.writeBytes(bytes)
        if (!part.renameTo(file)) throw IOException("Couldn't save the score")
        return name
    }

    private suspend fun read(bytes: ByteArray, saved: SavedScore, title: String): OpenSheet {
        var text: String? = null
        var tuning: TabTuning? = null
        val song = tunings.get(saved.trackId)
        val sheet = Sheet.read(bytes) {
            text = decodeText(bytes)
            tuning = TextTab.tuning(text, song, saved.prefersSongTuning)
            TextTab.toAlphaTex(text, title, TEXT_TAB_BPM, tuning) ?: TextTab.skipped(text).firstOrNull()?.let { throw BrokenTabException(it) }
        }
        return OpenSheet(sheet, saved, text, tuning)
    }

    /** Some of the parts as sound that can take the recording's place. Made once and kept in the cache. */
    suspend fun sound(trackId: Long, sheet: Sheet, parts: Set<Int>, timing: ScoreTiming, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.Default) {
            val times = timing.bars.map { timing.songMs(it.startMs).toInt() }
            // A text tab's notes change with its tuning.
            val name = "$trackId-${parts.sorted().joinToString("+")}-${Integer.toHexString(31 * times.hashCode() + sheet.notes.map { it.key }.hashCode())}.wav"
            val file = File(cache, name)
            if (!file.exists()) {
                // Earlier ones were for other parts, or lined up differently, and they're big.
                sounds(trackId).filterNot { it.isWhole }.forEach { it.delete() }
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

    /**
     * What the sound of a whole score is called, for one that has no song. Changing the score or its tuning changes this.
     * Null if there's no score that Earshot can play.
     */
    suspend fun wholeName(trackId: Long): String? {
        val saved = scores.get(trackId)?.let { withClicks(it) } ?: return null
        // How the bars are shared out between the pages can't be heard.
        if (saved.isPaged) return Clicks.read(saved.clicks)?.let { "$trackId$WHOLE${it.bpm}-${it.beats}-${it.bars.sum()}.wav" }
        // Only text tabs follow the song's tuning.
        val tuning = if (kindOf(saved.file) == ScoreKind.Text) tunings.get(trackId) else null
        return "$trackId$WHOLE${Integer.toHexString(Triple(saved.file, saved.prefersSongTuning, tuning).hashCode())}.wav"
    }

    /** The sound called [name], if it's been made. */
    fun whole(name: String): File? = File(cache, name).takeIf { it.exists() }?.also { it.setLastModified(System.currentTimeMillis()) }

    /** Makes the sound of a score that has no song, called [name], with all its parts at the score's own tempo. For a PDF or pictures, that's its metronome. */
    suspend fun makeWhole(track: Track, name: String, onProgress: (Float) -> Unit): File = withContext(Dispatchers.Default) {
        val saved = scores.get(track.id)
        val making = File(cache, "making-$name")
        try {
            if (saved?.isPaged == true) {
                val clicks = Clicks.read(saved.clicks)?.takeIf { it.fits } ?: throw FileNotFoundException("The metronome isn't set, or is too long")
                clicks.play(making, onProgress) { ensureActive() }
            } else {
                val sheet = (open(track) as? OpenSheet)?.sheet ?: throw FileNotFoundException("The score has gone")
                sheet.play(context, sheet.parts.map { it.index }.toSet(), ScoreTiming(sheet.bars, emptyList()), making, onProgress) { ensureActive() }
            }
            // They're big, so only the latest few are kept.
            sounds(track.id).filter { it.isWhole }.forEach { it.delete() }
            cache.listFiles().orEmpty().filter { it.isWhole }.sortedByDescending { it.lastModified() }.let { others ->
                var bytes = making.length()
                others.filterIndexed { i, other ->
                    bytes += other.length()
                    i >= MOST_WHOLE - 1 || bytes > MOST_WHOLE_BYTES
                }
            }.forEach { it.delete() }
            val file = File(cache, name)
            if (!making.renameTo(file)) throw IOException("Couldn't save the sound")
            file
        } finally {
            making.delete()
        }
    }

    private val File.isWhole get() = WHOLE in name && !name.startsWith("making-")

    /** What kind of score a file is, from how it begins. Null if it isn't there. */
    fun kindOf(file: String): ScoreKind? = when {
        arePictures(file) -> ScoreKind.Pictures
        isPagedName(file) -> ScoreKind.Pdf
        else -> kinds[file] ?: runCatching { File(folder, file).inputStream().buffered().use(ScoreKind::of) }.getOrNull()?.also { kinds[file] = it }
    }

    /** By file, as files never change. */
    private val kinds = ConcurrentHashMap<String, ScoreKind>()

    /** How many instruments are in a score. Null if it can't be read. It takes a moment, so the answer is kept in the cache. */
    suspend fun countParts(file: String): Int? = withContext(counting) {
        if (isPagedName(file)) return@withContext null
        val known = File(File(context.cacheDir, "part-counts").apply { mkdirs() }, file)
        runCatching { known.readText().toInt() }.getOrNull() ?: runCatching {
            val bytes = File(folder, file).readBytes()
            if (kindOf(file) == ScoreKind.Text) 1 else Sheet.read(bytes).parts.size
        }.getOrNull()?.also { count -> runCatching { known.writeText("$count") } }
    }

    private val counting = Dispatchers.IO.limitedParallelism(1)

    private val cache get() = File(context.cacheDir, "parts").apply { mkdirs() }

    private fun sounds(trackId: Long) = cache.listFiles { file -> file.name.startsWith("$trackId-") }.orEmpty().toList()

    companion object {
        /** In the name of a sound that has all of a score's parts, for one that has no song. */
        private const val WHOLE = "-all-"
        private const val MOST_WHOLE = 8

        /** Enough for the longest metronome, or an hour and a half of other scores. */
        private const val MOST_WHOLE_BYTES = 500_000_000L
        private const val BIGGEST = 20_000_000

        /** Enough for a scanned songbook. */
        private const val BIGGEST_PDF = 200_000_000L

        /** How the names of PDFs and pictures end, which is how Earshot tells them from other scores. */
        private const val PDF = ".pdf"
        private const val PICTURES = ".pictures"
        private val sheetName = Regex("[0-9a-f]{64}")
        private val pagedName = Regex("[0-9a-f]{64}\\.(pdf|pictures)")

        /** Whether it's a PDF or pictures, whose pages turn, and not a score that Earshot reads. */
        val SavedScore.isPaged: Boolean get() = isPagedName(file)
        val SavedScore.arePictures: Boolean get() = arePictures(file)

        /** Backups can come from anywhere, so this makes sure that a name is only a name. */
        fun isPagedName(name: String): Boolean = pagedName.matches(name)

        /** The same, for one that Earshot reads. */
        fun isSheetName(name: String): Boolean = sheetName.matches(name)

        fun arePictures(name: String): Boolean = isPagedName(name) && name.endsWith(PICTURES)

        /** Text tabs don't say. Lining the tab up with the song sorts it out. */
        private const val TEXT_TAB_BPM = 120
    }
}
