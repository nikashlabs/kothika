package com.nikashlabs.kothika.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class EntryStatus { RECORDING, DRAFT, COMPLETE }

enum class TranscriptStatus {
    /** Waiting its turn. */
    PENDING,
    RUNNING,
    DONE,
    /** Nothing was said, or nothing could be made out. */
    EMPTY,
    FAILED,

    /** Spoken in a language Kothika can't transcribe yet (Bengali, for now). */
    LANGUAGE_UNAVAILABLE,
}

@Entity(tableName = "entries", indices = [Index("created_at")])
data class Entry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    /** Where the audio is; see [com.nikashlabs.kothika.storage.KothikaStorage]. */
    @ColumnInfo(name = "audio_path") val audioPath: String,
    val status: EntryStatus,
    val transcript: String? = null,
    @ColumnInfo(name = "transcript_status", defaultValue = "PENDING")
    val transcriptStatus: TranscriptStatus = TranscriptStatus.PENDING,
    /** The transcript's `.txt` copy beside the audio, if written. */
    @ColumnInfo(name = "transcript_path") val transcriptPath: String? = null,
    /** Main spoken language ("en", "bn"): detected (most speech), or chosen by the user for all of it. */
    val language: String? = null,
    /** True if the user picked [language]; then it isn't detected again. */
    @ColumnInfo(name = "language_by_user", defaultValue = "0") val languageByUser: Boolean = false,
)
