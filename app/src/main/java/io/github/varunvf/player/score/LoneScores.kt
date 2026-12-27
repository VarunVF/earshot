package io.github.varunvf.player.score

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import io.github.varunvf.player.chords.ChordSheet
import io.github.varunvf.player.data.AppDatabase
import io.github.varunvf.player.data.Lyrics
import io.github.varunvf.player.data.Onsets
import io.github.varunvf.player.data.Pitches
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.SCORE_PREFIX
import io.github.varunvf.player.data.SOURCE_SCORE
import io.github.varunvf.player.data.SavedChords
import io.github.varunvf.player.data.SavedLyrics
import io.github.varunvf.player.data.SavedScore
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.TypedLyrics
import io.github.varunvf.player.data.fileName
import io.github.varunvf.player.playback.PracticeController
import io.github.varunvf.player.score.ScoreShelf.Companion.isPaged
import java.io.IOException
import java.util.UUID
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** The song already has a score, which this one would take the place of. */
class HasScoreException : Exception("The song already has a score")

/** The score's file isn't on this phone. */
class LostScoreException : IOException("The score's file is missing")

/** Scores in the library that have no recording, only what's written down. [ScoreSounds] plays them. */
class LoneScores(
    private val context: Context,
    private val database: AppDatabase,
    private val shelf: ScoreShelf,
    private val onsets: suspend (Track) -> Onsets?,
    private val pitches: suspend (Track) -> Pitches?,
) {
    /** [skipped] is what had to be left out, if it's a text tab. A PDF or pictures have a metronome, which the user should set. */
    class Added(val track: Track, val skipped: List<TextTab.Skipped>, val hasClicks: Boolean)

    /** Adds a picked file. If it's in the library already, that's the one that comes back. Throws as [ScoreShelf.add] does. */
    suspend fun add(uri: Uri): Added {
        val name = withContext(Dispatchers.IO) { fileName(context, uri) }
        return add(name?.substringBeforeLast('.')?.trim().orEmpty().ifEmpty { "Untitled score" }) { named, place -> shelf.addAlone(uri, named, place) }
    }

    /** Adds a tab that was typed or pasted. */
    suspend fun add(text: String, name: String): Added =
        add(name.trim().ifEmpty { "Untitled tab" }) { named, place -> shelf.addAlone(text, named, place) }

    /** Adds several pictures, in order. */
    suspend fun add(pictures: List<Uri>, name: String): Added =
        add(name.trim().ifEmpty { "Untitled score" }) { _, place -> shelf.addAlone(pictures, place) }

    private suspend fun add(name: String, keep: suspend (String, suspend (OpenScore, Long) -> Long) -> OpenScore): Added {
        val score = keep(name) { score, size -> placeFor(score, name, size) }
        if (score is OpenPages) score.pages?.close()
        val track = checkNotNull(database.trackDao().get(score.saved.trackId))
        return Added(track, (score as? OpenSheet)?.text?.let(TextTab::skipped).orEmpty(), hasClicks = score is OpenPages)
    }

    /** The library's own for this score if it has one, or else a new one. */
    private suspend fun placeFor(score: OpenScore, name: String, sizeBytes: Long): Long = database.withTransaction {
        val tracks = database.trackDao()
        val same = database.scoreDao().getAll().filter { it.file == score.saved.file }.mapNotNull { tracks.get(it.trackId) }.filter { it.isScoreOnly }
        val here = same.firstOrNull { !it.isRemoved } ?: same.firstOrNull()
        if (here != null) {
            if (here.isRemoved) tracks.setRemoved(listOf(here.id), null)
            return@withTransaction here.id
        }
        val sheet = (score as? OpenSheet)?.sheet
        tracks.insert(
            Track(
                uri = SCORE_PREFIX + UUID.randomUUID(),
                source = SOURCE_SCORE,
                mediaStoreId = null,
                // A text tab is only called what it's told.
                title = sheet?.title?.takeIf { score.text == null }?.let(::tidy) ?: name,
                artist = sheet?.artist?.let(::tidy),
                album = null,
                durationMs = lengthOf(score),
                folder = "Scores",
                mimeType = null,
                sizeBytes = sizeBytes,
                dateAddedSec = System.currentTimeMillis() / 1000,
            ),
        )
    }

    /** Some programs put unusual spaces in, which would keep a search from finding it. Null if there's nothing else. */
    private fun tidy(text: String): String? = text.replace(Regex("[\\s\\u00a0]+"), " ").trim().ifEmpty { null }

    /** Notes how long a score is now that it has been changed. */
    suspend fun changed(trackId: Long, score: OpenScore) =
        database.trackDao().setScoreLength(trackId, lengthOf(score), shelf.fileBytes(score.saved.file) ?: 0)

    private fun lengthOf(score: OpenScore): Long = when (score) {
        is OpenSheet -> score.sheet.lengthMs
        is OpenPages -> Clicks.read(score.saved.clicks)?.lengthMs ?: 0
    }

    /** Sets the metronome of a PDF or pictures. What the user made for the score stays on the same beats. [order] is as in [Clicks.moved]. */
    suspend fun changeClicks(trackId: Long, before: Clicks, now: Clicks, order: List<Int> = before.bars.indices.toList()) = database.withTransaction {
        val saved = database.scoreDao().get(trackId) ?: return@withTransaction
        shelf.saveClicks(trackId, now)
        database.trackDao().setScoreLength(trackId, now.lengthMs, shelf.fileBytes(saved.file) ?: 0)
        fun at(ms: Long) = before.moved(ms, now, order)
        database.noteDao().run { for (note in getAll()) if (note.trackId == trackId) save(note.copy(positionMs = note.positionMs?.let(::at))) }
        database.practiceDao().run {
            for (section in getAllSections()) {
                if (section.trackId != trackId) continue
                val range = before.moved(section.startMs..section.endMs, now, order)
                if (range.last > range.first) saveSection(section.copy(startMs = range.first, endMs = range.last))
            }
            get(trackId)?.let { save(it.moved(before, now, order)) }
        }
        database.lyricsDao().run { get(trackId)?.moved(trackId, ::at)?.let { saveAll(listOf(it)) } }
        database.chordsDao().run { get(trackId)?.moved(trackId, ::at)?.let { save(it) } }
        moveStarts(trackId, ::at)
    }

    /** Where a setlist starts it. */
    private suspend fun moveStarts(trackId: Long, at: (Long) -> Long) = database.playlistDao().run {
        for (entry in getAllEntries()) {
            if (entry.trackId == trackId && entry.startMs > 0) setStageOptions(entry.id, at(entry.startMs), entry.trimDb, entry.playsOn)
        }
    }

    /**
     * Gives a score without a recording to [song], with everything the user made for it, and takes it out of the library.
     * Returns whether Earshot could line it up with the song. If not, it goes by the score's own tempo until the user does.
     * A PDF or pictures turn as they did with their metronome.
     * Cancelling this while it listens changes nothing. After that it's too late, and it finishes as usual.
     */
    suspend fun addRecording(alone: Track, song: Track): Boolean {
        if (database.scoreDao().get(song.id) != null) throw HasScoreException()
        val paged = database.scoreDao().get(alone.id)?.takeIf { it.isPaged }
        if (paged != null && shelf.fileBytes(paged.file) == null) throw LostScoreException()
        val turns = Clicks.read(paged?.clicks)?.turns
        val sheet = if (paged != null) null else (shelf.open(alone) as? OpenSheet)?.sheet ?: throw LostScoreException()
        val marks = sheet?.let { withContext(Dispatchers.Default) { find(it, song) } }.orEmpty()
        val bars = sheet?.bars.orEmpty()
        withContext(NonCancellable) {
            shelf.change {
                database.withTransaction {
                    val saved = database.scoreDao().get(alone.id) ?: throw LostScoreException()
                    if (database.scoreDao().get(song.id) != null) throw HasScoreException()
                    database.scoreDao().save(saved.copy(trackId = song.id, marks = turns?.toString() ?: BarMark.write(marks), clicks = null))
                    Move(alone, song, ScoreTiming(bars, emptyList()), ScoreTiming(bars, marks)).run()
                    database.trackDao().setRemoved(listOf(alone.id), System.currentTimeMillis())
                    database.queueDao().takeOut(setOf(alone.id))
                }
            }
        }
        return marks.isNotEmpty()
    }

    /** Where the score's bars are in the song. Null if Earshot can't tell. */
    private suspend fun find(sheet: Sheet, song: Track): List<BarMark>? = try {
        onsets(song)?.let { LineUp.find(sheet.bars, sheet.notes, it, pitches(song), sheet.bpm, it.tempo()) }
    } catch (_: OutOfMemoryError) {
        null // Long songs with many bars need a lot.
    }

    /** Takes what the user made for a score to the song that it's for. What the song has already stays. */
    private inner class Move(private val from: Track, private val to: Track, private val before: ScoreTiming, private val now: ScoreTiming) {
        private fun at(ms: Long): Long = now.songMs(ms.toDouble()).roundToLong().coerceAtLeast(0).let { if (to.durationMs > 0) it.coerceAtMost(to.durationMs) else it }

        /** Whole bars stay whole. */
        private fun at(range: LongRange): LongRange = (if (now.bars.isEmpty()) null else before.moved(range, now)) ?: at(range.first)..at(range.last)

        suspend fun run() {
            if (from.favourite) database.trackDao().setFavourite(to.id, true)
            from.cover?.let { database.trackDao().setCoverIfNone(to.id, it) }
            database.tuningDao().run { if (get(to.id) == null) get(from.id)?.let { save(it.copy(trackId = to.id)) } }
            practice()
            database.noteDao().run {
                for (note in getAll()) if (note.trackId == from.id) save(note.copy(id = 0, trackId = to.id, positionMs = note.positionMs?.let(::at)))
            }
            words()
            moveStarts(from.id, ::at)
            database.playlistDao().giveEntries(from.id, to.id)
        }

        private suspend fun practice() {
            val dao = database.practiceDao()
            for (section in dao.getAllSections()) {
                if (section.trackId != from.id) continue
                val range = at(section.startMs..section.endMs)
                if (range.last > range.first) dao.saveSection(section.copy(id = 0, trackId = to.id, startMs = range.first, endMs = range.last))
            }
            val old = dao.get(from.id) ?: return
            val songs = dao.get(to.id)
            // The recording has a beat of its own.
            var new = songs ?: old.copy(trackId = to.id, bpm = Practice.USUAL_BPM, bpmChosen = false, beatAtMs = null)
            // At its usual speed, nobody has chosen one for the song yet.
            if (new.speed == 100 && !new.trainer) {
                new = new.copy(
                    speed = old.speed,
                    trainer = old.trainer,
                    trainerTarget = old.trainerTarget,
                    trainerStep = old.trainerStep,
                    trainerRepeats = old.trainerRepeats,
                    repeatsDone = old.repeatsDone,
                )
            }
            if (songs?.loopStartMs == null && songs?.loopEndMs == null) new = new.withLoopOf(old)
            dao.save(new)
        }

        private fun Practice.withLoopOf(old: Practice): Practice {
            val start = old.loopStartMs
            val end = old.loopEndMs
            if (start != null && end != null) return withParts(old.partList.ifEmpty { listOf(start..end) }.map(::at).filter { it.last > it.first })
            // One that goes on to the end of the song, or begins with it.
            return withParts(emptyList()).copy(
                loopStartMs = start?.let(::at)?.takeIf { to.durationMs <= 0 || it < to.durationMs },
                loopEndMs = end?.let(::at)?.takeIf { it > 0 },
            )
        }

        /** Lyrics and chords. */
        private suspend fun words() {
            database.lyricsDao().run { if (get(to.id) == null) get(from.id)?.moved(to.id, ::at)?.let { saveAll(listOf(it)) } }
            database.chordsDao().run { if (get(to.id) == null) get(from.id)?.moved(to.id, ::at)?.let { save(it) } }
        }
    }
}

/** The same lyrics for the song [to], each line at the time that [at] gives for its own. */
internal fun SavedLyrics.moved(to: Long, at: (Long) -> Long): SavedLyrics? = read()?.let { lyrics ->
    SavedLyrics(to, TypedLyrics.write(Lyrics(lyrics.lines.map { it.copy(timeMs = it.timeMs?.let(at)) })), typed = true)
}

/** Like the other, for chords. */
internal fun SavedChords.moved(to: Long, at: (Long) -> Long): SavedChords? = ChordSheet.read(sheet)?.let { sheet ->
    val moved = sheet.lines.map { line ->
        val start = line.timeMs ?: return@map line
        line.copy(timeMs = at(start), chords = line.chords.map { chord -> chord.copy(afterMs = chord.afterMs?.let { at(start + it) - at(start) }) })
    }
    copy(trackId = to, sheet = ChordSheet(moved).write())
}

/** The same loop once a metronome has changed. One that goes on to the end, or begins at the start, still does. */
fun Practice.moved(before: Clicks, now: Clicks, order: List<Int> = before.bars.indices.toList()): Practice {
    val start = loopStartMs
    val end = loopEndMs
    val looped = if (start != null && end != null) {
        withParts(partList.ifEmpty { listOf(start..end) }.map { before.moved(it, now, order) }.filter { it.last - it.first >= PracticeController.SHORTEST_LOOP_MS })
    } else {
        withParts(emptyList()).copy(
            loopStartMs = start?.let { before.moved(it, now, order) }?.takeIf { it < now.lengthMs },
            loopEndMs = end?.let { before.moved(0..it, now, order).last }?.takeIf { it > 0 },
        )
    }
    // The first click is a beat.
    return looped.copy(bpm = now.bpm, beatAtMs = 0)
}
