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
import io.github.varunvf.player.data.SavedLyrics
import io.github.varunvf.player.data.SavedScore
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.TypedLyrics
import io.github.varunvf.player.data.fileName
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
    /** [skipped] is what had to be left out, if it's a text tab. */
    class Added(val track: Track, val skipped: List<TextTab.Skipped>)

    /** Adds a picked file. If it's in the library already, that's the one that comes back. Throws as [ScoreShelf.add] does. */
    suspend fun add(uri: Uri): Added {
        val name = withContext(Dispatchers.IO) { fileName(context, uri) }
        return add(name?.substringBeforeLast('.')?.trim().orEmpty().ifEmpty { "Untitled score" }) { named, place -> shelf.addAlone(uri, named, place) }
    }

    /** Adds a tab that was typed or pasted. */
    suspend fun add(text: String, name: String): Added =
        add(name.trim().ifEmpty { "Untitled tab" }) { named, place -> shelf.addAlone(text, named, place) }

    private suspend fun add(name: String, keep: suspend (String, suspend (OpenSheet, Long) -> Long) -> OpenSheet): Added {
        val score = keep(name) { score, size -> placeFor(score, name, size) }
        return Added(checkNotNull(database.trackDao().get(score.saved.trackId)), score.text?.let(TextTab::skipped).orEmpty())
    }

    /** The library's own for this score if it has one, or else a new one. */
    private suspend fun placeFor(score: OpenSheet, name: String, sizeBytes: Long): Long = database.withTransaction {
        val tracks = database.trackDao()
        val same = database.scoreDao().getAll().filter { it.file == score.saved.file }.mapNotNull { tracks.get(it.trackId) }.filter { it.isScoreOnly }
        val here = same.firstOrNull { !it.isRemoved } ?: same.firstOrNull()
        if (here != null) {
            if (here.isRemoved) tracks.setRemoved(listOf(here.id), null)
            return@withTransaction here.id
        }
        tracks.insert(
            Track(
                uri = SCORE_PREFIX + UUID.randomUUID(),
                source = SOURCE_SCORE,
                mediaStoreId = null,
                // A text tab is only called what it's told.
                title = score.sheet.title.takeIf { score.text == null }?.let(::tidy) ?: name,
                artist = tidy(score.sheet.artist),
                album = null,
                durationMs = score.sheet.lengthMs,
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
    suspend fun changed(trackId: Long, score: OpenSheet) =
        database.trackDao().setScoreLength(trackId, score.sheet.lengthMs, shelf.fileBytes(score.saved.file) ?: 0)

    /**
     * Gives a score without a recording to [song], with everything the user made for it, and takes it out of the library.
     * Returns whether Earshot could line it up with the song. If not, it goes by the score's own tempo until the user does.
     * Cancelling this while it listens changes nothing. After that it's too late, and it finishes as usual.
     */
    suspend fun addRecording(alone: Track, song: Track): Boolean {
        if (database.scoreDao().get(song.id) != null) throw HasScoreException()
        val sheet = (shelf.open(alone) as? OpenSheet)?.sheet ?: throw LostScoreException()
        val marks = withContext(Dispatchers.Default) { find(sheet, song) }.orEmpty()
        withContext(NonCancellable) {
            shelf.change {
                database.withTransaction {
                    val saved = database.scoreDao().get(alone.id) ?: throw LostScoreException()
                    if (database.scoreDao().get(song.id) != null) throw HasScoreException()
                    database.scoreDao().save(saved.copy(trackId = song.id, marks = BarMark.write(marks)))
                    Move(alone, song, ScoreTiming(sheet.bars, emptyList()), ScoreTiming(sheet.bars, marks)).run()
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
            database.playlistDao().run {
                for (entry in getAllEntries()) {
                    if (entry.trackId == from.id && entry.startMs > 0) setStageOptions(entry.id, at(entry.startMs), entry.trimDb, entry.playsOn)
                }
                giveEntries(from.id, to.id)
            }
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
            database.lyricsDao().run {
                val old = if (get(to.id) == null) get(from.id) else null
                val lyrics = old?.read() ?: return@run
                saveAll(listOf(SavedLyrics(to.id, TypedLyrics.write(Lyrics(lyrics.lines.map { it.copy(timeMs = it.timeMs?.let(::at)) })), typed = true)))
            }
            database.chordsDao().run {
                val old = if (get(to.id) == null) get(from.id) else null
                val sheet = old?.sheet?.let(ChordSheet::read) ?: return@run
                val moved = sheet.lines.map { line ->
                    val start = line.timeMs ?: return@map line
                    line.copy(timeMs = at(start), chords = line.chords.map { chord -> chord.copy(afterMs = chord.afterMs?.let { at(start + it) - at(start) }) })
                }
                save(old.copy(trackId = to.id, sheet = ChordSheet(moved).write()))
            }
        }
    }
}
