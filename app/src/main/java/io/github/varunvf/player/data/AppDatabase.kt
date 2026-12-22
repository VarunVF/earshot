package io.github.varunvf.player.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

// Any change to the entities needs a higher version and a migration, or people lose
// their library on update. Each version's schema is exported to app/schemas; commit it.
@Database(entities = [Track::class, FolderChoice::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun folderDao(): FolderDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "earshot.db").build()
    }
}
