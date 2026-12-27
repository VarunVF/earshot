package io.github.varunvf.player.score

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.AppDatabase
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.OnsetBuilder
import io.github.varunvf.player.data.Onsets
import io.github.varunvf.player.data.PitchBuilder
import io.github.varunvf.player.data.Pitches
import io.github.varunvf.player.data.Playlist
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.SavedChords
import io.github.varunvf.player.data.SavedLyrics
import io.github.varunvf.player.data.Section
import io.github.varunvf.player.data.SongTuning
import io.github.varunvf.player.data.track
import io.github.varunvf.player.tuner.Tuning
import java.io.File
import java.io.FileNotFoundException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** A bar of C major. */
val CHORD_TAB = listOf("e" to 0, "B" to 1, "G" to 0, "D" to 2, "A" to 3, "E" to null).joinToString("\n") { (string, fret) -> "$string|-${fret ?: "-"}--------------|" }

/** Scores that have no recording: adding them, playing them, and giving them one later. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LoneScoresTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val shelf = ScoreShelf(context, db.scoreDao(), db.tuningDao(), File(context.filesDir, "lone-scores"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sounds = ScoreSounds(shelf, db.trackDao(), scope)
    private var onsets: Onsets? = null
    private var pitches: Pitches? = null
    private var listening: suspend () -> Unit = {}
    private val lone = LoneScores(context, db, shelf, { listening(); onsets }, { pitches })

    @After
    fun close() {
        scope.cancel()
        db.close()
    }

    private fun file(name: String): Uri = File(context.cacheDir, name).let {
        it.writeBytes(checkNotNull(javaClass.getResourceAsStream("/scores/$name")).use { from -> from.readBytes() })
        Uri.fromFile(it)
    }

    private fun seconds(wav: File) = (wav.length() - 44) / 2 / 44_100.0

    private fun play(address: String) = sounds.resolveDataSpec(DataSpec(Uri.parse(address))).uri

    @Test
    fun `adds each kind of score without a song`() = runBlocking {
        val guitarPro = lone.add(file("Harbour Steps.gp")).track
        val musicXml = lone.add(file("Paper Boats.musicxml")).track
        val text = lone.add(file("Harbour Steps.txt")).track
        val pasted = lone.add(CHORD_TAB, " ").track
        assertEquals(listOf("Harbour Steps", "Paper Boats", "Harbour Steps", "Untitled tab"), listOf(guitarPro, musicXml, text, pasted).map { it.title })
        assertTrue(listOf(guitarPro, musicXml, text, pasted).all { it.isScoreOnly && !it.isMissing && it.durationMs > 0 })
        val files = db.scoreDao().getAll().associate { it.trackId to it.file }
        assertEquals(
            listOf(ScoreKind.GuitarPro, ScoreKind.MusicXml, ScoreKind.Text, ScoreKind.Text),
            listOf(guitarPro, musicXml, text, pasted).map { shelf.kindOf(files.getValue(it.id)) },
        )
        assertEquals(listOf(3, 2, 1), listOf(guitarPro, musicXml, text).map { shelf.countParts(files.getValue(it.id)) })

        // The same file again is the same score, and comes back if it was removed.
        db.trackDao().setRemoved(listOf(guitarPro.id), 5)
        assertEquals(guitarPro, lone.add(file("Harbour Steps.gp")).track)
        assertEquals(4, db.trackDao().getLibrary().size)
        // Clearing up leaves their files be.
        shelf.deleteUnused()
        assertTrue(shelf.open(guitarPro) is OpenSheet)
    }

    @Test
    fun `turns down what it can't play`() {
        FakePdf.use()
        val damaged = File(context.cacheDir, "a.pdf").apply { writeText("%PDF-1.4") }
        assertThrows(Exception::class.java) { runBlocking { lone.add(Uri.fromFile(damaged)) } }
        assertThrows(Exception::class.java) { runBlocking { lone.add("only words", "") } }
        assertEquals(0, runBlocking { db.trackDao().getAll().size })
    }

    @Test
    fun `a PDF or pictures have a metronome instead of notes`() = runBlocking {
        FakePdf.use()
        val pdf = lone.add(Uri.fromFile(FakePdf.file(context, "Rooftop Study", 3)))
        assertEquals("Rooftop Study" to true, pdf.track.title to pdf.hasClicks)
        val lines = List(4) { FakePictures.file(context, "line $it", 1000, 250) }
        val pictures = lone.add(lines, " Lines ").track
        assertEquals("Lines", pictures.title)
        assertEquals(pictures, lone.add(lines, "Again").track)
        val clicks = Clicks.read(db.scoreDao().get(pictures.id)?.clicks)!!
        assertEquals(clicks.lengthMs, pictures.durationMs)
        val wav = sounds.of(pictures)
        assertEquals(clicks.lengthMs / 1000.0, seconds(wav) * 2, 0.01) // At half the rate.

        db.noteDao().save(Note(trackId = pictures.id, positionMs = clicks.turns.turns[2].songMs, text = "Slide", createdAt = 1))
        db.practiceDao().saveSection(Section(trackId = pictures.id, name = "Riff", startMs = 0, endMs = clicks.turns.turns[1].songMs))
        db.practiceDao().save(Practice(pictures.id, loopStartMs = 0, loopEndMs = clicks.turns.turns[1].songMs))
        val slower = clicks.copy(bpm = 50)
        lone.changeClicks(pictures.id, clicks, slower)
        assertEquals(slower.turns.turns[2].songMs, db.noteDao().getAll().single().positionMs)
        assertEquals(slower.turns.turns[1].songMs, db.practiceDao().getAllSections().single().endMs)
        assertEquals(slower.turns.turns[1].songMs to 50, db.practiceDao().get(pictures.id)?.run { loopEndMs to bpm })
        assertEquals(slower.lengthMs, db.trackDao().get(pictures.id)?.durationMs)
        assertNotEquals(wav, sounds.of(pictures))

        // The third picture is first, and there's a new one after it.
        val changed = shelf.changePictures(pictures, listOf(2), listOf(lines[0]))!!
        assertEquals(listOf(4, 4), Clicks.read(changed.saved.clicks)?.bars)
        assertEquals(50, Clicks.read(changed.saved.clicks)?.bpm)
        changed.pages!!.close()
    }

    @Test
    fun `pages still turn as they did once they have a song`() = runBlocking {
        val pictures = lone.add(List(3) { FakePictures.file(context, "line $it", 1000, 250) }, "Lines").track
        val turns = Clicks.read(db.scoreDao().get(pictures.id)?.clicks)!!.turns
        db.trackDao().insert(track(50, "Lines"))
        assertFalse(lone.addRecording(pictures, db.trackDao().get(50)!!))
        val saved = db.scoreDao().get(50)!!
        assertEquals(turns to null, PageTurns.read(saved.marks) to saved.clicks)
        assertTrue(db.trackDao().get(pictures.id)!!.isRemoved)
    }

    @Test
    fun `pictures that came without their metronome get a guess, and can still have a song`() = runBlocking {
        val pictures = lone.add(List(3) { FakePictures.file(context, "line $it", 1000, 250) }, "Lines").track
        val saved = db.scoreDao().get(pictures.id)!!
        db.scoreDao().save(saved.copy(clicks = null))
        assertTrue(sounds.of(pictures).exists())
        assertEquals(saved.clicks, db.scoreDao().get(pictures.id)?.clicks)
        assertEquals(setOf(pictures.id), shelf.guessed)

        db.scoreDao().save(saved.copy(clicks = null))
        db.trackDao().insert(track(50, "Lines"))
        assertFalse(lone.addRecording(pictures, db.trackDao().get(50)!!))
        assertEquals(saved.file to "", db.scoreDao().get(50)?.run { file to marks })
    }

    @Test
    fun `each metronome has a sound of its own, and one that's too long has none`() = runBlocking {
        val pictures = lone.add(List(2) { FakePictures.file(context, "line $it", 1000, 250) }, "Lines").track
        val names = listOf(Clicks(100, 4, listOf(4, 4)), Clicks(100, 3, listOf(5, 4)), Clicks(100, 4, listOf(5, 4))).map {
            shelf.saveClicks(pictures.id, it)
            shelf.wholeName(pictures.id)
        }
        assertEquals(3, names.distinct().size)
        shelf.saveClicks(pictures.id, Clicks(30, 12, List(100) { 99 }))
        assertThrows(java.io.IOException::class.java) { play(pictures.uri) }
        Unit
    }

    @Test
    fun `makes room when the kept sounds are big`() = runBlocking {
        val pictures = lone.add(listOf(FakePictures.file(context, "line", 1000, 250)), "Line").track
        val (latest, older) = listOf(300 to 2_000L, 250 to 1_000L).map { (megabytes, at) ->
            File(context.cacheDir, "parts/$megabytes-all-a.wav").also { file ->
                file.parentFile!!.mkdirs()
                java.io.RandomAccessFile(file, "rw").use { it.setLength(megabytes * 1_000_000L) } // Takes no room.
                file.setLastModified(at)
            }
        }
        sounds.of(pictures)
        assertEquals(true to false, latest.exists() to older.exists())
        latest.delete()
        Unit
    }

    @Test
    fun `an angle bracket doesn't make a text tab MusicXML`() = runBlocking {
        val track = lone.add("<Verse>\n$CHORD_TAB", "Verse").track
        assertEquals(ScoreKind.Text, shelf.kindOf(db.scoreDao().get(track.id)!!.file))
        fun kind(text: String) = ScoreKind.of(text.toByteArray().inputStream())
        for (xml in listOf("\uFEFF<?xml version=\"1.0\"?>", "\n<!DOCTYPE score-partwise>", "<score-timewise>")) assertEquals(xml, ScoreKind.MusicXml, kind(xml))
    }

    @Test
    fun `plays a score from its address, made once`() = runBlocking {
        val track = lone.add(file("Harbour Steps.gp")).track
        // Several can ask at once, such as the player and the drawing of its shape.
        val files = List(3) { async(Dispatchers.IO) { sounds.of(track) } }.awaitAll()
        assertEquals(1, files.distinct().size)
        assertTrue("${seconds(files[0])} s", seconds(files[0]) in track.durationMs / 1000.0..track.durationMs / 1000.0 + 8)
        val made = files[0].lastModified()
        assertEquals(Uri.fromFile(files[0]), play(track.uri))
        assertEquals(Uri.fromFile(files[0]), play("${sounds.address(track)}"))
        assertTrue(files[0].lastModified() >= made)
        assertNull(sounds.progress(track.id).first())
        // Hearing one instrument keeps it.
        val sheet = (shelf.open(track) as OpenSheet).sheet
        shelf.sound(track.id, sheet, setOf(0), ScoreTiming(sheet.bars, emptyList())) {}
        assertTrue(files[0].exists())

        assertEquals("content://media/1", play("content://media/1").toString())
        assertThrows(FileNotFoundException::class.java) { play("score:gone") }
        Unit
    }

    @Test
    fun `a new tuning makes a new sound of a text tab`() = runBlocking {
        val track = lone.add(file("Harbour Steps.txt")).track
        val before = sounds.address(track)
        val first = sounds.of(track)
        db.tuningDao().save(SongTuning(track.id, Tuning.read("38 45 50 55 59 64").toString()))
        shelf.savePrefersSongTuning(track.id, true)
        assertNotEquals(before, sounds.address(track))
        val second = sounds.of(track)
        assertNotEquals(first, second)
        assertFalse("the old one is cleared away", first.exists())
    }

    @Test
    fun `lets the player stop waiting`() {
        val track = runBlocking { lone.add(file("Harbour Steps.gp")).track }
        var thrown: Throwable? = null
        val loader = thread { thrown = runCatching { play(track.uri) }.exceptionOrNull() }
        Thread.sleep(50)
        loader.interrupt()
        loader.join(5_000)
        assertFalse(loader.isAlive)
        assertTrue("$thrown", thrown is InterruptedIOException)
        // It asks again after a seek.
        assertEquals("file", play(track.uri).scheme)
    }

    /** What the user made for a score, with a loop of bars 5 to 8. */
    private suspend fun makeThingsFor(id: Long, sheet: Sheet) {
        val timing = ScoreTiming(sheet.bars, emptyList())
        val loop = timing.songRange(4..7)
        db.trackDao().setFavourite(id, true)
        db.practiceDao().save(Practice(id, speed = 60, bpm = 90, bpmChosen = true).withParts(listOf(loop)))
        db.practiceDao().saveSection(Section(trackId = id, name = "Verse", startMs = loop.first, endMs = loop.last))
        db.noteDao().save(Note(trackId = id, positionMs = loop.first, text = "Slide", createdAt = 1))
        db.noteDao().save(Note(trackId = id, positionMs = null, text = "Capo", createdAt = 1))
        db.tuningDao().save(SongTuning(id, capo = 2))
        db.lyricsDao().saveAll(listOf(SavedLyrics(id, "[00:10.000]One", typed = true)))
        db.chordsDao().save(SavedChords(id, "[]"))
        db.playlistDao().create(Playlist(name = "Set", createdAt = 1), listOf(id))
        db.playlistDao().run { setStageOptions(getAllEntries().single().id, startMs = 4_000, trimDb = -3, playsOn = false) }
        db.playlistDao().create(Playlist(name = "Both", createdAt = 1), listOf(id, 100))
    }

    @Test
    fun `gives a score its recording, lined up, with everything made for it`() = runBlocking {
        val score = lone.add(file("Harbour Steps.gp")).track
        val sheet = (shelf.open(score) as OpenSheet).sheet
        val song = track(100, "Harbour Steps (live)", durationMs = score.durationMs + 6_000).also { db.trackDao().insert(it) }
        makeThingsFor(score.id, sheet)

        // The recording starts three seconds in.
        val played = ScoreTiming(sheet.bars, listOf(BarMark(0, 3000.0)))
        val wav = File(context.cacheDir, "take.wav")
        sheet.play(context, sheet.parts.indices.toSet(), played, wav)
        val sound = ByteBuffer.wrap(wav.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val frames = (sound.capacity() - 44) / 2
        fun us(frame: Int) = frame * 1_000_000L / Sheet.SAMPLE_RATE
        val strikes = OnsetBuilder(us(frames))
        val notes = PitchBuilder(us(frames))
        for (i in 0 until frames) {
            val level = sound.getShort(44 + i * 2) / 32768f
            strikes.add(us(i), level, Sheet.SAMPLE_RATE)
            notes.add(us(i), level, Sheet.SAMPLE_RATE)
        }
        onsets = strikes.build()
        pitches = notes.build()

        assertTrue(lone.addRecording(checkNotNull(db.trackDao().get(score.id)), song))
        val timing = ScoreTiming(sheet.bars, BarMark.read(checkNotNull(db.scoreDao().get(100)).marks))
        assertEquals(3000.0, timing.songMs(0.0), 80.0)
        val practice = checkNotNull(db.practiceDao().get(100))
        assertEquals(timing.songRange(4..7), practice.loopStartMs!!..practice.loopEndMs!!)
        assertEquals(Triple(60, Practice.USUAL_BPM, false), Triple(practice.speed, practice.bpm, practice.bpmChosen))
        val section = db.practiceDao().observeSections(100).first().single()
        assertEquals("Verse" to practice.loopStartMs, section.name to section.startMs)
        val written = db.noteDao().observe(100).first()
        assertEquals(listOf("Capo", "Slide"), written.map { it.text })
        assertEquals(practice.loopStartMs!!.toDouble(), written[1].positionMs!!.toDouble(), 2.0)
        assertEquals(timing.songMs(10_000.0), db.lyricsDao().get(100)!!.read()!!.lines.single().timeMs!!.toDouble(), 2.0)
        assertEquals(2, db.tuningDao().get(100)?.capo)
        assertTrue(db.chordsDao().get(100) != null && db.trackDao().get(100)!!.favourite)
        val stage = db.playlistDao().getAllEntries().first { it.trackId == 100L }
        assertEquals(timing.songMs(4_000.0), stage.startMs.toDouble(), 2.0)
        assertEquals(-3 to false, stage.trimDb to stage.playsOn)
        for (playlist in db.playlistDao().getAll()) assertEquals(listOf(100L), db.playlistDao().trackIds(playlist.id))
    }

    @Test
    fun `keeps the score's own time if it can't be lined up, and never replaces a song's score`() = runBlocking {
        val score = lone.add(file("Harbour Steps.gp")).track
        val sheet = (shelf.open(score) as OpenSheet).sheet
        val song = track(100, durationMs = 200_000).also { db.trackDao().insert(it) }
        makeThingsFor(score.id, sheet)
        assertFalse(lone.addRecording(score, song))
        val before = checkNotNull(db.practiceDao().get(score.id))
        val after = checkNotNull(db.practiceDao().get(100))
        assertEquals(before.loopStartMs to before.loopEndMs, after.loopStartMs to after.loopEndMs)
        val other = lone.add(file("Paper Boats.musicxml")).track
        assertThrows(HasScoreException::class.java) { runBlocking { lone.addRecording(other, song) } }
        assertTrue("it's out of the library", db.trackDao().get(score.id)!!.isRemoved)
        assertFalse(db.trackDao().get(other.id)!!.isRemoved)
    }

    @Test
    fun `stopping while it listens changes nothing`() = runBlocking {
        val score = lone.add(file("Harbour Steps.gp")).track
        val song = track(100, durationMs = 200_000).also { db.trackDao().insert(it) }
        val heard = CompletableDeferred<Unit>()
        listening = { heard.complete(Unit); awaitCancellation() }
        val adding = launch(Dispatchers.Default) { lone.addRecording(score, song) }
        heard.await()
        adding.cancelAndJoin()
        assertNull(db.scoreDao().get(100))
        assertFalse(db.trackDao().get(score.id)!!.isRemoved)
    }

    @Test
    fun `says when the score's own file is missing`() = runBlocking {
        val score = lone.add(CHORD_TAB, "C chord").track
        val song = track(100).also { db.trackDao().insert(it) }
        assertTrue(File(context.filesDir, "lone-scores/${db.scoreDao().get(score.id)!!.file}").delete())
        assertThrows(LostScoreException::class.java) { runBlocking { lone.addRecording(score, song) } }
        assertNull(db.scoreDao().get(100))
    }

    /** Gives a score that was practised as [mine] to a song that was practised as [songs], and returns how the song is then. */
    private suspend fun practiceAfter(mine: Practice, songs: Practice?): Practice {
        val score = lone.add(file("Harbour Steps.gp")).track
        db.trackDao().insert(track(100, durationMs = 200_000))
        db.practiceDao().save(mine.copy(trackId = score.id))
        songs?.let { db.practiceDao().save(it.copy(trackId = 100)) }
        lone.addRecording(score, db.trackDao().get(100)!!)
        return db.practiceDao().get(100)!!
    }

    @Test
    fun `a song that was practised still gets the score's loop and speed`() = runBlocking {
        val after = practiceAfter(Practice(0, speed = 60, loopStartMs = 2_000, loopEndMs = 4_000), Practice(0, bpm = 90, bpmChosen = true, countInBeats = 4))
        assertEquals(Practice(100, speed = 60, loopStartMs = 2_000, loopEndMs = 4_000, bpm = 90, bpmChosen = true, countInBeats = 4), after)
    }

    @Test
    fun `a song keeps the loop and speed that it has`() = runBlocking {
        val own = Practice(100, speed = 80, loopStartMs = 5_000)
        assertEquals(own, practiceAfter(Practice(0, speed = 60, loopStartMs = 2_000, loopEndMs = 4_000), own))
    }

    @Test
    fun `a loop that goes on to the end moves too`() = runBlocking {
        val after = practiceAfter(Practice(0, loopStartMs = 2_000), null)
        assertEquals(2_000L to null, after.loopStartMs to after.loopEndMs)
    }
}
