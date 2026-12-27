package io.github.varunvf.player.data

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.util.Size
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.playback.EqualiserCurve
import io.github.varunvf.player.playback.EqualiserSettings
import io.github.varunvf.player.playback.Pedal
import io.github.varunvf.player.playback.PedalAction
import io.github.varunvf.player.score.BarMark
import io.github.varunvf.player.score.CHORD_TAB
import io.github.varunvf.player.score.Clicks
import io.github.varunvf.player.score.FakePdf
import io.github.varunvf.player.score.FakePictures
import io.github.varunvf.player.score.LoneScores
import io.github.varunvf.player.score.Notation
import io.github.varunvf.player.score.OpenPages
import io.github.varunvf.player.score.OpenSheet
import io.github.varunvf.player.score.PageTurn
import io.github.varunvf.player.score.PageTurns
import io.github.varunvf.player.score.ScoreShelf
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackupTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val settings = SettingsStore(context)
    private val oldPhone = database()
    private val newPhone = database()
    private val oldCovers = CustomCovers(context, oldPhone.trackDao(), File(context.filesDir, "old-covers"))
    private val newCovers = CustomCovers(context, newPhone.trackDao(), File(context.filesDir, "new-covers"))
    private val oldScores = ScoreShelf(context, oldPhone.scoreDao(), oldPhone.tuningDao(), File(context.filesDir, "old-scores"))
    private val newScores = ScoreShelf(context, newPhone.scoreDao(), newPhone.tuningDao(), File(context.filesDir, "new-scores"))
    private val file = File(context.cacheDir, "earshot.backup")
    private val uri = Uri.fromFile(file)

    private fun database() = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()

    @After
    fun close() {
        oldPhone.close()
        newPhone.close()
    }

    private fun fillOldPhone() = runBlocking {
        oldPhone.trackDao().insertAll(
            listOf(
                track(11, "Tide", "Kavi", genre = "Indie", favourite = true, playCount = 7, lastPlayedAt = 500),
                track(12, "Lune", "Mira", year = 2020, trackNumber = 2),
            ),
        )
        oldPhone.folderDao().upsertAll(listOf(FolderChoice("Music", true), FolderChoice("Recordings", false)))
        oldPhone.playlistDao().create(Playlist(name = "Evening", createdAt = 1), listOf(12, 11, 12))
        oldPhone.noteDao().save(Note(trackId = 11, positionMs = 61_000, text = "Bridge", createdAt = 2))
        oldPhone.noteDao().save(Note(trackId = 12, positionMs = null, text = "Capo 2", createdAt = 3))
        oldPhone.lyricsDao().saveAll(listOf(SavedLyrics(12, "la la"), SavedLyrics(11, "[00:01.250]One\nTwo", typed = true)))
        SmartPlaylistRepository(oldPhone).save(0, "Loved", SmartRules(listOf(SmartRule(SmartField.Favourite, SmartOp.Yes))))
        oldPhone.practiceDao().saveSection(Section(trackId = 11, name = "Bridge", startMs = 60_000, endMs = 80_000))
        oldPhone.practiceDao().save(Practice(11, speed = 70, loopStartMs = 10_000, loopEndMs = 80_000, trainer = true, cents = -8, gapMs = 2000, parts = "10000-20000,60000-80000", bpmChosen = true, repeatsDone = 3, beatAtMs = 12_340))
        oldPhone.tuningDao().save(SongTuning(11, "38 45 50 55 59 64", capo = 2))
        oldPhone.tuningDao().save(SongTuning(12, capo = 3))
        oldPhone.chordsDao().save(SavedChords(11, "[]", "G 3-2-0-0-3-3", hidesShapes = true))
        oldPhone.playlistDao().observeTracks(1).first().let {
            oldPhone.playlistDao().setStageOptions(it[1].entryId, 5_000, -3, false)
        }
        oldPhone.listenDao().save(11, 400, 90_000, true)
        settings.setPedalAction(Pedal.Back, PedalAction.ScrollUp)
        settings.setEqualiser(EqualiserSettings(true, EqualiserCurve(listOf(3f, 0f, -2f, 0f, 1f))))
        settings.setSkipShortClips(false)
        settings.setResumeFromMinutes(30)
        BackupRepository(context, oldPhone, settings, oldCovers, oldScores).backUp(uri)
        settings.setPedalAction(Pedal.Back, PedalAction.Nothing)
        settings.setEqualiser(EqualiserSettings(false, EqualiserCurve.Flat))
        settings.setSkipShortClips(true)
        settings.setResumeFromMinutes(0)
    }

    private suspend fun playlist(db: AppDatabase, name: String): List<String> {
        val id = db.playlistDao().getAll().single { it.name == name }.id
        return db.playlistDao().observeTracks(id).first().map { it.track.title }
    }

    @Test
    fun restoresOnANewPhoneAndFindsTheFilesOnTheNextScan() = runBlocking {
        fillOldPhone()
        val result = BackupRepository(context, newPhone, settings, newCovers, newScores).restore(uri)
        assertEquals(RestoreResult(songs = 2, missing = 2, playlists = 1, notes = 2), result)
        assertEquals(listOf("Lune", "Tide", "Lune"), playlist(newPhone, "Evening"))
        assertTrue(newPhone.trackDao().getAll().all { it.isMissing })
        assertFalse(settings.skipShortClips.first())
        assertEquals("Indie", newPhone.trackDao().getAll().single { it.title == "Tide" }.genre)

        // The same files, in another folder and with other addresses.
        val phone = listOf(
            found(71, "Tide", folder = "Songs").copy(durationMs = 211_000, sizeBytes = 1_000_011),
            found(72, "Lune", folder = "Songs").copy(durationMs = 212_000, sizeBytes = 1_000_012),
        )
        val review = LibraryRepository(context, newPhone) { phone }.checkForChanges(skipShortClips = true)
        assertTrue(review.newFiles.isEmpty() && review.missing.isEmpty())
        val tide = newPhone.trackDao().getAll().single { it.title == "Tide" }
        assertEquals("content://media/71", tide.uri)
        assertEquals(Triple(true, 7, 500L), Triple(tide.favourite, tide.playCount, tide.lastPlayedAt))
        assertEquals(Practice(tide.id, speed = 70, loopStartMs = 10_000, loopEndMs = 80_000, trainer = true, cents = -8, gapMs = 2000, parts = "10000-20000,60000-80000", bpmChosen = true, repeatsDone = 3, beatAtMs = 12_340), newPhone.practiceDao().get(tide.id))
        assertEquals(setOf("Drop D, capo 2", "Capo 3"), newPhone.tuningDao().getAll().map { it.toString() }.toSet())
        assertEquals("Drop D, capo 2", newPhone.tuningDao().observe(tide.id).first().toString())
        assertEquals(PedalAction.ScrollUp, settings.pedalAction(Pedal.Back).first())
        assertEquals(EqualiserSettings(true, EqualiserCurve(listOf(3f, 0f, -2f, 0f, 1f))), settings.equaliser.first())
        assertEquals(listOf(Listen(tide.id, 400, 90_000, true)), newPhone.listenDao().getAll())
        val evening = newPhone.playlistDao().getAll().single().id
        val options = newPhone.playlistDao().observeTracks(evening).first().map { Triple(it.stageStartMs, it.stageTrimDb, it.stagePlaysOn) }
        assertEquals(listOf(Triple(0L, 0, null), Triple(5_000L, -3, false), Triple(0L, 0, null)), options)
        assertEquals(30, settings.resumeFromMinutes.first())
        assertEquals(listOf("Bridge"), newPhone.noteDao().observe(tide.id).first().map { it.text })
        assertEquals(listOf(SavedChords(tide.id, "[]", "G 3-2-0-0-3-3", hidesShapes = true)), newPhone.chordsDao().getAll())
        assertEquals(SavedLyrics(tide.id, "[00:01.250]One\nTwo", typed = true), newPhone.lyricsDao().get(tide.id))
        assertEquals(listOf(false, true), newPhone.lyricsDao().getAll().map { it.typed }.sorted())
    }

    @Test
    fun `scores without a recording come back whole, and only once`() = runBlocking {
        val file = File(context.cacheDir, "Harbour Steps.gp").also { file -> file.writeBytes(checkNotNull(javaClass.getResourceAsStream("/scores/Harbour Steps.gp")).use { it.readBytes() }) }
        val score = LoneScores(context, oldPhone, oldScores, { null }, { null }).add(Uri.fromFile(file)).track
        SongEditor(oldPhone).save(score.id, score.details.copy(title = "Steps"))
        oldPhone.noteDao().save(Note(trackId = score.id, positionMs = 1000, text = "Slowly", createdAt = 1))
        BackupRepository(context, oldPhone, settings, oldCovers, oldScores).backUp(uri)

        val backup = BackupRepository(context, newPhone, settings, newCovers, newScores)
        assertEquals(RestoreResult(songs = 1, missing = 0, playlists = 0, notes = 1), backup.restore(uri))
        val restored = newPhone.trackDao().getLibrary().single()
        assertEquals(Triple("Steps", score.uri, true), Triple(restored.title, restored.uri, restored.isScoreOnly))
        assertTrue(newScores.open(restored) is OpenSheet)
        backup.restore(uri)
        assertEquals(1, newPhone.trackDao().getAll().size)
    }

    /** Android's own backup leaves the files out, and the next one of Earshot's own is made without them. */
    @Test
    fun `a score without a recording is still a score when its file is missing`() = runBlocking {
        val score = LoneScores(context, oldPhone, oldScores, { null }, { null }).add(CHORD_TAB, "C chord").track
        val name = oldPhone.scoreDao().get(score.id)!!.file
        assertTrue(File(context.filesDir, "old-scores/$name").delete())
        BackupRepository(context, oldPhone, settings, oldCovers, oldScores).backUp(uri)
        BackupRepository(context, newPhone, settings, newCovers, newScores).restore(uri)
        val restored = newPhone.trackDao().getLibrary().single()
        assertEquals(name, newPhone.scoreDao().get(restored.id)?.file)
        // Adding it again brings it back.
        assertEquals(restored.id, LoneScores(context, newPhone, newScores, { null }, { null }).add(CHORD_TAB, "").track.id)
        assertTrue(newScores.open(restored) is OpenSheet)
    }

    @Test
    fun `pictures without a song keep their metronome`() = runBlocking {
        val lone = LoneScores(context, oldPhone, oldScores, { null }, { null })
        val score = lone.add(List(2) { FakePictures.file(context, "line $it", 1000, 250) }, "Lines").track
        val before = Clicks.read(oldPhone.scoreDao().get(score.id)?.clicks)!!
        lone.changeClicks(score.id, before, Clicks(84, 3, listOf(2, 5)))
        BackupRepository(context, oldPhone, settings, oldCovers, oldScores).backUp(uri)
        BackupRepository(context, newPhone, settings, newCovers, newScores).restore(uri)
        val restored = newPhone.trackDao().getAll().single()
        assertEquals("84 3 2,5", newPhone.scoreDao().get(restored.id)?.clicks)
        assertEquals(2, (newScores.open(restored) as OpenPages).pages!!.use { it.sizes.size })
    }

    @Test
    fun `an older backup goes to the beats of the metronome as it is now`() = runBlocking {
        val lone = LoneScores(context, oldPhone, oldScores, { null }, { null })
        val score = lone.add(List(2) { FakePictures.file(context, "line $it", 1000, 250) }, "Lines").track
        val before = Clicks.read(oldPhone.scoreDao().get(score.id)?.clicks)!!
        val page = before.turns.turns[1].songMs
        oldPhone.noteDao().save(Note(trackId = score.id, positionMs = page + 1_230, text = "Slide", createdAt = 1))
        oldPhone.practiceDao().saveSection(Section(trackId = score.id, name = "Riff", startMs = page, endMs = before.lengthMs))
        oldPhone.playlistDao().create(Playlist(name = "Set", createdAt = 1), listOf(score.id))
        oldPhone.playlistDao().run { setStageOptions(getAllEntries().single().id, startMs = page, trimDb = 0, playsOn = null) }
        val backup = BackupRepository(context, oldPhone, settings, oldCovers, oldScores)
        backup.backUp(uri)
        // Twice, so that times have been rounded more than once.
        val between = before.copy(bpm = 170)
        val now = before.copy(bpm = 47)
        lone.changeClicks(score.id, before, between)
        lone.changeClicks(score.id, between, now)
        val notes = oldPhone.noteDao().getAll()
        val sections = oldPhone.practiceDao().getAllSections()
        oldPhone.practiceDao().save(Practice(score.id))
        backup.restore(uri)
        assertEquals(notes, oldPhone.noteDao().getAll())
        assertEquals(sections, oldPhone.practiceDao().getAllSections())

        // What had been deleted here comes back on the right beat too.
        for (note in notes) oldPhone.noteDao().delete(note.id)
        oldPhone.playlistDao().run { for (playlist in getAll()) delete(playlist.id) }
        backup.restore(uri)
        assertTrue(oldPhone.noteDao().getAll().single().positionMs!! - notes.single().positionMs!! in -10L..10L)
        assertEquals(now.turns.turns[1].songMs, oldPhone.playlistDao().getAllEntries().single().startMs)
    }

    @Test
    fun `a metronome that an older Earshot didn't restore comes with the next restore`() = runBlocking {
        val lone = LoneScores(context, oldPhone, oldScores, { null }, { null })
        val score = lone.add(List(2) { FakePictures.file(context, "line $it", 1000, 250) }, "Lines").track
        oldScores.saveClicks(score.id, Clicks(84, 3, listOf(2, 5)))
        val backup = BackupRepository(context, oldPhone, settings, oldCovers, oldScores)
        backup.backUp(uri)
        oldPhone.scoreDao().save(oldPhone.scoreDao().get(score.id)!!.copy(clicks = null))
        backup.restore(uri)
        assertEquals("84 3 2,5", oldPhone.scoreDao().get(score.id)?.clicks)
    }

    @Test
    fun `a score that was added on both phones is only there once`() = runBlocking {
        val old = LoneScores(context, oldPhone, oldScores, { null }, { null }).add(CHORD_TAB, "C chord").track
        oldPhone.noteDao().save(Note(trackId = old.id, positionMs = null, text = "Slowly", createdAt = 1))
        BackupRepository(context, oldPhone, settings, oldCovers, oldScores).backUp(uri)
        val adding = LoneScores(context, newPhone, newScores, { null }, { null })
        adding.add(CHORD_TAB.replace('3', '5'), "Another")
        val here = adding.add(CHORD_TAB, "Mine").track
        BackupRepository(context, newPhone, settings, newCovers, newScores).restore(uri)
        assertEquals(listOf("Another", "Mine"), newPhone.trackDao().getAll().map { it.title }.sorted())
        assertEquals(here.id, newPhone.noteDao().getAll().single().trackId)
    }

    @Test
    fun removedSongsStayRemovedOnANewPhoneAndComeBackFromAnOlderBackup() = runBlocking {
        fillOldPhone()
        val backup = BackupRepository(context, oldPhone, settings, oldCovers, oldScores)
        oldPhone.trackDao().setRemoved(listOf(11), 9)
        backup.restore(uri)
        assertEquals(listOf("Lune", "Tide"), oldPhone.trackDao().observeAll().first().map { it.title })

        oldPhone.trackDao().setRemoved(listOf(11), 9)
        backup.backUp(uri)
        BackupRepository(context, newPhone, settings, newCovers, newScores).restore(uri)
        assertEquals(listOf("Lune", "Lune"), playlist(newPhone, "Evening"))
        val tide = newPhone.trackDao().observeRemoved().first().single()
        assertEquals("Tide" to 9L, tide.title to tide.removedAt)
        newPhone.trackDao().setRemoved(listOf(tide.id), null)
        assertEquals(listOf("Lune", "Tide", "Lune"), playlist(newPhone, "Evening"))
    }

    @Test
    fun songsThatLeftWithTheirFolderStillComeBackWithItOnANewPhone() = runBlocking {
        fillOldPhone()
        oldPhone.trackDao().setRemoved(listOf(11), 9, comesBack = true)
        BackupRepository(context, oldPhone, settings, oldCovers, oldScores).backUp(uri)
        BackupRepository(context, newPhone, settings, newCovers, newScores).restore(uri)
        assertTrue(newPhone.trackDao().getAll().single { it.title == "Tide" }.comesBack)
        assertTrue(newPhone.trackDao().observeRemoved().first().isEmpty())
    }

    @Test
    fun addsToWhatIsAlreadyThereWithoutDoublingIt() = runBlocking {
        fillOldPhone()
        newPhone.trackDao().insertAll(listOf(track(1, "Tide", playCount = 9, sizeBytes = 5), track(2, "Other")))
        newPhone.playlistDao().create(Playlist(name = "Evening", createdAt = 1), listOf(2))
        newPhone.folderDao().upsertAll(listOf(FolderChoice("Music", false)))
        val backup = BackupRepository(context, newPhone, settings, newCovers, newScores)

        assertEquals(1, backup.restore(uri).missing)
        assertEquals(listOf("Other"), playlist(newPhone, "Evening"))
        assertEquals(listOf("Lune", "Tide", "Lune"), playlist(newPhone, "Evening (2)"))
        val tide = newPhone.trackDao().getAll().single { it.title == "Tide" }
        assertEquals(1L, tide.id)
        assertEquals(true to 9, tide.favourite to tide.playCount)
        assertFalse(newPhone.folderDao().getAll().single { it.path == "Music" }.included)

        assertEquals(RestoreResult(songs = 2, missing = 1, playlists = 0, notes = 0), backup.restore(uri))
        assertEquals(3, newPhone.trackDao().getAll().size)
        assertEquals(2, newPhone.playlistDao().getAll().size)
        assertEquals(1, newPhone.smartPlaylistDao().getAll().size)
        assertEquals(1, newPhone.practiceDao().getAllSections().size)
        assertEquals(1, newPhone.listenDao().getAll().size)
    }

    @Test
    fun keepsStageNotesFromOlderBackupsOnTheSongs() = runBlocking {
        fillOldPhone()
        val json = JSONObject(GZIPInputStream(file.inputStream()).use { String(it.readBytes()) })
        // Lune already has the note "Capo 2", and is in the playlist twice.
        json.getJSONArray("playlists").getJSONObject(0).put("stageNotes", JSONArray(listOf("Capo 2", "Softly", "Last one")))
        GZIPOutputStream(file.outputStream()).use { it.write(json.toString().toByteArray()) }

        val backup = BackupRepository(context, newPhone, settings, newCovers, newScores)
        assertEquals(4, backup.restore(uri).notes)
        assertEquals(0, backup.restore(uri).notes)
        val titles = newPhone.trackDao().getAll().associate { it.id to it.title }
        assertEquals(
            setOf(Triple("Tide", 61_000L, "Bridge"), Triple("Lune", null, "Capo 2"), Triple("Tide", null, "Softly"), Triple("Lune", null, "Last one")),
            newPhone.noteDao().getAll().map { Triple(titles[it.trackId], it.positionMs, it.text) }.toSet(),
        )
    }

    @Test
    fun bringsBackCoversUnlessTheSongHasAnother() = runBlocking {
        fillOldPhone()
        val blue = Uri.fromFile(picture(context, Color.BLUE))
        for (id in 11L..12L) oldCovers.set(id, blue)
        BackupRepository(context, oldPhone, settings, oldCovers, oldScores).backUp(uri)
        newPhone.trackDao().insertAll(listOf(track(12, "Lune", "Mira")))
        val own = newCovers.set(12, Uri.fromFile(picture(context, Color.RED)))!!.cover

        BackupRepository(context, newPhone, settings, newCovers, newScores).restore(uri)
        val songs = newPhone.trackDao().getAll().associateBy { it.title }
        assertEquals(own, songs.getValue("Lune").cover)
        val restored = songs.getValue("Tide").cover!!
        assertArrayEquals(oldCovers.bytes(restored), newCovers.bytes(restored))

        // Cut short among the covers, nothing at all is restored.
        file.writeBytes(file.readBytes().let { it.copyOf(it.size - 40) })
        newPhone.trackDao().deleteIds(listOf(songs.getValue("Tide").id))
        assertThrows(NotABackupException::class.java) {
            runBlocking { BackupRepository(context, newPhone, settings, newCovers, newScores).restore(uri) }
        }
        assertEquals(listOf("Lune"), newPhone.trackDao().getAll().map { it.title })
        assertNull(newCovers.bytes(restored))
    }

    @Test
    fun turnsDownOtherFiles() {
        val backup = BackupRepository(context, newPhone, settings, newCovers, newScores)
        fun restore(bytes: ByteArray) {
            file.writeBytes(bytes)
            assertThrows(NotABackupException::class.java) { runBlocking { backup.restore(uri) } }
        }
        fun packed(text: String) = java.io.ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(text.toByteArray()) }
        }.toByteArray()

        restore("#EXTM3U".toByteArray())
        restore(ByteArray(0))
        restore(packed("not json"))
        restore(packed("""{"app":"other"}"""))
        restore(packed("""{"app":"earshot","format":99}"""))
        restore(packed("""{"app":"earshot","format":1}""").copyOf(20))

        // Damage part of the way through leaves the library as it was.
        restore(packed("""{"app":"earshot","format":1,"folders":[{"path":"Music","included":true}],"songs":[],"notes":[{}]}"""))
        assertTrue(runBlocking { newPhone.folderDao().getAll() }.isEmpty())
    }

    @Test
    fun bringsBackTabsAndScores() = runBlocking {
        val bytes = checkNotNull(javaClass.getResourceAsStream("/scores/Paper Boats.musicxml")).use { it.readBytes() }
        val score = File(context.cacheDir, "boats").apply { writeBytes(bytes) }
        fillOldPhone()
        val tide = checkNotNull(oldPhone.trackDao().get(11))
        oldScores.add(tide, listOf(Uri.fromFile(score)))
        oldScores.saveMarks(11, listOf(BarMark(0, 2400.0), BarMark(8, 15_730.5)))
        oldScores.saveShown(11, 1, Notation.Notes)
        BackupRepository(context, oldPhone, settings, oldCovers, oldScores).backUp(uri)

        repeat(2) { BackupRepository(context, newPhone, settings, newCovers, newScores).restore(uri) }
        val there = newPhone.trackDao().getAll().single { it.title == "Tide" }
        val restored = newScores.open(there) as OpenSheet
        assertEquals(listOf("Violin", "Piano"), restored.sheet.parts.map { it.name })
        assertEquals(oldPhone.scoreDao().get(11)?.copy(trackId = there.id), restored.saved)
        assertEquals(listOf(BarMark(0, 2400.0), BarMark(8, 15_730.5)), BarMark.read(restored.saved.marks))

        // Android's own backup leaves the files out, and this one puts them back.
        val files = File(context.filesDir, "new-scores")
        files.deleteRecursively()
        BackupRepository(context, newPhone, settings, newCovers, newScores).restore(uri)
        assertEquals(restored.saved, newScores.open(there)?.saved)
        // So does picking the file again, with its bars where they were.
        files.deleteRecursively()
        newScores.add(there, listOf(Uri.fromFile(score)))
        assertEquals(restored.saved, newScores.open(there)?.saved)

        // The file goes when no song uses it.
        newScores.remove(there.id)
        assertEquals(emptyList<String>(), File(context.filesDir, "new-scores").list()?.toList())
    }

    @Test
    fun keepsPdfsThatFitAndTheTurnsOfThoseThatDoNot() = runBlocking {
        FakePdf.use()
        fillOldPhone()
        val turns = PageTurns(listOf(PageTurn(0, 0), PageTurn(1, 48_000), PageTurn(0, 90_000)))
        val small = FakePdf.file(context, "small", pages = 2)
        val big = FakePdf.file(context, "big", pages = 2, padding = BackupRepository.MAX_PAGED_BYTES.toInt())
        for ((id, file) in listOf(11L to small, 12L to big)) {
            oldScores.add(checkNotNull(oldPhone.trackDao().get(id)), listOf(Uri.fromFile(file)))
            oldScores.saveTurns(id, turns)
        }
        val backup = BackupRepository(context, oldPhone, settings, oldCovers, oldScores)
        assertEquals(1, backup.scoresLeftOut())
        backup.backUp(uri)

        val there = BackupRepository(context, newPhone, settings, newCovers, newScores)
        repeat(2) { there.restore(uri) }
        val songs = newPhone.trackDao().getAll().associateBy { it.title }
        val tide = newScores.open(songs.getValue("Tide")) as OpenPages
        assertEquals(2, tide.pages?.sizes?.size)
        assertEquals(turns, PageTurns.read(tide.saved.marks))
        assertArrayEquals(small.readBytes(), newScores.paged(tide.saved.file))

        // The other needs its PDF again, and then turns as it did.
        val lune = songs.getValue("Lune")
        assertNull((newScores.open(lune) as OpenPages).pages)
        val again = newScores.add(lune, listOf(Uri.fromFile(big))) as OpenPages
        assertEquals(turns, PageTurns.read(again.saved.marks))
        // Another edition with as many pages keeps them too. One with more doesn't.
        assertEquals(turns, PageTurns.read(newScores.add(lune, listOf(Uri.fromFile(FakePdf.file(context, "second", 2)))).saved.marks))
        assertEquals("", newScores.add(lune, listOf(Uri.fromFile(FakePdf.file(context, "third", 3)))).saved.marks)
        // Files that no song uses are gone.
        assertEquals(2, File(context.filesDir, "new-scores").list()?.size)
    }

    @Test
    fun keepsPicturesAndTheirTurns() = runBlocking {
        fillOldPhone()
        val turns = PageTurns(listOf(PageTurn(0, 0), PageTurn(1, 48_000)))
        oldScores.add(checkNotNull(oldPhone.trackDao().get(11)), listOf(FakePictures.file(context, "one", 800, 160), FakePictures.file(context, "two", 800, 200)))
        oldScores.saveTurns(11, turns)
        BackupRepository(context, oldPhone, settings, oldCovers, oldScores).backUp(uri)

        val there = BackupRepository(context, newPhone, settings, newCovers, newScores)
        repeat(2) { there.restore(uri) }
        val tide = newScores.open(newPhone.trackDao().getAll().single { it.title == "Tide" }) as OpenPages
        assertEquals(listOf(Size(800, 160), Size(800, 200)), tide.pages?.sizes)
        assertEquals(turns, PageTurns.read(tide.saved.marks))

        // Before 0.16.0, a score without a file was passed over, and so was a line that isn't an image.
        val lines = GZIPInputStream(file.inputStream()).bufferedReader().readLines()
        val score = JSONObject(lines.first()).getJSONArray("scores").getJSONObject(0)
        assertFalse(score.has("file") || score.has("pdf"))
        val pictures = lines.single { it.startsWith("pictures ") }
        assertNull(newCovers.add(android.util.Base64.decode(pictures.substringAfter(' '), android.util.Base64.NO_WRAP)))
    }

    @Test
    fun anOlderVersionSkipsThePdfs() = runBlocking {
        FakePdf.use()
        fillOldPhone()
        oldScores.add(checkNotNull(oldPhone.trackDao().get(11)), listOf(Uri.fromFile(FakePdf.file(context, "small", pages = 2))))
        BackupRepository(context, oldPhone, settings, oldCovers, oldScores).backUp(uri)
        val lines = GZIPInputStream(file.inputStream()).bufferedReader().readLines()
        // Before 0.12.0, every line after the first was a cover, and one that isn't an image was passed over.
        val pdf = lines.single { it.startsWith("pdf ") }
        assertNull(pdf.substringBefore(' ').toLongOrNull())
        assertNull(newCovers.add(android.util.Base64.decode(pdf.substringAfter(' '), android.util.Base64.NO_WRAP)))
        assertFalse(JSONObject(lines.first()).getJSONArray("scores").getJSONObject(0).has("file"))
    }
}
