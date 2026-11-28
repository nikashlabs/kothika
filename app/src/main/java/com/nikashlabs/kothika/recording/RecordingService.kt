package com.nikashlabs.kothika.recording

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.nikashlabs.kothika.MainActivity
import com.nikashlabs.kothika.KothikaApp
import com.nikashlabs.kothika.R
import com.nikashlabs.kothika.data.Entry
import com.nikashlabs.kothika.data.EntryStatus
import com.nikashlabs.kothika.ui.formatDuration
import com.nikashlabs.kothika.ui.formatTimestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/**
 * Owns a recording while it runs. Foreground (microphone type) so it keeps going
 * with the screen off or the app in the background.
 *
 * Commands run one at a time, in order, on a single background thread, so a stop can never
 * overtake the start before it.
 */
class RecordingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var session: RecordingSession? = null
    private var entry: Entry? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val dao get() = (application as KothikaApp).database.entryDao()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        // startForegroundService() requires this promptly, before any queued work.
        if (action == ACTION_START) startInForeground()
        scope.launch {
            when (action) {
                ACTION_START -> start()
                ACTION_PAUSE -> pause()
                ACTION_RESUME -> resume()
                ACTION_STOP -> stop()
                ACTION_SAVE_DRAFT -> saveDraft()
                ACTION_DISCARD -> discard()
            }
        }
        return START_NOT_STICKY
    }

    /** Starts a new recording, or carries on the draft if there is one. */
    private suspend fun start() {
        if (session != null) return
        val app = application as KothikaApp
        app.recovery.join() // a cut-off recording must become a draft before we look for one
        val now = System.currentTimeMillis()

        val draft = dao.drafts().firstOrNull()
        val target: Entry
        val raw: File
        val alreadyMs: Long
        if (draft != null) {
            raw = File(filesDir, draft.audioPath)
            alreadyMs = Adts.trimToWholeFrames(raw)
            target = draft
        } else {
            raw = File(recordingsDir(this).apply { mkdirs() }, "entry_$now.aac")
            alreadyMs = 0
            val fresh = Entry(
                title = formatTimestamp(now),
                createdAt = now,
                updatedAt = now,
                durationMs = 0,
                audioPath = "$RECORDINGS_DIR/${raw.name}",
                status = EntryStatus.RECORDING,
            )
            target = fresh.copy(id = dao.insert(fresh))
        }

        lateinit var newSession: RecordingSession
        newSession = RecordingSession(raw, append = draft != null, alreadyRecordedMs = alreadyMs) { elapsedMs, level ->
            if (!newSession.paused) RecorderState.set(RecState.Recording(elapsedMs, level))
        }
        try {
            newSession.start()
        } catch (e: Exception) {
            Log.e(TAG, "Could not start recording", e)
            if (draft == null) {
                raw.delete()
                dao.delete(target.id)
                RecorderState.set(RecState.Idle)
            } else {
                RecorderState.set(RecState.Draft(alreadyMs))
            }
            finish()
            return
        }
        if (draft != null) dao.setStatus(target.id, EntryStatus.RECORDING, now)

        session = newSession
        entry = target
        RecorderState.set(RecState.Recording(alreadyMs, 0f))
        acquireWakeLock()
        notify(buildNotification(paused = false, elapsedMs = alreadyMs))
    }

    private fun pause() {
        val current = session ?: return
        if (current.paused) return
        current.pause()
        RecorderState.set(RecState.Paused(current.elapsedMs))
        releaseWakeLock()
        notify(buildNotification(paused = true, elapsedMs = current.elapsedMs))
    }

    private fun resume() {
        val current = session ?: return
        if (!current.paused) return
        current.resume()
        RecorderState.set(RecState.Recording(current.elapsedMs, 0f))
        acquireWakeLock()
        notify(buildNotification(paused = false, elapsedMs = current.elapsedMs))
    }

    /** Finishes the recording in progress, or the draft if nothing is running. */
    private suspend fun stop() {
        val current = session
        val target = if (current != null) {
            current.stop()
            entry
        } else {
            dao.drafts().firstOrNull()
        }
        session = null
        entry = null
        if (target == null) {
            finish()
            return
        }
        RecorderState.set(RecState.Saving)
        when (Finalizer.complete(this, dao, target)) {
            Finalizer.Result.Saved -> RecorderState.set(RecState.Saved)
            Finalizer.Result.Discarded -> RecorderState.set(RecState.Idle)
            Finalizer.Result.Failed -> RecorderState.set(RecState.Draft(target.durationMs))
        }
        finish()
    }

    /** Pauses and keeps the recording as a draft to carry on later (Back while recording). */
    private suspend fun saveDraft() {
        val current = session
        val target = entry
        session = null
        entry = null
        if (current == null || target == null) {
            finish()
            return
        }
        val elapsedMs = current.stop()
        if (elapsedMs < Finalizer.MIN_RECORDING_MS) {
            File(filesDir, target.audioPath).delete()
            dao.delete(target.id)
            RecorderState.set(RecState.Idle)
        } else {
            dao.finish(target.id, target.audioPath, elapsedMs, EntryStatus.DRAFT, System.currentTimeMillis())
            RecorderState.set(RecState.Draft(elapsedMs))
        }
        finish()
    }

    /** Throws away the paused recording, or the draft if nothing is running (Undo can restore it). */
    private suspend fun discard() {
        val current = session
        val target = if (current != null) entry?.copy(durationMs = current.stop()) else dao.drafts().firstOrNull()
        session = null
        entry = null
        if (target != null) {
            Discard.discard(this, dao, target.copy(status = EntryStatus.DRAFT, updatedAt = System.currentTimeMillis()))
        }
        RecorderState.set(RecState.Idle)
        finish()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kothika:recording")
            .apply { acquire(MAX_RECORDING_MS) }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    private fun finish() {
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startInForeground() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Recording", NotificationManager.IMPORTANCE_LOW),
        )
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(paused = false, elapsedMs = 0), type)
    }

    private fun notify(notification: Notification) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(paused: Boolean, elapsedMs: Long): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        fun action(requestCode: Int, action: String) = PendingIntent.getService(
            this, requestCode,
            Intent(this, RecordingService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (paused) {
            builder.setContentTitle("Kothika is paused")
                .setContentText(formatDuration(elapsedMs))
                .setShowWhen(false)
                .addAction(0, "Resume", action(2, ACTION_RESUME))
        } else {
            builder.setContentTitle("Kothika is listening")
                .setUsesChronometer(true)
                .setWhen(System.currentTimeMillis() - elapsedMs)
                .addAction(0, "Pause", action(3, ACTION_PAUSE))
        }
        return builder.addAction(0, "Stop", action(1, ACTION_STOP)).build()
    }

    override fun onDestroy() {
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "RecordingService"
        private const val ACTION_START = "com.nikashlabs.kothika.START"
        private const val ACTION_STOP = "com.nikashlabs.kothika.STOP"
        private const val ACTION_PAUSE = "com.nikashlabs.kothika.PAUSE"
        private const val ACTION_RESUME = "com.nikashlabs.kothika.RESUME"
        private const val ACTION_SAVE_DRAFT = "com.nikashlabs.kothika.SAVE_DRAFT"
        private const val ACTION_DISCARD = "com.nikashlabs.kothika.DISCARD"
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1
        private const val MAX_RECORDING_MS = 4 * 60 * 60 * 1000L
        const val RECORDINGS_DIR = "recordings"

        /** Private folder for recordings in progress and drafts; finished ones go to Documents/Kothika. */
        fun recordingsDir(context: Context): File = File(context.filesDir, RECORDINGS_DIR)

        /** Starts a new recording, or carries on the draft if there is one. */
        fun start(context: Context) = ContextCompat.startForegroundService(
            context, Intent(context, RecordingService::class.java).setAction(ACTION_START),
        )

        /** Finishes the recording in progress, or the draft. */
        fun stop(context: Context) = send(context, ACTION_STOP)

        /** Pauses and keeps it as a draft to carry on later. */
        fun saveDraft(context: Context) = send(context, ACTION_SAVE_DRAFT)
        /** Throws away the paused recording or the draft; see [Discard]. */
        fun discard(context: Context) = send(context, ACTION_DISCARD)
        fun pause(context: Context) = send(context, ACTION_PAUSE)
        fun resume(context: Context) = send(context, ACTION_RESUME)

        private fun send(context: Context, action: String) = context.startService(
            Intent(context, RecordingService::class.java).setAction(action),
        )
    }
}
