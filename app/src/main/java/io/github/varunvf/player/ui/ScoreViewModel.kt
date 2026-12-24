package io.github.varunvf.player.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.BackupRepository
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.score.BarMark
import io.github.varunvf.player.score.LineUp
import io.github.varunvf.player.score.Notation
import io.github.varunvf.player.score.LockedPdfException
import io.github.varunvf.player.score.OpenPdf
import io.github.varunvf.player.score.OpenScore
import io.github.varunvf.player.score.OpenSheet
import io.github.varunvf.player.score.PageTurns
import io.github.varunvf.player.score.PdfPages
import io.github.varunvf.player.score.ScoreTiming
import io.github.varunvf.player.score.Sheet
import io.github.varunvf.player.score.SheetColours
import io.github.varunvf.player.score.SheetLayout
import io.github.varunvf.player.score.SheetPiece
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The tab or score of the song that's being practised. */
class ScoreViewModel(app: Application) : AndroidViewModel(app) {
    private val earshot = app as EarshotApp
    private val shelf = earshot.scores

    /** alphaTab isn't made for several threads, so everything that draws or reads a score takes turns on this. */
    private val desk = Dispatchers.Default.limitedParallelism(1)

    /** PDFs are drawn by Android, so they don't have to wait for that. */
    private val pdfDesk = Dispatchers.IO.limitedParallelism(1)

    private var track: Track? = null

    /** The song's PDF. A song has this or a [sheet]. */
    var pdf by mutableStateOf<PdfPages?>(null)
        private set

    /** The song has page turns, but its PDF isn't on this phone. */
    var pdfMissing by mutableStateOf(false)
        private set
    var turns by mutableStateOf(PageTurns())
        private set

    /** Pages that have been drawn lately, so that turning to one doesn't take a moment. */
    private val drawn = object : LruCache<Pair<Int, Int>, Bitmap>(DRAWN_BYTES) {
        override fun sizeOf(key: Pair<Int, Int>, value: Bitmap) = value.byteCount
    }

    var sheet by mutableStateOf<Sheet?>(null)
        private set

    /** What the score was read from, if it's a text tab. */
    var text by mutableStateOf<String?>(null)
        private set
    var opened by mutableStateOf(false)
        private set
    var timing by mutableStateOf<ScoreTiming?>(null)
        private set
    var layout by mutableStateOf<SheetLayout?>(null)
        private set
    var part by mutableIntStateOf(0)
        private set
    var notation by mutableStateOf(Notation.Tab)
        private set

    /** The instruments to hear in the recording's place, by their numbers. Null for the recording itself. */
    var hearing by mutableStateOf<Set<Int>?>(null)
        private set

    /** How much of a part's sound has been made, or null when that isn't going on. */
    var making by mutableStateOf<Float?>(null)
        private set
    var listening by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    private var laying: Job? = null
    private var sounding: Job? = null
    private var page: Page? = null

    private data class Page(val widthPx: Int, val density: Float, val colours: SheetColours, val labelled: Boolean)

    fun open(track: Track) {
        if (this.track?.id == track.id) return
        this.track = track
        opened = false
        show(null)
        viewModelScope.launch {
            val score = shelf.open(track)
            if (isStillFor(track, score)) {
                show(score)
                opened = true
            }
        }
    }

    /** Whether the same song is open as when its score began to load. If not, the score isn't needed. */
    private fun isStillFor(track: Track, score: OpenScore?): Boolean {
        if (this.track?.id == track.id) return true
        (score as? OpenPdf)?.pages?.close()
        return false
    }

    fun add(uri: Uri) = add("Earshot can't read that file. Try a PDF, Guitar Pro, MusicXML or a text tab") { shelf.add(it, uri) }

    /** Uses a tab that was pasted or typed. */
    fun add(text: String) = add("There's no tab in that. It needs a line of dashes for each string") { shelf.add(it, text) }

    private fun add(problem: String, added: suspend (Track) -> OpenScore) {
        val track = track ?: return
        viewModelScope.launch {
            try {
                val score = added(track)
                if (!isStillFor(track, score)) return@launch
                hear(null)
                show(score)
                when (score) {
                    is OpenSheet -> if (score.saved.marks.isEmpty()) listen()
                    is OpenPdf -> if ((shelf.pdfBytes(score.saved.file) ?: 0) > BackupRepository.MAX_PDF_BYTES) {
                        message = "This PDF is too big for backups, so keep a copy. Its page turns do go in"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: LockedPdfException) {
                message = "That PDF has a password. Save a copy without one, then choose that"
            } catch (_: Exception) {
                message = problem
            }
        }
    }

    fun remove() {
        val track = track ?: return
        hear(null)
        show(null)
        viewModelScope.launch { shelf.remove(track.id) }
    }

    private fun show(opened: OpenScore?) {
        val before = pdf
        pdf = (opened as? OpenPdf)?.pages
        pdfMissing = opened is OpenPdf && opened.pages == null
        turns = if (opened is OpenPdf) PageTurns.read(opened.saved.marks) else PageTurns()
        drawn.evictAll()
        // Waits for a page that's being drawn.
        if (before != null) viewModelScope.launch(pdfDesk) { before.close() }
        val score = opened as? OpenSheet
        val sheet = score?.sheet
        this.sheet = sheet
        text = score?.text
        layout = null
        byHand = false
        timing = sheet?.let { ScoreTiming(it.bars, BarMark.read(score.saved.marks)) }
        // Most people opening a tab play guitar.
        part = score?.saved?.part?.takeIf { it in sheet!!.parts.indices } ?: sheet?.parts?.firstOrNull { it.hasTab }?.index ?: 0
        notation = Notation.entries.find { it.name == score?.saved?.notation } ?: Notation.Tab
        layOut()
    }

    /** Page [page] of the PDF if it's been drawn already. */
    fun drawnPage(page: Int, widthPx: Int): Bitmap? = drawn[page to widthPx]

    suspend fun drawPage(page: Int, widthPx: Int): Bitmap? {
        val pdf = pdf ?: return null
        drawnPage(page, widthPx)?.let { return it }
        val picture = withContext(pdfDesk) { runCatching { pdf.draw(page, widthPx) }.getOrNull() } ?: return null
        if (this.pdf === pdf) drawn.put(page to widthPx, picture)
        return picture
    }

    /** Lets go of the memory that pages take. */
    fun forgetDrawnPages() = drawn.evictAll()

    fun changeTurns(new: PageTurns) {
        val track = track ?: return
        if (pdf == null) return
        turns = new
        val before = savingTurns
        savingTurns = viewModelScope.launch {
            before?.join()
            shelf.saveTurns(track.id, new)
        }
    }

    private var savingTurns: Job? = null

    /** What to fit the score to. [labelled] leaves room for the names of sections. */
    fun setPage(widthPx: Int, density: Float, colours: SheetColours, labelled: Boolean) {
        val new = Page(widthPx, density, colours, labelled)
        if (new == page) return
        page = new
        layOut()
    }

    private fun layOut() {
        val sheet = sheet ?: return
        val page = page ?: return
        val part = part
        val notation = notation
        laying?.cancel()
        laying = viewModelScope.launch {
            layout = withContext(desk) {
                runCatching { sheet.layOut(getApplication(), part, notation, page.widthPx, page.density, page.colours, page.labelled) }.getOrNull()
            }
            if (layout == null) message = "This part can't be shown"
        }
    }

    suspend fun draw(layout: SheetLayout, piece: SheetPiece) = withContext(desk) { runCatching { layout.draw(piece) }.getOrNull() }

    fun pickPart(index: Int) {
        if (index == part) return
        part = index
        saveShown()
        layOut()
    }

    fun pickNotation(notation: Notation) {
        this.notation = notation
        saveShown()
        layOut()
    }

    private fun saveShown() {
        val track = track ?: return
        viewModelScope.launch { shelf.saveShown(track.id, part, notation) }
    }

    /** Looks for the score's notes in the recording. */
    fun listen() {
        val sheet = sheet ?: return
        val track = track ?: return
        if (listening) return
        listening = true
        viewModelScope.launch {
            val found = try {
                earshot.waveforms.onsets(track)?.let { onsets ->
                    val pitches = earshot.waveforms.pitches(track)
                    withContext(Dispatchers.Default) { LineUp.find(sheet.bars, sheet.notes, onsets, pitches, sheet.bpm, onsets.tempo()) }
                }
            } finally {
                listening = false
            }
            if (this@ScoreViewModel.sheet !== sheet) return@launch
            if (found == null) message = "Earshot couldn't match this to the song. Line it up by hand below"
            else {
                setMarks(found)
                message = "Lined up with the song. Check that the line is on the beat"
            }
        }
    }

    /** Says that a bar starts at [songMs]. Marks after the first two keep the ones already there. */
    fun markBar(played: Int, songMs: Double) {
        val now = timing ?: return
        // The first mark by hand starts over from what was heard, which must have been wrong.
        val others = if (byHand) now.marks.filter { it.played != played } else emptyList()
        byHand = true
        val fits = others.filter { (it.played < played) == (it.songMs < songMs) }
        setMarks((fits + BarMark(played, songMs)).sortedBy { it.played })
    }

    private var byHand = false

    fun shift(byMs: Double) {
        val marks = timing?.marks?.ifEmpty { listOf(BarMark(0, 0.0)) } ?: return
        setMarks(marks.map { it.copy(songMs = it.songMs + byMs) })
    }

    private fun setMarks(marks: List<BarMark>) {
        val sheet = sheet ?: return
        val track = track ?: return
        timing = ScoreTiming(sheet.bars, marks)
        viewModelScope.launch { shelf.saveMarks(track.id, marks) }
        hearing?.let(::hear)
    }

    /** Plays these instruments in the recording's place, or brings the recording back. */
    fun hear(parts: Set<Int>?) {
        val track = track ?: return
        sounding?.cancel()
        making = null
        hearing = parts?.ifEmpty { null }
        val chosen = hearing
        if (chosen == null) {
            earshot.practice.hear(null)
            return
        }
        val sheet = sheet ?: return
        val timing = timing ?: return
        sounding = viewModelScope.launch {
            making = 0f
            try {
                // The user may be picking several.
                delay(SETTLE_MS)
                val file = withContext(desk) { shelf.sound(track.id, sheet, chosen, timing) { making = it } }
                earshot.practice.hear(file.toUri())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                hearing = null
                earshot.practice.hear(null)
                message = "Earshot couldn't play that"
            }
            making = null
        }
    }

    fun toggleHearing(part: Int) {
        val now = hearing.orEmpty()
        hear(if (part in now) now - part else now + part)
    }

    override fun onCleared() {
        earshot.practice.hear(null)
        pdf?.close()
    }

    private companion object {
        const val SETTLE_MS = 400L
        const val DRAWN_BYTES = 96 * 1024 * 1024
    }
}
