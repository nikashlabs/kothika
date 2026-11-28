package com.smmehrab.murmur.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * A stretch of a murmur in one language. English sections have text; sections in a language
 * Murmur can't transcribe yet (Bengali) have none, and are filled in once it can.
 */
@Entity(
    tableName = "transcript_sections",
    primaryKeys = ["entry_id", "position"],
    indices = [Index("entry_id")],
)
data class TranscriptSection(
    @ColumnInfo(name = "entry_id") val entryId: Long,
    /** Order within the murmur, from 0. */
    val position: Int,
    @ColumnInfo(name = "start_ms") val startMs: Long,
    @ColumnInfo(name = "end_ms") val endMs: Long,
    /** "en", "bn". */
    val language: String,
    val text: String?,
)
