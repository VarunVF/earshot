package io.github.varunvf.player.data

import android.content.Context
import android.database.SQLException
import android.util.Log
import androidx.room.AutoMigration
import androidx.room.migration.AutoMigrationSpec
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import java.io.File
import java.io.IOException
import kotlin.random.Random

// Any change to the entities needs a higher version and a migration, or people lose
// their library on update. Each version's schema is exported to app/schemas; commit it.
//
// 1: tracks and folder choices (0.1.0)
// 2: playlists, files left out of scans, and path, track number, album artist and year
// 3: notes, lyrics added by hand and smart playlists (0.3.0)
// 4: practice settings and sections, queues, and where long songs stopped (0.4.0)
// 5: stage notes in playlists, and listening history
// 6: genres, more practice and stage options, and queues the user has put together
// 7: who set the tempo for practice, and how far the speed trainer got (0.8.0)
// 8: where the user tapped a beat (0.8.2)
// 9: stage notes became ordinary notes on the song (0.8.5)
// 10: songs taken out of the library (0.8.6)
// 11: covers the user has chosen (0.8.7)
// 12: what the file says about songs whose details were changed in Earshot (0.8.9)
// 13: songs that left with their folder or file, and come back with it (0.8.11)
// 14: tabs and scores (0.9.0)
// 15: a tuning and capo for each song (0.11.0)
// 16: lyrics the user has typed or timed (0.13.0)
// 17: tabs that are played in their song's tuning (0.17.0)
// 18: chord sheets (0.21.0)
// 19: a metronome for PDFs and pictures without a song (0.24.0)
@Database(
    entities = [
        Track::class,
        FolderChoice::class,
        IgnoredFile::class,
        Playlist::class,
        PlaylistEntry::class,
        Note::class,
        SavedLyrics::class,
        SmartPlaylist::class,
        Section::class,
        Practice::class,
        ResumePoint::class,
        SavedQueue::class,
        QueueEntry::class,
        Listen::class,
        FileDetails::class,
        SavedScore::class,
        SongTuning::class,
        SavedChords::class,
    ],
    version = 19,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7, spec = AppDatabase.KeepTempos::class),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
        AutoMigration(from = 11, to = 12),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 13, to = 14),
        AutoMigration(from = 14, to = 15),
        AutoMigration(from = 15, to = 16),
        AutoMigration(from = 16, to = 17),
        AutoMigration(from = 17, to = 18),
        AutoMigration(from = 18, to = 19),
    ],
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun folderDao(): FolderDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun noteDao(): NoteDao
    abstract fun lyricsDao(): LyricsDao
    abstract fun smartPlaylistDao(): SmartPlaylistDao
    abstract fun practiceDao(): PracticeDao
    abstract fun queueDao(): QueueDao
    abstract fun listenDao(): ListenDao
    abstract fun fileDetailsDao(): FileDetailsDao
    abstract fun scoreDao(): ScoreDao
    abstract fun tuningDao(): TuningDao
    abstract fun chordsDao(): ChordsDao

    /** Before version 7 a tempo other than the usual one came from the user or the song's tags. */
    class KeepTempos : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) =
            db.execSQL("UPDATE practice SET bpmChosen = 1 WHERE bpm != ${Practice.USUAL_BPM}")
    }

    /** Keeps each stage note as a note on the whole song, once if several playlists say the same. */
    private object StageNotesToNotes : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                INSERT INTO notes (trackId, positionMs, text, createdAt)
                SELECT DISTINCT e.trackId, NULL, TRIM(e.note), CAST(strftime('%s', 'now') AS INTEGER) * 1000
                FROM playlist_entries e
                WHERE TRIM(COALESCE(e.note, '')) != '' AND NOT EXISTS (
                    SELECT 1 FROM notes n WHERE n.trackId = e.trackId AND n.positionMs IS NULL AND n.text = TRIM(e.note)
                )
                """,
            )
            // Older versions of Android can't drop a column, so the table is made again without it.
            db.execSQL(
                "CREATE TABLE playlist_entries_new (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`playlistId` INTEGER NOT NULL, `trackId` INTEGER NOT NULL, `position` INTEGER NOT NULL, " +
                    "`startMs` INTEGER NOT NULL DEFAULT 0, `trimDb` INTEGER NOT NULL DEFAULT 0, `playsOn` INTEGER, " +
                    "FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                    "FOREIGN KEY(`trackId`) REFERENCES `tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "INSERT INTO playlist_entries_new (id, playlistId, trackId, position, startMs, trimDb, playsOn) " +
                    "SELECT id, playlistId, trackId, position, startMs, trimDb, playsOn FROM playlist_entries",
            )
            db.execSQL("DROP TABLE playlist_entries")
            db.execSQL("ALTER TABLE playlist_entries_new RENAME TO playlist_entries")
            db.execSQL("CREATE INDEX `index_playlist_entries_playlistId_position` ON `playlist_entries` (`playlistId`, `position`)")
            db.execSQL("CREATE INDEX `index_playlist_entries_trackId` ON `playlist_entries` (`trackId`)")
        }
    }

    /**
     * Notices when Android has put the library on another phone. The addresses of the songs mean nothing there, and can
     * even lead to other songs, so they're forgotten until a scan finds the files again, as after restoring a backup.
     *
     * The database has a number that goes with it, and [here] has the same one in a file that Android never copies.
     */
    private class NewPhone(private val here: File, private val toFind: File, private val onNewPhone: () -> Unit) : Callback() {
        override fun onOpen(db: SupportSQLiteDatabase) {
            try {
                val number = db.query("PRAGMA application_id").use { if (it.moveToFirst()) it.getInt(0) else 0 }
                if (number == 0) {
                    val new = Random.nextInt(1, Int.MAX_VALUE)
                    // Written out in full first. If a power cut left it empty, this would pass for a new phone.
                    here.outputStream().use {
                        it.write("$new".toByteArray())
                        it.fd.sync()
                    }
                    db.execSQL("PRAGMA application_id = $new")
                } else if (!here.exists() || here.readText() != "$number") {
                    toFind.createNewFile()
                    db.execSQL(
                        "UPDATE tracks SET uri = '$MISSING_PREFIX' || id, source = '$SOURCE_MEDIASTORE', mediaStoreId = NULL " +
                            "WHERE uri NOT LIKE '$MISSING_PREFIX%' AND source != '$SOURCE_SCORE'", // These have no file to find.
                    )
                    here.writeText("$number")
                }
                if (toFind.exists()) onNewPhone()
            } catch (e: SQLException) {
                Log.w("AppDatabase", "Couldn't note which phone this is", e) // It tries again next time.
            } catch (e: IOException) {
                Log.w("AppDatabase", "Couldn't note which phone this is", e)
            }
        }
    }

    companion object {
        const val FILE_NAME = "earshot.db"

        /** It's there from when the library arrives on another phone until the user has been asked to find its songs. */
        fun songsToFind(context: Context) = File(context.noBackupFilesDir, "songs-to-find")

        /**
         * [onNewPhone] is called if Android has brought the library here from another phone, or from its own backup, and
         * each time it's opened after that for as long as [songsToFind] is there.
         */
        fun build(context: Context, onNewPhone: () -> Unit = {}): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, FILE_NAME)
                .addMigrations(StageNotesToNotes)
                .addCallback(NewPhone(File(context.noBackupFilesDir, "library"), songsToFind(context), onNewPhone))
                .build()
    }
}
