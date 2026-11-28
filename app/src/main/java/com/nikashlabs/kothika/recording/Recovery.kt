package com.nikashlabs.kothika.recording

import android.content.Context
import android.util.Log
import com.nikashlabs.kothika.data.EntryDao
import com.nikashlabs.kothika.data.EntryStatus
import com.nikashlabs.kothika.transcription.Transcription
import java.io.File

/**
 * Runs once at process start, when nothing can be recording (the recording service lives in
 * this process, so a fresh process means it isn't running).
 *
 * - A recording cut off by a crash or dead battery becomes a draft you can carry on.
 * - Only one draft can be resumed; older ones (shouldn't happen) are finished.
 * - Audio set aside by a discard that was never undone is deleted.
 * - Finished entries still in private storage are moved to Documents/Kothika.
 */
object Recovery {
    private const val TAG = "Recovery"

    suspend fun run(context: Context, dao: EntryDao) {
        Discard.purgeLeftovers(context)
        for (entry in dao.unfinished()) {
            val raw = File(context.filesDir, entry.audioPath)
            val now = System.currentTimeMillis()
            if (!raw.exists() || raw.length() == 0L) {
                raw.delete()
                dao.delete(entry.id)
                continue
            }
            if (raw.extension == "m4a") {
                // Older builds: conversion had finished, only the database update was lost.
                dao.finish(entry.id, entry.audioPath, entry.durationMs, EntryStatus.COMPLETE, now)
                continue
            }
            // Drop a half-written last frame so resuming appends cleanly.
            val durationMs = Adts.trimToWholeFrames(raw)
            if (durationMs < Finalizer.MIN_RECORDING_MS) {
                raw.delete()
                dao.delete(entry.id)
            } else {
                dao.finish(entry.id, entry.audioPath, durationMs, EntryStatus.DRAFT, now)
                if (entry.status != EntryStatus.DRAFT) Log.i(TAG, "Cut-off recording ${entry.id} kept as a draft")
            }
        }

        val drafts = dao.drafts()
        drafts.drop(1).forEach { Finalizer.complete(context, dao, it) }
        drafts.firstOrNull()?.let { RecorderState.showDraft(it.durationMs) }

        Finalizer.moveToSharedFolder(context, dao)
        Finalizer.syncRenamedFiles(context, dao)

        // Transcribe anything still waiting, including entries from before transcription existed.
        dao.requeueInterruptedTranscriptions()
        if (dao.pendingTranscriptions() > 0) Transcription.enqueue(context)
    }
}
