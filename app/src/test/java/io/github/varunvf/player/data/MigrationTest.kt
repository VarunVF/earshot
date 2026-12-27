package io.github.varunvf.player.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opens databases made by earlier releases, to be sure an update keeps everything in them. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** Builds an empty database exactly as that version of the app did, from its saved schema. */
    private fun createOldDatabase(version: Int): SQLiteDatabase {
        val schema = JSONObject(File("schemas/${AppDatabase::class.java.name}/$version.json").readText())
            .getJSONObject("database")
        val file = context.getDatabasePath(AppDatabase.FILE_NAME)
        file.parentFile!!.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) {
                db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        db.version = version
        return db
    }

    /** Every version there has been, with something in each of its tables. Room itself checks that the tables come out right. */
    @Test
    fun updatingFromAnyVersionKeepsEveryRow() {
        val current = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build().run {
            openHelper.readableDatabase.version.also { close() }
        }
        for (version in 1 until current) {
            context.deleteDatabase(AppDatabase.FILE_NAME)
            val before = createOldDatabase(version).use { old ->
                // The songs come first, as the rest belong to them.
                val tables = old.tables().sortedBy { listOf("tracks", "playlists", "queues").indexOf(it).let { at -> if (at < 0) 9 else at } }
                for (table in tables) for (row in 1..3) old.fill(table, row)
                tables.associateWith { old.rows(it) }
            }

            val db = AppDatabase.build(context)
            db.openHelper.writableDatabase
            db.close()
            SQLiteDatabase.openDatabase(context.getDatabasePath(AppDatabase.FILE_NAME).path, null, SQLiteDatabase.OPEN_READONLY).use { new ->
                assertEquals("from $version", current, new.version)
                for ((table, rows) in before) {
                    val now = new.rows(table)
                    rows.forEachIndexed { i, row ->
                        // Stage notes moved to the songs.
                        for ((column, value) in row - "note") assertEquals("$table.$column from $version", value, now[i][column])
                        // A tempo from before version 7 is taken to be the user's, unless it's the usual one.
                        if (table == "practice" && "bpmChosen" !in row) {
                            assertEquals("bpmChosen from $version", if (row["bpm"] == "${Practice.USUAL_BPM}") "0" else "1", now[i]["bpmChosen"])
                        }
                    }
                    // Stage notes became notes on the whole song, which are the only rows that an update adds.
                    val moved = if (table == "notes" && version in 5..8) {
                        before.getValue("playlist_entries").filter { it["note"] != null }.map { listOf(it["trackId"], null, it["note"]) }
                    } else {
                        emptyList()
                    }
                    assertEquals("$table from $version", rows.size + moved.size, now.size)
                    if (moved.isNotEmpty()) {
                        val added = now.drop(rows.size).map { listOf(it["trackId"], it["positionMs"], it["text"]) }
                        assertEquals("stage notes from $version", moved.toSet(), added.toSet())
                    }
                }
            }
        }
    }

    private fun SQLiteDatabase.tables(): List<String> =
        rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('android_metadata', 'room_master_table')", null)
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    /**
     * Fills in row 1, 2 or 3. Every column gets a different value, so that a mix-up shows, and whatever
     * points to another table points to a row with another number. Row 3 leaves out all it can.
     */
    private fun SQLiteDatabase.fill(table: String, row: Int) {
        val links = rawQuery("PRAGMA foreign_key_list(`$table`)", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(3), (row + c.getInt(0)) % 3 + 1) }
        }
        val values = ContentValues()
        rawQuery("PRAGMA table_info(`$table`)", null).use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1)
                when {
                    name in links -> values.put(name, links[name])
                    name == "id" -> values.put(name, row)
                    row == 3 && c.getInt(3) == 0 -> values.putNull(name)
                    row == 3 && name == "bpm" -> values.put(name, Practice.USUAL_BPM)
                    c.getString(2) == "INTEGER" -> values.put(name, row + 10 * (c.getInt(0) + 1))
                    else -> values.put(name, "$name $row")
                }
            }
        }
        insertOrThrow(table, null, values)
    }

    private fun SQLiteDatabase.rows(table: String): List<Map<String, String?>> =
        rawQuery("SELECT * FROM `$table` ORDER BY 1", null).use { c ->
            buildList { while (c.moveToNext()) add(c.columnNames.indices.associate { c.getColumnName(it) to c.getString(it) }) }
        }

    @Test
    fun updatingFrom010KeepsTheLibrary() = runBlocking {
        createOldDatabase(1).use { old ->
            old.execSQL(
                "INSERT INTO tracks VALUES (7, 'content://media/1', 'mediastore', 1, 'Tide', 'Kavi', 'Low Pressure', " +
                    "185000, 'Music/Kavi', 'audio/mpeg', 4000000, 1700000000, 1, 12, 1700000500)",
            )
            old.execSQL("INSERT INTO folders VALUES ('Music', 1), ('Recordings', 0)")
        }

        val db = AppDatabase.build(context)
        val track = db.trackDao().getAll().single()
        assertEquals(
            Track(
                7, "content://media/1", "mediastore", 1, "Tide", "Kavi", "Low Pressure",
                185_000, "Music/Kavi", "audio/mpeg", 4_000_000, 1_700_000_000, true, 12, 1_700_000_500,
            ),
            track,
        )
        assertEquals(mapOf("Music" to true, "Recordings" to false), db.folderDao().getAll().associate { it.path to it.included })

        // The new tables work too.
        db.playlistDao().create(Playlist(name = "Mix", createdAt = 1), listOf(7))
        assertEquals(1, db.playlistDao().observeAll().first().single().songCount)
        assertTrue(db.folderDao().getIgnored().isEmpty())
        db.close()
    }

    @Test
    fun updatingFrom020KeepsPlaylists() = runBlocking {
        createOldDatabase(2).use { old ->
            old.execSQL(
                "INSERT INTO tracks VALUES (7, 'content://media/1', 'mediastore', 1, 'Tide', 'Kavi', 'Low Pressure', " +
                    "185000, 'Music/Kavi', 'audio/mpeg', 4000000, 1700000000, 1, 12, 1700000500, '/x/Tide.mp3', 2, NULL, 2021)",
            )
            old.execSQL("INSERT INTO playlists VALUES (3, 'Evening', 5)")
            old.execSQL("INSERT INTO playlist_entries VALUES (1, 3, 7, 0)")
            old.execSQL("INSERT INTO ignored_files VALUES ('/x/Memo.m4a', 'Music')")
        }

        val db = AppDatabase.build(context)
        assertEquals("/x/Tide.mp3", db.playlistDao().observeTracks(3).first().single().track.path)
        assertEquals("/x/Memo.m4a", db.folderDao().getIgnored().single().path)

        // Notes and lyrics go when their song does.
        db.noteDao().save(Note(trackId = 7, positionMs = 1000, text = "Solo", createdAt = 1))
        db.lyricsDao().saveAll(listOf(SavedLyrics(7, "la")))
        db.trackDao().deleteIds(listOf(7))
        assertTrue(db.noteDao().getAll().isEmpty() && db.lyricsDao().getAll().isEmpty())
        db.close()
    }

    @Test
    fun updatingFrom030KeepsNotes() = runBlocking {
        createOldDatabase(3).use { old ->
            old.execSQL(
                "INSERT INTO tracks VALUES (7, 'content://media/1', 'mediastore', 1, 'Tide', 'Kavi', 'Low Pressure', " +
                    "185000, 'Music/Kavi', 'audio/mpeg', 4000000, 1700000000, 1, 12, 1700000500, '/x/Tide.mp3', 2, NULL, 2021)",
            )
            old.execSQL("INSERT INTO notes VALUES (1, 7, 61000, 'Bridge', 5)")
            old.execSQL("INSERT INTO smart_playlists VALUES (1, 'Loved', '{}', 5)")
        }

        val db = AppDatabase.build(context)
        assertEquals(Note(1, 7, 61_000, "Bridge", 5), db.noteDao().getAll().single())
        assertEquals("Loved", db.smartPlaylistDao().getAll().single().name)
        db.practiceDao().save(Practice(7, speed = 80))
        db.practiceDao().save(Practice(99)) // Not in the library, so there's nothing to save it for.
        assertEquals(listOf(7L), db.practiceDao().getAll().map { it.trackId })
        db.close()
    }

    @Test
    fun updatingFrom040KeepsPlaylistsInOrder() = runBlocking {
        createOldDatabase(4).use { old ->
            for (id in 7..8) {
                old.execSQL(
                    "INSERT INTO tracks VALUES ($id, 'content://media/$id', 'mediastore', 1, 'Song $id', 'Kavi', NULL, " +
                        "185000, 'Music', 'audio/mpeg', 4000000, 1700000000, 1, 12, 1700000500, NULL, 2, NULL, 2021)",
                )
            }
            old.execSQL("INSERT INTO playlists VALUES (3, 'Evening', 5)")
            old.execSQL("INSERT INTO playlist_entries VALUES (1, 3, 8, 0), (2, 3, 7, 1)")
        }

        val db = AppDatabase.build(context)
        assertEquals(listOf(8L, 7L), db.playlistDao().observeTracks(3).first().map { it.track.id })
        db.listenDao().save(7, 100, 60_000, true)
        db.listenDao().save(99, 100, 60_000, true) // Not in the library.
        assertEquals(listOf(Listen(7, 100, 60_000, true)), db.listenDao().getAll())
        db.close()
    }

    @Test
    fun updatingFrom050KeepsPracticeStageNotesAndQueues() = runBlocking {
        createOldDatabase(5).use { old ->
            old.execSQL(
                "INSERT INTO tracks VALUES (7, 'content://media/7', 'mediastore', 1, 'Tide', 'Kavi', NULL, " +
                    "185000, 'Music', 'audio/mpeg', 4000000, 1700000000, 1, 12, 1700000500, NULL, 2, NULL, 2021)",
            )
            old.execSQL("INSERT INTO playlists VALUES (3, 'Evening', 5)")
            old.execSQL("INSERT INTO playlist_entries VALUES (1, 3, 7, 0, 'Capo 2')")
            old.execSQL("INSERT INTO practice VALUES (7, 80, -1, 1000, 9000, 4, 112, 1, 100, 5, 2)")
            old.execSQL("INSERT INTO queues VALUES (1, 'Evening', 0, 500, 0, 0, 5)")
        }

        val db = AppDatabase.build(context)
        assertEquals(null, db.trackDao().getAll().single().genre)
        val entry = db.playlistDao().observeTracks(3).first().single()
        assertEquals(listOf<Any?>(0L, 0, null), listOf(entry.stageStartMs, entry.stageTrimDb, entry.stagePlaysOn))
        assertEquals(
            Practice(7, 80, -1, 1000, 9000, 4, 112, true, 100, 5, 2, bpmChosen = true),
            db.practiceDao().get(7),
        )
        assertEquals(false, db.queueDao().get(1)?.edited)
        assertEquals("Capo 2", db.noteDao().getAll().single().text)
        db.close()
    }

    @Test
    fun updatingFrom084KeepsStageNotesOnTheSongs() = runBlocking {
        createOldDatabase(8).use { old ->
            for (id in 7..8) {
                old.execSQL(
                    "INSERT INTO tracks (id, uri, source, title, durationMs, folder, sizeBytes, dateAddedSec, favourite, playCount) " +
                        "VALUES ($id, 'content://media/$id', 'mediastore', 'Song $id', 185000, 'Music', 4000000, 1700000000, 1, 12)",
                )
            }
            old.execSQL("INSERT INTO playlists VALUES (3, 'Evening', 5), (4, 'Gig', 6)")
            old.execSQL(
                "INSERT INTO playlist_entries (id, playlistId, trackId, position, note, startMs, trimDb, playsOn) VALUES " +
                    "(1, 3, 8, 0, 'Capo 2', 5000, -3, 1), (2, 3, 7, 1, NULL, 0, 0, NULL), " +
                    "(3, 4, 8, 0, 'Capo 2 ', 0, 0, NULL), (4, 4, 8, 1, 'Softly', 0, 0, NULL), (5, 4, 7, 2, 'Drop D', 0, 0, NULL)",
            )
            old.execSQL("INSERT INTO notes VALUES (1, 7, NULL, 'Drop D', 5), (2, 8, 61000, 'Capo 2', 5)")
        }

        val db = AppDatabase.build(context)
        val notes = db.noteDao().getAll()
        assertEquals(
            setOf(Triple(7L, null, "Drop D"), Triple(8L, 61_000L, "Capo 2"), Triple(8L, null, "Capo 2"), Triple(8L, null, "Softly")),
            notes.map { Triple(it.trackId, it.positionMs, it.text) }.toSet(),
        )
        assertEquals(4, notes.size)
        assertTrue(notes.all { it.id <= 2 || it.createdAt > 1_700_000_000_000 })
        assertEquals(
            listOf(PlaylistEntry(1, 3, 8, 0, 5000, -3, true), PlaylistEntry(2, 3, 7, 1), PlaylistEntry(3, 4, 8, 0), PlaylistEntry(4, 4, 8, 1), PlaylistEntry(5, 4, 7, 2)),
            db.playlistDao().getAllEntries(),
        )
        db.close()
    }

    @Test
    fun updatingFrom0100MakesRoomForTunings() = runBlocking {
        createOldDatabase(14).use { old ->
            old.execSQL(
                "INSERT INTO tracks (id, uri, source, title, durationMs, folder, sizeBytes, dateAddedSec, favourite, playCount) " +
                    "VALUES (7, 'content://media/7', 'mediastore', 'Tide', 185000, 'Music', 4000000, 1700000000, 1, 12)",
            )
            old.execSQL("INSERT INTO notes VALUES (1, 7, NULL, 'Drop D', 5)")
        }

        val db = AppDatabase.build(context)
        assertEquals("Drop D", db.noteDao().getAll().single().text)
        db.tuningDao().save(SongTuning(7, "38 45 50 55 59 64", capo = 2))
        db.tuningDao().save(SongTuning(99, capo = 1)) // Not in the library.
        assertEquals(listOf("Drop D, capo 2"), db.tuningDao().getAll().map { it.toString() })
        db.tuningDao().save(SongTuning(7))
        assertTrue(db.tuningDao().getAll().isEmpty())
        db.close()
    }

    @Test
    fun updatingFrom0161KeepsScores() = runBlocking {
        createOldDatabase(16).use { old ->
            old.execSQL(
                "INSERT INTO tracks (id, uri, source, title, durationMs, folder, sizeBytes, dateAddedSec, favourite, playCount) " +
                    "VALUES (7, 'content://media/7', 'mediastore', 'Tide', 185000, 'Music', 4000000, 1700000000, 1, 12)",
            )
            old.execSQL("INSERT INTO scores (trackId, file, marks, part, notation) VALUES (7, 'abc', '0 1500.0', 0, 'Tab')")
        }

        val db = AppDatabase.build(context)
        assertEquals(SavedScore(7, "abc", "0 1500.0", 0, "Tab", prefersSongTuning = false), db.scoreDao().get(7))
        db.close()
    }

    @Test
    fun updatingFrom0230KeepsScores() = runBlocking {
        createOldDatabase(18).use { old ->
            old.execSQL(
                "INSERT INTO tracks (id, uri, source, title, durationMs, folder, sizeBytes, dateAddedSec, favourite, playCount) " +
                    "VALUES (7, 'score:7', 'score', 'Tide', 185000, 'Scores', 4000, 1700000000, 1, 12)",
            )
            old.execSQL("INSERT INTO scores (trackId, file, marks, prefersSongTuning) VALUES (7, 'abc', '', 1)")
        }

        val db = AppDatabase.build(context)
        assertEquals(SavedScore(7, "abc", prefersSongTuning = true, clicks = null), db.scoreDao().get(7))
        db.close()
    }

    @Test
    fun updatingFrom0120KeepsLyricsFromFiles() = runBlocking {
        createOldDatabase(15).use { old ->
            old.execSQL(
                "INSERT INTO tracks (id, uri, source, title, durationMs, folder, sizeBytes, dateAddedSec, favourite, playCount) " +
                    "VALUES (7, 'content://media/7', 'mediastore', 'Tide', 185000, 'Music', 4000000, 1700000000, 1, 12)",
            )
            old.execSQL("INSERT INTO lyrics VALUES (7, '[ar:Kavi]\n[00:01.5]One\nTwo')")
        }

        val db = AppDatabase.build(context)
        val lyrics = db.lyricsDao().getAll().single()
        assertEquals(SavedLyrics(7, "[ar:Kavi]\n[00:01.5]One\nTwo", typed = false), lyrics)
        assertEquals(listOf(LyricLine(1500, "One")), lyrics.read()?.lines)
        db.close()
    }

    @Test
    fun updatingFrom0200MakesRoomForChords() = runBlocking {
        createOldDatabase(17).use { old ->
            old.execSQL(
                "INSERT INTO tracks (id, uri, source, title, durationMs, folder, sizeBytes, dateAddedSec, favourite, playCount) " +
                    "VALUES (7, 'content://media/7', 'mediastore', 'Tide', 185000, 'Music', 4000000, 1700000000, 1, 12)",
            )
            old.execSQL("INSERT INTO lyrics (trackId, text, typed) VALUES (7, 'One', 1)")
        }

        val db = AppDatabase.build(context)
        assertEquals("One", db.lyricsDao().getAll().single().text)
        db.chordsDao().save(SavedChords(7, "[]"))
        db.chordsDao().save(SavedChords(99, "[]")) // Not in the library.
        assertEquals(listOf(SavedChords(7, "[]", shapes = "", hidesShapes = false)), db.chordsDao().getAll())
        db.close()
    }
}
