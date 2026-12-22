package io.github.varunvf.player.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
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
}
