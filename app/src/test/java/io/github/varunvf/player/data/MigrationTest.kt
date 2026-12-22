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
}
