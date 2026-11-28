package com.smmehrab.murmur.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [Entry::class],
    version = 3,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2), // transcripts
        AutoMigration(from = 2, to = 3), // spoken language
    ],
)
abstract class MurmurDatabase : RoomDatabase() {
    abstract fun entryDao(): EntryDao

    companion object {
        fun create(context: Context): MurmurDatabase =
            Room.databaseBuilder(context, MurmurDatabase::class.java, "murmur.db").build()
    }
}
