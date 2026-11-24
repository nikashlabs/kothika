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

    /** Recordings that never finished saving (app killed, crash, battery). */
    @Query("SELECT * FROM entries WHERE status != 'COMPLETE'")
    suspend fun unfinished(): List<Entry>

    @Insert
    suspend fun insert(entry: Entry): Long

    @Update
    suspend fun update(entry: Entry)

    @Query("UPDATE entries SET title = :title, updated_at = :now WHERE id = :id")
    suspend fun rename(id: Long, title: String, now: Long)

    @Query(
        "UPDATE entries SET audio_path = :audioPath, duration_ms = :durationMs, status = :status, " +
            "updated_at = :now WHERE id = :id",
    )
    suspend fun finish(id: Long, audioPath: String, durationMs: Long, status: EntryStatus, now: Long)

    @Query("DELETE FROM entries WHERE id = :id")
    suspend fun delete(id: Long)
}
