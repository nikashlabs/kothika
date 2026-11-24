package com.smmehrab.murmur.recording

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
import com.smmehrab.murmur.MainActivity
import com.smmehrab.murmur.MurmurApp
import com.smmehrab.murmur.R
import com.smmehrab.murmur.data.Entry
import com.smmehrab.murmur.data.EntryStatus
import com.smmehrab.murmur.ui.formatTimestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Owns a recording while it runs. Foreground (microphone type) so it keeps going
 * with the screen off or the app in the background.
 */
class RecordingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var session: RecordingSession? = null
    private var rawFile: File? = null
    private var entryId: Deferred<Long>? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start()
            ACTION_STOP -> stop()
        }
        return START_NOT_STICKY
    }

    private fun start() {
        if (session != null) return
        startInForeground()

        val now = System.currentTimeMillis()
        val dir = File(filesDir, RECORDINGS_DIR).apply { mkdirs() }
        val raw = File(dir, "murmur_$now.aac")
        val newSession = RecordingSession(raw) { elapsedMs, level ->
            RecorderState.set(RecState.Recording(elapsedMs, level))
        }
        try {
            newSession.start()
        } catch (e: Exception) {
            Log.e(TAG, "Could not start recording", e)
            raw.delete()
            RecorderState.set(RecState.Idle)
            finish()
            return
        }

        session = newSession
        rawFile = raw
        RecorderState.set(RecState.Recording(0, 0f))
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "murmur:recording")
            .apply { acquire(MAX_RECORDING_MS) }

        val dao = (application as MurmurApp).database.entryDao()
        entryId = scope.async {
            dao.insert(
                Entry(
                    title = formatTimestamp(now),
                    createdAt = now,
                    updatedAt = now,
                    durationMs = 0,
                    audioPath = "$RECORDINGS_DIR/${raw.name}",
                    status = EntryStatus.RECORDING,
                ),
            )
        }
    }

    private fun stop() {
        val current = session ?: return
        val raw = rawFile!!
        val pendingId = entryId!!
        session = null
        RecorderState.set(RecState.Saving)

        scope.launch {
            val recordedMs = current.stop()
            val dao = (application as MurmurApp).database.entryDao()
            val id = pendingId.await()
            val now = System.currentTimeMillis()

            if (recordedMs < MIN_RECORDING_MS) {
                // Accidental double tap: keep nothing.
                raw.delete()
                dao.delete(id)
                RecorderState.set(RecState.Idle)
            } else {
                val m4a = File(raw.parentFile, raw.nameWithoutExtension + ".m4a")
                try {
                    val durationMs = Adts.remuxToM4a(raw, m4a)
                    raw.delete()
                    dao.finish(id, "$RECORDINGS_DIR/${m4a.name}", durationMs, EntryStatus.COMPLETE, now)
                } catch (e: Exception) {
                    // Keep the raw AAC as a recoverable draft.
                    Log.e(TAG, "Remux failed; keeping draft", e)
                    m4a.delete()
                    dao.finish(id, "$RECORDINGS_DIR/${raw.name}", recordedMs, EntryStatus.DRAFT, now)
                }
                RecorderState.set(RecState.Saved)
            }
            withContext(Dispatchers.Main) { finish() }
        }
    }

    private fun finish() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Recording", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Murmur is listening")
            .setUsesChronometer(true)
            .setWhen(System.currentTimeMillis())
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    override fun onDestroy() {
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "RecordingService"
        private const val ACTION_START = "com.smmehrab.murmur.START"
        private const val ACTION_STOP = "com.smmehrab.murmur.STOP"
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1
        private const val MIN_RECORDING_MS = 1_000L
        private const val MAX_RECORDING_MS = 4 * 60 * 60 * 1000L
        const val RECORDINGS_DIR = "recordings"

        fun start(context: Context) = ContextCompat.startForegroundService(
            context, Intent(context, RecordingService::class.java).setAction(ACTION_START),
        )

        fun stop(context: Context) = context.startService(
            Intent(context, RecordingService::class.java).setAction(ACTION_STOP),
        )
    }
}
