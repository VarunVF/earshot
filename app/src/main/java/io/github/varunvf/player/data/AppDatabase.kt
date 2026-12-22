package io.github.varunvf.player.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

// TODO: turn on exportSchema (with a schema folder) before the first public release,
// so later versions can migrate notes and playlists instead of losing them.
@Database(entities = [Track::class, FolderChoice::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun folderDao(): FolderDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "earshot.db").build()
    }
}
