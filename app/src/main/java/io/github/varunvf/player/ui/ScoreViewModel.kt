package io.github.varunvf.player.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import io.github.varunvf.player.EarshotApp
import io.github.varunvf.player.data.BackupRepository
import io.github.varunvf.player.data.SavedScore
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.fileName
import io.github.varunvf.player.playback.PracticeController
import io.github.varunvf.player.playback.TapTempo
import io.github.varunvf.player.score.BarMark
import io.github.varunvf.player.score.BrokenTabException
import io.github.varunvf.player.score.Clicks
import io.github.varunvf.player.score.LineUp
import io.github.varunvf.player.score.Notation
import io.github.varunvf.player.score.LockedPdfException
import io.github.varunvf.player.score.NotAllPicturesException
import io.github.varunvf.player.score.OpenPages
import io.github.varunvf.player.score.OpenScore
import io.github.varunvf.player.score.OpenSheet
import io.github.varunvf.player.score.PageTurns
import io.github.varunvf.player.score.ScorePages
import io.github.varunvf.player.score.ScoreShelf
import io.github.varunvf.player.score.ScoreTiming
import io.github.varunvf.player.score.Sheet
import io.github.varunvf.player.score.SheetColours
import io.github.varunvf.player.score.SheetLayout
import io.github.varunvf.player.score.SheetPiece
import io.github.varunvf.player.score.TabTuning
import io.github.varunvf.player.score.TextTab
import io.github.varunvf.player.score.moved
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The tab or score of the song that's being practised. */
class ScoreViewModel(app: Application) : EarshotViewModel(app) {
    private val earshot = app as EarshotApp
    private val shelf = earshot.scores

    /** alphaTab isn't made for several threads, so everything that draws or reads a score takes turns on this. */
    private val desk = Dispatchers.Default.limitedParallelism(1)

    /** PDFs and pictures are drawn by Android, so they don't have to wait for that. */
    private val pageDesk = Dispatchers.IO.limitedParallelism(1)

    private var track: Track? = null

    /** The song is only this score. There's no recording, so the player has the score's own sound, with all its instruments. */
    val isAlone: Boolean get() = track?.isScoreOnly == true

    /** The song's PDF or pictures. A song has these or a [sheet]. */
    var pages by mutableStateOf<ScorePages?>(null)
        private set

    /** The song has page turns, but their PDF or pictures aren't on this phone. */
    var missing by mutableStateOf<SavedScore?>(null)
        private set

    /** Reading a new score, which can take a while with several pictures. */
    var adding by mutableStateOf(false)
        private set
    var turns by mutableStateOf(PageTurns())
        private set

    /** The metronome that plays a PDF or pictures without a song. It says when the pages turn, too. */
    var clicks by mutableStateOf<Clicks?>(null)
        private set

    /** Earshot has only guessed the metronome, so the user should be asked for it. */
    var asksForClicks by mutableStateOf(false)

    /** The tempo that the user is tapping, until it's set. */
    var tapped by mutableStateOf<Int?>(null)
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

    /** How a text tab is tuned. */
    var tuning by mutableStateOf<TabTuning?>(null)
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

    /** The instruments to hear in the recording's place, by their numbers. Null for the recording itself, or for all of them if there's none. */
    var hearing by mutableStateOf<Set<Int>?>(null)
        private set

    /** How much of a part's sound has been made, or null when that isn't going on. */
    var making by mutableStateOf<Float?>(null)
        private set

    /** Like [making], for the whole of a score that has no recording. */
    var makingWhole by mutableStateOf<Float?>(null)
        private set
    var listening by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    /** What was left out of a text tab that's just been added from a file. A typed one says so while it's being typed. */
    var skipped by mutableStateOf(emptyList<TextTab.Skipped>())

    private var laying: Job? = null
    private var sounding: Job? = null
    private var page: Page? = null

    private data class Page(val widthPx: Int, val density: Float, val colours: SheetColours, val labelled: Boolean)

    fun open(track: Track) {
        // One that wasn't there the last time can have come with a backup.
        val hasNone = opened && !adding && sheet == null && pages == null
        if (this.track?.id == track.id && !hasNone) return
        setTapped()
        this.track = track
        opened = false
        // It was picked for this song, so it mustn't wait for another one if the user leaves before this has opened.
        val add = onceOpened
        onceOpened = null
        // What was heard of the last song says nothing about this one.
        sounding?.cancel()
        hearing = null
        making = null
        asksForClicks = false
        show(null)
        viewModelScope.launch {
            val score = shelf.open(track)
            if (isStillFor(track, score)) {
                show(score)
                opened = true
                if (score != null && clicks != null && shelf.guessed.remove(track.id)) {
                    asksForClicks = true
                    hearChanged(track, score)
                }
                add?.invoke()
            }
        }
        followingSound?.cancel()
        makingWhole = null
        if (track.isScoreOnly) followingSound = viewModelScope.launch { earshot.scoreSounds.progress(track.id).collect { makingWhole = it } }
        followingTuning?.cancel()
        followingTuning = viewModelScope.launch { earshot.database.tuningDao().observe(track.id).distinctUntilChanged().drop(1).collect { retune() } }
    }

    private var followingTuning: Job? = null
    private var followingSound: Job? = null

    /** What the user picked, if Android closed Earshot meanwhile and the song isn't open yet. */
    private var onceOpened: (() -> Unit)? = null

    /** Whether to play a text tab in the song's tuning, rather than the one that its letters say. */
    fun preferSongTuning(prefer: Boolean) {
        val track = track ?: return
        viewModelScope.launch {
            shelf.savePrefersSongTuning(track.id, prefer)
            retune()
        }
    }

    /** Reads a text tab again once its tuning has changed. Everything else about it stays as it was. */
    private suspend fun retune() {
        val track = track ?: return
        val before = sheet
        if (text == null) return
        val score = shelf.open(track) as? OpenSheet ?: return
        // Another tab may have taken its place meanwhile.
        if (this.track?.id != track.id || sheet !== before) return
        sheet = score.sheet
        tuning = score.tuning
        timing = ScoreTiming(score.sheet.bars, timing?.marks.orEmpty())
        layOut()
        if (hearing == null) hearWhole(track) else hear(hearing)
    }

    /** Goes back to the recording. Without one, that's the score as it is now, as the player may have it from before a change. */
    private suspend fun hearWhole(track: Track) = earshot.practice.hear(if (track.isScoreOnly) earshot.scoreSounds.address(track) else null, track.id)

    /** Whether the same song is open as when its score began to load. If not, the score isn't needed. */
    private fun isStillFor(track: Track, score: OpenScore?): Boolean {
        if (this.track?.id == track.id) return true
        (score as? OpenPages)?.pages?.close()
        return false
    }

    /** Uses a picked file, or several pictures. [inOrder] is false if they come in any order, and then they go by their names. */
    fun add(uris: List<Uri>, inOrder: Boolean) = add(NOT_A_SCORE, fromFile = true) { track ->
        shelf.add(track, if (inOrder || uris.size < 2) uris else withContext(Dispatchers.IO) { byName(uris) })
    }

    /** Screenshots have the time in their names, so this is the order that they were taken in. */
    private fun byName(uris: List<Uri>): List<Uri> = uris.sortedBy { uri ->
        val name = fileName(getApplication(), uri) ?: uri.lastPathSegment.orEmpty()
        // So that 10 comes after 9.
        name.lowercase().replace(Regex("[0-9]+")) { it.value.padStart(20, '0') }
    }

    /** Changes which pictures the song has, as [ScoreShelf.changePictures] says. */
    fun changePictures(order: List<Int>, extra: List<Uri> = emptyList()) =
        add("Earshot couldn't change the pictures", order = order) { shelf.changePictures(it, order, extra) }

    /** Uses a tab that was pasted or typed. */
    fun add(text: String) = add(NO_TAB) { shelf.add(it, text) }

    /** [order] is for the same pages in a new order: where each was before. */
    private fun add(problem: String, fromFile: Boolean = false, order: List<Int>? = null, added: suspend (Track) -> OpenScore?) {
        val track = track ?: run {
            onceOpened = { add(problem, fromFile, order, added) }
            return
        }
        setTapped()
        viewModelScope.launch {
            adding = true
            val pagesBefore = pages?.sizes?.size
            try {
                savingTurns?.join()
                settingClicks?.join()
                val score = added(track)
                if (!isStillFor(track, score)) return@launch
                val clicksBefore = clicks
                if (track.isScoreOnly) sounding?.cancel() else hear(null)
                show(score)
                when (score) {
                    is OpenSheet -> {
                        if (fromFile) skipped = score.text?.let(TextTab::skipped).orEmpty()
                        if (track.isScoreOnly) hearChanged(track, score) else if (score.saved.marks.isEmpty()) listen()
                    }
                    is OpenPages -> {
                        val now = clicks
                        if (now != null && clicksBefore != null) hearClicks(track, clicksBefore, now, order ?: clicksBefore.bars.indices.toList())
                        else if (now != null) {
                            hearChanged(track, score)
                            asksForClicks = true
                        }
                        if ((shelf.fileBytes(score.saved.file) ?: 0) > BackupRepository.MAX_PAGED_BYTES) {
                            message = tooBigForBackups(hasClicks = now != null)
                        } else if (score.pages?.arePictures == true && pagesBefore == null && score.pages.sizes.size > 1) {
                            message = "If they're in the wrong order, open the menu and choose Pictures"
                        }
                    }
                    null -> {}
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = scoreProblem(e, problem)
            } catch (e: OutOfMemoryError) {
                message = scoreProblem(e, problem)
            } finally {
                adding = false
            }
        }
    }

    /** Plays a score that has no recording as it is now. */
    private suspend fun hearChanged(track: Track, score: OpenScore) {
        hearing = null
        making = null
        earshot.loneScores.changed(track.id, score)
        val length = (score as? OpenSheet)?.sheet?.lengthMs ?: clicks?.lengthMs ?: 0
        val bpm = shelf.bpm(track)
        // The bars that were looped may have gone.
        earshot.practice.change {
            val end = it.loopEndMs ?: it.loopStartMs?.plus(PracticeController.SHORTEST_LOOP_MS) ?: 0
            if (it.trackId != track.id) it else (if (end > length) it.withParts(emptyList()) else it).copy(bpm = bpm ?: it.bpm)
        }
        hearWhole(track)
    }

    /** Sets the metronome, for a PDF or pictures without a song. */
    fun changeClicks(new: Clicks) {
        val track = track ?: return
        val before = clicks ?: return
        if (adding || new == before) return
        if (!new.fits) {
            message = "That would last more than 3 hours, which is too long to play"
            return
        }
        clicks = new
        turns = new.turns
        val earlier = settingClicks
        // Leaving mustn't stop this halfway, with some things on the old beats.
        settingClicks = earshot.scope.launch {
            earlier?.join()
            hearClicks(track, before, new, before.bars.indices.toList())
        }
    }

    private var settingClicks: Job? = null
    private val taps = TapTempo()
    private var settling: Job? = null

    /** Every tap makes the tempo more exact, so it's only set after the last one. */
    fun tapTempo() {
        tapped = taps.tap(SystemClock.elapsedRealtime())?.bpm ?: tapped
        settling?.cancel()
        settling = viewModelScope.launch {
            delay(TAPS_SETTLE_MS)
            setTapped()
        }
    }

    /** Sets the tempo that was tapped, without waiting for more taps. */
    fun setTapped() {
        val new = tapped?.let { clicks?.copy(bpm = it) }
        tapped = null
        if (new == null) return
        // It's the tempo that the user wants to hear now.
        if (new.fits) earshot.practice.change { it.copy(speed = 100, trainer = false) }
        changeClicks(new)
    }

    /** Plays the metronome as it is [now]. The loop, and where the player is, stay on the same beats. */
    private suspend fun hearClicks(track: Track, before: Clicks, now: Clicks, order: List<Int>) {
        earshot.practice.last(track.id) // Waits for a loop that's still being saved, so that it moves too.
        earshot.loneScores.changeClicks(track.id, before, now, order)
        earshot.practice.hear(earshot.scoreSounds.address(track), track.id) { before.moved(it, now, order) }
        // After the player has moved, as this can take it to the start of the loop.
        earshot.practice.change { if (it.trackId == track.id) it.moved(before, now, order) else it }
    }

    fun remove() {
        val track = track ?: return
        hear(null)
        show(null)
        viewModelScope.launch { shelf.remove(track.id) }
    }

    private fun show(opened: OpenScore?) {
        val before = pages
        pages = (opened as? OpenPages)?.pages
        missing = opened?.saved?.takeIf { opened is OpenPages && opened.pages == null }
        clicks = if (opened is OpenPages && isAlone) Clicks.read(opened.saved.clicks) else null
        turns = clicks?.turns ?: if (opened is OpenPages) PageTurns.read(opened.saved.marks) else PageTurns()
        drawn.evictAll()
        // Waits for a page that's being drawn.
        if (before != null) viewModelScope.launch(pageDesk) { before.close() }
        val score = opened as? OpenSheet
        val sheet = score?.sheet
        this.sheet = sheet
        text = score?.text
        tuning = score?.tuning
        skipped = emptyList()
        layout = null
        byHand = false
        timing = sheet?.let { ScoreTiming(it.bars, BarMark.read(score.saved.marks)) }
        // Most people opening a tab play guitar.
        part = score?.saved?.part?.takeIf { it in sheet!!.parts.indices } ?: sheet?.parts?.firstOrNull { it.hasTab }?.index ?: 0
        notation = Notation.entries.find { it.name == score?.saved?.notation } ?: Notation.Tab
        layOut()
    }

    /** Page [page] of [pages] if it's been drawn already. */
    fun drawnPage(page: Int, widthPx: Int): Bitmap? = drawn[page to widthPx]

    suspend fun drawPage(page: Int, widthPx: Int): Bitmap? {
        val pages = pages ?: return null
        drawnPage(page, widthPx)?.let { return it }
        val picture = withContext(pageDesk) { runCatching { pages.draw(page, widthPx) }.getOrNull() } ?: return null
        if (this.pages === pages) drawn.put(page to widthPx, picture)
        return picture
    }

    /** Lets go of the memory that pages take. */
    fun forgetDrawnPages() = drawn.evictAll()

    fun changeTurns(new: PageTurns) {
        val track = track ?: return
        if (pages == null) return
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
        if (listening && listeningTo === sheet) return
        listeningTo = sheet
        lining?.cancel()
        lining = viewModelScope.launch {
            // Two at once could take too much memory, and one that's been cancelled still takes a while to stop.
            val found = oneAtATime.withLock {
                listening = true
                try {
                    earshot.waveforms.onsets(track)?.let { onsets ->
                        val pitches = earshot.waveforms.pitches(track)
                        withContext(Dispatchers.Default) { LineUp.find(sheet.bars, sheet.notes, onsets, pitches, sheet.bpm, onsets.tempo()) }
                    }
                } catch (_: OutOfMemoryError) {
                    null // Long songs with many bars need a lot.
                } finally {
                    listening = false
                }
            }
            if (this@ScoreViewModel.sheet !== sheet) return@launch
            if (found == null) message = "Earshot couldn't match this to the song. Line it up by hand below"
            else {
                setMarks(found)
                message = "Lined up with the song. Check that the line is on the beat"
            }
        }
    }

    private val oneAtATime = Mutex()
    private var lining: Job? = null
    private var listeningTo: Sheet? = null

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
        val before = timing
        val now = ScoreTiming(sheet.bars, marks)
        timing = now
        if (before != null) earshot.practice.change { practice ->
            val from = practice.loopStartMs
            val to = practice.loopEndMs
            // The same bars stay looped, wherever they are in the song now.
            val moved = if (practice.trackId != track.id || practice.parts != null || from == null || to == null) null else before.moved(from..to, now)
            if (moved == null) practice else practice.withParts(listOf(moved))
        }
        viewModelScope.launch { shelf.saveMarks(track.id, marks) }
        hearing?.let(::hear)
    }

    /** Plays these instruments in the recording's place, or brings the recording back. */
    fun hear(parts: Set<Int>?) {
        val track = track ?: return
        val everything = track.isScoreOnly && parts?.size == sheet?.parts?.size
        val chosen = parts?.ifEmpty { null }.takeUnless { everything }
        // There's nothing to go back from, and changing over would be heard.
        if (track.isScoreOnly && chosen == null && hearing == null) return
        sounding?.cancel()
        making = null
        hearing = chosen
        if (chosen == null) {
            if (track.isScoreOnly) viewModelScope.launch { hearWhole(track) } else earshot.practice.hear(null)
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
                earshot.practice.hear(file.toUri(), track.id)
            } catch (e: CancellationException) {
                if (hearing == null) making = null // It can have got a little further since.
                throw e
            } catch (_: Exception) {
                hearing = null
                earshot.practice.hear(null)
                message = "Earshot couldn't play that"
            } catch (_: OutOfMemoryError) {
                hearing = null
                earshot.practice.hear(null)
                message = "That's too much for this phone to play"
            }
            making = null
        }
    }

    fun toggleHearing(part: Int) {
        val now = hearing ?: if (isAlone) sheet?.parts.orEmpty().map { it.index }.toSet() else emptySet()
        hear(if (part in now) now - part else now + part)
    }

    override fun onCleared() {
        setTapped()
        if (!isAlone || hearing != null) earshot.practice.hear(null)
        pages?.close()
    }

    private companion object {
        const val SETTLE_MS = 400L
        const val TAPS_SETTLE_MS = 1_200L
        const val DRAWN_BYTES = 96 * 1024 * 1024
    }
}

const val NOT_A_SCORE = "Earshot can't read that. Try a PDF, picture, Guitar Pro, MusicXML or a text tab"
const val NO_TAB = "There's no tab in that. It needs a line of dashes for each string"

/** For a PDF or pictures over [BackupRepository.MAX_PAGED_BYTES]. What was set for them is still backed up. */
fun tooBigForBackups(hasClicks: Boolean) =
    "This is too big for backups, so keep a copy. Its ${if (hasClicks) "metronome does" else "page turns do"} go in"

/** What to tell the user when a score couldn't be added. [otherwise] is for when it's only that Earshot can't read it. */
fun scoreProblem(problem: Throwable, otherwise: String): String = when (problem) {
    is LockedPdfException -> "That PDF has a password. Save a copy without one, then choose that"
    is BrokenTabException -> "This tab can't be read. ${problem.skipped}"
    is NotAllPicturesException -> "Choose one file, or several pictures"
    is OutOfMemoryError -> "That's too big for this phone to open"
    else -> otherwise
}
