package com.smmehrab.murmur.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class EntryStatus { RECORDING, DRAFT, COMPLETE }

@Entity(tableName = "entries", indices = [Index("created_at")])
data class Entry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    /** Relative to the app's recordings folder. */
    @ColumnInfo(name = "audio_path") val audioPath: String,
    val status: EntryStatus,
)
