package com.smmehrab.murmur.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface EntryDao {
    @Query("SELECT * FROM entries WHERE status = 'COMPLETE' ORDER BY created_at DESC")
    fun observeCompleted(): Flow<List<Entry>>

    @Query("SELECT * FROM entries WHERE id = :id")
    fun observe(id: Long): Flow<Entry?>

    /** Recordings not yet finished: in progress when the app died, or saved as drafts. */
    @Query("SELECT * FROM entries WHERE status != 'COMPLETE'")
    suspend fun unfinished(): List<Entry>

    /** Drafts, newest first. Normally there's at most one. */
    @Query("SELECT * FROM entries WHERE status = 'DRAFT' ORDER BY updated_at DESC")
    suspend fun drafts(): List<Entry>

    /** Finished murmurs still in private storage (recorded before the shared folder, or when it couldn't be written). */
    @Query("SELECT * FROM entries WHERE status = 'COMPLETE' AND audio_path NOT LIKE 'content://%' AND audio_path NOT LIKE '/%'")
    suspend fun completedInPrivateStorage(): List<Entry>

    /** Finished murmurs in the shared folder. */
    @Query("SELECT * FROM entries WHERE status = 'COMPLETE' AND (audio_path LIKE 'content://%' OR audio_path LIKE '/%')")
    suspend fun completedInSharedFolder(): List<Entry>

    /** Next murmur to transcribe, newest first: that's the one most likely being looked at. */
    @Query("SELECT * FROM entries WHERE status = 'COMPLETE' AND transcript_status = 'PENDING' ORDER BY created_at DESC LIMIT 1")
    suspend fun nextToTranscribe(): Entry?

    @Query("SELECT COUNT(*) FROM entries WHERE status = 'COMPLETE' AND transcript_status = 'PENDING'")
    suspend fun pendingTranscriptions(): Int

    @Query("UPDATE entries SET transcript_status = :status WHERE id = :id")
    suspend fun setTranscriptStatus(id: Long, status: TranscriptStatus)

    @Query("UPDATE entries SET transcript = :transcript, transcript_status = :status WHERE id = :id")
    suspend fun setTranscript(id: Long, transcript: String?, status: TranscriptStatus)

    @Query("UPDATE entries SET transcript_path = :path WHERE id = :id")
    suspend fun setTranscriptPath(id: Long, path: String?)

    @Query("UPDATE entries SET language = :language WHERE id = :id")
    suspend fun setLanguage(id: Long, language: String)

    /** The user says this murmur is in [language]: transcribe it again as that. */
    @Query("UPDATE entries SET language = :language, language_by_user = 1, transcript_status = 'PENDING' WHERE id = :id")
    suspend fun chooseLanguage(id: Long, language: String)

    /** Language of the latest murmur that has one; the best guess when a murmur is too short to tell. */
    @Query("SELECT language FROM entries WHERE language IS NOT NULL ORDER BY created_at DESC LIMIT 1")
    suspend fun lastLanguage(): String?

    /** A transcription cut short by the app closing goes back in the queue. */
    @Query("UPDATE entries SET transcript_status = 'PENDING' WHERE transcript_status = 'RUNNING'")
    suspend fun requeueInterruptedTranscriptions()

    @Query("SELECT * FROM transcript_sections WHERE entry_id = :id ORDER BY position")
    fun observeSections(id: Long): Flow<List<TranscriptSection>>

    @Insert
    suspend fun insertSections(sections: List<TranscriptSection>)

    @Query("DELETE FROM transcript_sections WHERE entry_id = :id")
    suspend fun deleteSections(id: Long)

    @Transaction
    suspend fun replaceSections(id: Long, sections: List<TranscriptSection>) {
        deleteSections(id)
        insertSections(sections)
    }

    /** Back to detecting the language automatically, and transcribe again. */
    @Query("UPDATE entries SET language = NULL, language_by_user = 0, transcript_status = 'PENDING' WHERE id = :id")
    suspend fun detectLanguageAgain(id: Long)

    @Insert
    suspend fun insert(entry: Entry): Long

    @Update
    suspend fun update(entry: Entry)

    @Query("SELECT * FROM entries WHERE id = :id")
    suspend fun get(id: Long): Entry?

    @Query("UPDATE entries SET title = :title, updated_at = :now WHERE id = :id")
    suspend fun rename(id: Long, title: String, now: Long)

    @Query(
        "UPDATE entries SET audio_path = :audioPath, duration_ms = :durationMs, status = :status, " +
            "updated_at = :now WHERE id = :id",
    )
    suspend fun finish(id: Long, audioPath: String, durationMs: Long, status: EntryStatus, now: Long)

    /** A murmur is dated and (by default) titled by when it was finished. */
    @Query(
        "UPDATE entries SET audio_path = :audioPath, duration_ms = :durationMs, title = :title, " +
            "created_at = :finishedAt, updated_at = :finishedAt, status = 'COMPLETE' WHERE id = :id",
    )
    suspend fun complete(id: Long, audioPath: String, durationMs: Long, title: String, finishedAt: Long)

    @Query("UPDATE entries SET status = :status, updated_at = :now WHERE id = :id")
    suspend fun setStatus(id: Long, status: EntryStatus, now: Long)

    @Query("UPDATE entries SET audio_path = :audioPath WHERE id = :id")
    suspend fun setAudioPath(id: Long, audioPath: String)

    @Query("DELETE FROM entries WHERE id = :id")
    suspend fun delete(id: Long)
}
