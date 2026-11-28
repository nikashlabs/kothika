package com.nikashlabs.kothika.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [Entry::class, TranscriptSection::class],
    version = 4,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2), // transcripts
        AutoMigration(from = 2, to = 3), // spoken language
        AutoMigration(from = 3, to = 4), // transcript sections, by language
    ],
)
abstract class KothikaDatabase : RoomDatabase() {
    abstract fun entryDao(): EntryDao

    companion object {
        fun create(context: Context): KothikaDatabase =
            Room.databaseBuilder(context, KothikaDatabase::class.java, "kothika.db").build()
    }
}
