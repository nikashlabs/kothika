package com.smmehrab.murmur.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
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
