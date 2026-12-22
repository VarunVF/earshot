package io.github.varunvf.player.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

// Any change to the entities needs a higher version and a migration, or people lose
// their library on update. Each version's schema is exported to app/schemas; commit it.
//
// 1: tracks and folder choices (0.1.0)
// 2: playlists, files left out of scans, and path, track number, album artist and year
@Database(
    entities = [
        Track::class,
        FolderChoice::class,
        IgnoredFile::class,
        Playlist::class,
        PlaylistEntry::class,
    ],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun folderDao(): FolderDao
    abstract fun playlistDao(): PlaylistDao

    companion object {
        const val FILE_NAME = "earshot.db"

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, FILE_NAME).build()
    }
}
