package io.github.varunvf.player.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.score.BarMark
import io.github.varunvf.player.score.Hearing
import io.github.varunvf.player.score.LineUp
import io.github.varunvf.player.score.Notation
import io.github.varunvf.player.score.ScoreTiming
import io.github.varunvf.player.score.Sheet
import io.github.varunvf.player.score.SheetColours
import io.github.varunvf.player.score.SheetLayout
import io.github.varunvf.player.score.SheetPiece
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The tab or score of the song that's being practised. */
class ScoreViewModel(app: Application) : AndroidViewModel(app) {
    private val earshot = app as EarshotApp
    private val shelf = earshot.scores

    /** alphaTab isn't made for several threads, so everything that draws or reads a score takes turns on this. */
    private val desk = Dispatchers.Default.limitedParallelism(1)

    private var track: Track? = null
    var sheet by mutableStateOf<Sheet?>(null)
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
    var hearing by mutableStateOf(Hearing.Recording)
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

    private data class Page(val widthPx: Int, val density: Float, val colours: SheetColours)

    fun open(track: Track) {
        if (this.track?.id == track.id) return
        this.track = track
        opened = false
        show(null, emptyList())
        viewModelScope.launch {
            show(shelf.open(track), shelf.marks(track.id))
            opened = true
        }
    }

    fun add(uri: Uri) {
        val track = track ?: return
        viewModelScope.launch {
            try {
                val added = shelf.add(track, uri)
                hear(Hearing.Recording)
                show(added, emptyList())
                listen()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Earshot can't read that file. Try Guitar Pro, MusicXML or a text tab"
            }
        }
    }

    fun remove() {
        val track = track ?: return
        hear(Hearing.Recording)
        shelf.remove(track.id)
        show(null, emptyList())
    }

    private fun show(sheet: Sheet?, marks: List<BarMark>) {
        this.sheet = sheet
        layout = null
        byHand = false
        timing = sheet?.let { ScoreTiming(it.bars, marks) }
        // Most people opening a tab play guitar.
        part = sheet?.parts?.firstOrNull { it.hasTab }?.index ?: 0
        layOut()
    }

    fun setPage(widthPx: Int, density: Float, colours: SheetColours) {
        val new = Page(widthPx, density, colours)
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
                runCatching { sheet.layOut(getApplication(), part, notation, page.widthPx, page.density, page.colours) }.getOrNull()
            }
            if (layout == null) message = "This part can't be shown"
        }
    }

    suspend fun draw(layout: SheetLayout, piece: SheetPiece) = withContext(desk) { runCatching { layout.draw(piece) }.getOrNull() }

    fun pickPart(index: Int) {
        if (index == part) return
        part = index
        layOut()
        if (hearing != Hearing.Recording) hear(hearing)
    }

    fun pickNotation(notation: Notation) {
        this.notation = notation
        layOut()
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
                    withContext(Dispatchers.Default) { LineUp.find(sheet.bars, sheet.noteStartsMs, onsets, sheet.bpm, onsets.tempo()) }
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
        if (hearing != Hearing.Recording) hear(hearing)
    }

    fun hear(what: Hearing) {
        val track = track ?: return
        sounding?.cancel()
        making = null
        hearing = what
        if (what == Hearing.Recording) {
            earshot.practice.hear(null)
            return
        }
        val sheet = sheet ?: return
        val timing = timing ?: return
        sounding = viewModelScope.launch {
            making = 0f
            try {
                val file = withContext(desk) { shelf.sound(track.id, sheet, part, what == Hearing.Others, timing) { making = it } }
                earshot.practice.hear(file.toUri())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                hearing = Hearing.Recording
                message = "Earshot couldn't play this part"
            }
            making = null
        }
    }

    override fun onCleared() = earshot.practice.hear(null)
}
