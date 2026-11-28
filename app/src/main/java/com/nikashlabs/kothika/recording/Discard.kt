package com.nikashlabs.kothika.recording

import android.content.Context
import com.nikashlabs.kothika.data.Entry
import com.nikashlabs.kothika.data.EntryDao
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import java.io.File

/**
 * A paused entry thrown away: gone at once, but its audio is set aside so Undo can bring it
 * back as a draft. [purge] deletes it for good; leftovers from a process that died are removed
 * at startup ([purgeLeftovers]).
 */
object Discard {
    private const val SUFFIX = ".discarded"

    private val _pending = MutableStateFlow<Entry?>(null)

    /** The entry that can still be restored, if any. */
    val pending: StateFlow<Entry?> = _pending.asStateFlow()

    /** Removes [entry] (a stopped recording or draft), keeping its audio aside until [purge]. */
    internal suspend fun discard(context: Context, dao: EntryDao, entry: Entry) {
        purge(context) // one restorable entry at a time
        val raw = File(context.filesDir, entry.audioPath)
        raw.renameTo(aside(raw))
        dao.delete(entry.id)
        _pending.value = entry
    }

    /** Brings the discarded entry back as a draft, unless a new recording has begun since. */
    suspend fun undo(context: Context, dao: EntryDao) {
        if (RecorderState.state.value != RecState.Idle) return purge(context)
        val entry = _pending.getAndUpdate { null } ?: return
        val raw = File(context.filesDir, entry.audioPath)
        if (!aside(raw).renameTo(raw)) return
        dao.insert(entry)
        RecorderState.showDraft(entry.durationMs)
    }

    /** Deletes the discarded entry's audio for good. */
    fun purge(context: Context) {
        val entry = _pending.getAndUpdate { null } ?: return
        aside(File(context.filesDir, entry.audioPath)).delete()
    }

    /** At startup: audio from discards the app didn't live to purge. */
    internal fun purgeLeftovers(context: Context) {
        RecordingService.recordingsDir(context).listFiles { f -> f.name.endsWith(SUFFIX) }?.forEach { it.delete() }
    }

    private fun aside(raw: File) = File(raw.path + SUFFIX)
}
