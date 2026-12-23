package io.github.varunvf.player.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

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
    ],
    version = 8,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7, spec = AppDatabase.KeepTempos::class),
        AutoMigration(from = 7, to = 8),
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

    /** Before version 7 a tempo other than the usual one came from the user or the song's tags. */
    class KeepTempos : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) =
            db.execSQL("UPDATE practice SET bpmChosen = 1 WHERE bpm != ${Practice.USUAL_BPM}")
    }

    companion object {
        const val FILE_NAME = "earshot.db"

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, FILE_NAME).build()
    }
}
