package com.smmehrab.murmur.recording

import android.content.Context
import android.util.Log
import com.smmehrab.murmur.data.Entry
import com.smmehrab.murmur.data.EntryDao
import com.smmehrab.murmur.data.EntryStatus
import com.smmehrab.murmur.storage.MurmurStorage
import com.smmehrab.murmur.transcription.Transcription
import com.smmehrab.murmur.ui.formatTimestamp
import java.io.File

/** Turns a recording's raw AAC into a finished murmur in Documents/Murmur. */
internal object Finalizer {
    private const val TAG = "Finalizer"
    const val MIN_RECORDING_MS = 1_000L

    enum class Result { Saved, Discarded, Failed }

    /**
     * Remuxes [entry]'s raw audio to M4A, copies it to the shared folder and marks the entry
     * complete, dated and titled by the finish time. On failure the entry is left as a draft
     * with its raw audio untouched, so nothing is lost.
     */
    suspend fun complete(context: Context, dao: EntryDao, entry: Entry): Result {
        val raw = File(context.filesDir, entry.audioPath)
        val m4a = File(raw.parentFile, raw.nameWithoutExtension + ".m4a")
        val finishedAt = System.currentTimeMillis()
        val durationMs = try {
            Adts.remuxToM4a(raw, m4a)
        } catch (e: Exception) {
            Log.e(TAG, "Could not convert entry ${entry.id}; keeping it as a draft", e)
            m4a.delete()
            dao.setStatus(entry.id, EntryStatus.DRAFT, finishedAt)
            return Result.Failed
        }
        if (durationMs < MIN_RECORDING_MS) {
            // Accidental tap: keep nothing.
            m4a.delete()
            raw.delete()
            dao.delete(entry.id)
            return Result.Discarded
        }
        val shared = MurmurStorage.publish(
            context, m4a, MurmurStorage.baseName(finishedAt), extension = "m4a", mimeType = "audio/mp4",
        )
        // If the shared folder can't be written, keep the M4A privately; it's moved on a later launch.
        val location = shared ?: (entry.audioPath.substringBeforeLast('/') + "/" + m4a.name)
        dao.complete(entry.id, location, durationMs, formatTimestamp(finishedAt), finishedAt)
        Transcription.enqueue(context)
        raw.delete()
        if (shared != null) m4a.delete()
        return Result.Saved
    }

    /** Renames [entry]'s shared files (audio, then its transcript to the same name) to match its title. */
    suspend fun syncFileName(context: Context, dao: EntryDao, entry: Entry) {
        if (MurmurStorage.isPrivate(entry.audioPath)) return
        val moved = MurmurStorage.rename(
            context, entry.audioPath, MurmurStorage.baseName(entry), extension = "m4a", mimeType = "audio/mp4",
        )
        if (moved != null && moved != entry.audioPath) dao.setAudioPath(entry.id, moved)
        val transcript = entry.transcriptPath ?: return
        // Follow the audio's actual name, which may have gained a " (1)".
        val base = MurmurStorage.fileBaseName(context, moved ?: entry.audioPath) ?: return
        val txt = MurmurStorage.rename(context, transcript, base, extension = "txt", mimeType = "text/plain")
        if (txt != null && txt != transcript) dao.setTranscriptPath(entry.id, txt)
    }

    /** Catches up files of murmurs renamed before file names followed titles. */
    suspend fun syncRenamedFiles(context: Context, dao: EntryDao) {
        dao.completedInSharedFolder()
            .filter { it.title != formatTimestamp(it.createdAt) }
            .forEach { syncFileName(context, dao, it) }
    }

    /** Moves finished murmurs from private storage to the shared folder, keeping their dates. */
    suspend fun moveToSharedFolder(context: Context, dao: EntryDao) {
        if (!MurmurStorage.canWrite(context)) return
        for (entry in dao.completedInPrivateStorage()) {
            val file = File(context.filesDir, entry.audioPath)
            if (!file.exists()) continue
            val shared = MurmurStorage.publish(
                context, file, MurmurStorage.baseName(entry), extension = "m4a", mimeType = "audio/mp4",
            ) ?: return // Folder not writable right now; try again next launch.
            dao.setAudioPath(entry.id, shared)
            file.delete()
            Log.i(TAG, "Moved entry ${entry.id} to the shared folder")
        }
    }
}
