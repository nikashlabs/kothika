package com.smmehrab.murmur.recording

import android.util.Log
import com.smmehrab.murmur.data.EntryDao
import com.smmehrab.murmur.data.EntryStatus
import java.io.File

/**
 * Finishes recordings that were cut off (app killed, crash, dead battery).
 * The raw AAC is readable up to the last whole frame, so it's remuxed to M4A like a normal stop.
 *
 * Only call when no recording can be in progress, i.e. at process start:
 * the recording service lives in this process, so a fresh process means nothing is recording.
 */
object Recovery {
    private const val TAG = "Recovery"
    private const val MIN_RECORDING_MS = 1_000L

    suspend fun run(filesDir: File, dao: EntryDao) {
        for (entry in dao.unfinished()) {
            val raw = File(filesDir, entry.audioPath)
            val now = System.currentTimeMillis()
            if (!raw.exists() || raw.length() == 0L) {
                raw.delete()
                dao.delete(entry.id)
                continue
            }
            if (raw.extension == "m4a") {
                // Remux had already succeeded; only the database update was lost.
                dao.finish(entry.id, entry.audioPath, entry.durationMs, EntryStatus.COMPLETE, now)
                continue
            }
            val m4a = File(raw.parentFile, raw.nameWithoutExtension + ".m4a")
            try {
                val durationMs = Adts.remuxToM4a(raw, m4a)
                if (durationMs < MIN_RECORDING_MS) {
                    m4a.delete()
                    raw.delete()
                    dao.delete(entry.id)
                } else {
                    raw.delete()
                    val path = entry.audioPath.substringBeforeLast('/') + "/" + m4a.name
                    dao.finish(entry.id, path, durationMs, EntryStatus.COMPLETE, now)
                    Log.i(TAG, "Recovered entry ${entry.id} (${durationMs} ms)")
                }
            } catch (e: Exception) {
                // Leave it as a draft; we'll try again next launch.
                Log.e(TAG, "Could not recover entry ${entry.id}", e)
                m4a.delete()
                dao.finish(entry.id, entry.audioPath, entry.durationMs, EntryStatus.DRAFT, now)
            }
        }
    }
}
