package com.nikashlabs.kothika.recording

import android.content.Context
import android.util.Log
import com.nikashlabs.kothika.data.Entry
import com.nikashlabs.kothika.data.EntryDao
import com.nikashlabs.kothika.data.EntryStatus
import com.nikashlabs.kothika.storage.KothikaStorage
import com.nikashlabs.kothika.transcription.Transcription
import com.nikashlabs.kothika.ui.formatTimestamp
import java.io.File

/** Turns a recording's raw AAC into a finished entry in Documents/Kothika. */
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
        val shared = KothikaStorage.publish(
            context, m4a, KothikaStorage.baseName(finishedAt), extension = "m4a", mimeType = "audio/mp4",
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
        if (KothikaStorage.isPrivate(entry.audioPath)) return
        val moved = KothikaStorage.rename(
            context, entry.audioPath, KothikaStorage.baseName(entry), extension = "m4a", mimeType = "audio/mp4",
        )
        if (moved != null && moved != entry.audioPath) dao.setAudioPath(entry.id, moved)
        val transcript = entry.transcriptPath ?: return
        // Follow the audio's actual name, which may have gained a " (1)".
        val base = KothikaStorage.fileBaseName(context, moved ?: entry.audioPath) ?: return
        val txt = KothikaStorage.rename(context, transcript, base, extension = "txt", mimeType = "text/plain")
        if (txt != null && txt != transcript) dao.setTranscriptPath(entry.id, txt)
    }

    /** Catches up files of entries renamed before file names followed titles. */
    suspend fun syncRenamedFiles(context: Context, dao: EntryDao) {
        dao.completedInSharedFolder()
            .filter { it.title != formatTimestamp(it.createdAt) }
            .forEach { syncFileName(context, dao, it) }
    }

    /** Moves finished entries from private storage to the shared folder, keeping their dates. */
    suspend fun moveToSharedFolder(context: Context, dao: EntryDao) {
        if (!KothikaStorage.canWrite(context)) return
        for (entry in dao.completedInPrivateStorage()) {
            val file = File(context.filesDir, entry.audioPath)
            if (!file.exists()) continue
            val shared = KothikaStorage.publish(
                context, file, KothikaStorage.baseName(entry), extension = "m4a", mimeType = "audio/mp4",
            ) ?: return // Folder not writable right now; try again next launch.
            dao.setAudioPath(entry.id, shared)
            file.delete()
            Log.i(TAG, "Moved entry ${entry.id} to the shared folder")
        }
    }
}
