package com.smmehrab.murmur.transcription

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.smmehrab.murmur.MurmurApp
import com.smmehrab.murmur.R
import com.smmehrab.murmur.data.Entry
import com.smmehrab.murmur.data.EntryDao
import com.smmehrab.murmur.data.TranscriptStatus
import com.smmehrab.murmur.storage.MurmurStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock

/** Turns finished murmurs into text, on the phone, one at a time in the background. */
object Transcription {
    private const val WORK_NAME = "transcription"

    private val _progress = MutableStateFlow<Map<Long, Int>>(emptyMap())

    /** Percent done for the murmur being transcribed right now, by entry id. */
    val progress: StateFlow<Map<Long, Int>> = _progress.asStateFlow()

    /** Makes sure murmurs waiting for a transcript get one. Safe to call often. */
    fun enqueue(context: Context) {
        val request = OneTimeWorkRequestBuilder<TranscriptionWorker>()
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        // The worker drains the whole queue; appending guarantees a run after any in progress.
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    /** The user says [id] is in [language]: transcribe it again as that. */
    suspend fun chooseLanguage(context: Context, dao: EntryDao, id: Long, language: String) {
        dao.chooseLanguage(id, language)
        enqueue(context)
    }

    /** Tries a failed transcription again. */
    suspend fun retry(context: Context, dao: EntryDao, id: Long) {
        dao.setTranscriptStatus(id, TranscriptStatus.PENDING)
        enqueue(context)
    }

    internal fun setProgress(id: Long, percent: Int) = _progress.update { it + (id to percent) }

    internal fun clearProgress(id: Long) = _progress.update { it - id }
}

class TranscriptionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val app = context.applicationContext as MurmurApp
    private val dao = app.database.entryDao()

    /** One model in memory at a time; switched as needed (language ID, then transcription). */
    private var loadedModel: String? = null
    private var loaded: WhisperEngine? = null

    private fun engine(model: String): WhisperEngine? {
        if (loadedModel != model) {
            loaded?.close()
            loaded = WhisperEngine.open(app, model)
            loadedModel = model
        }
        return loaded
    }

    /** Finds the speech; without it (it failed to load) everything is transcribed. */
    private var voice: VoiceDetector? = null

    override suspend fun doWork(): Result {
        app.recovery.join() // startup clean-up first, so nothing is transcribed twice
        if (dao.pendingTranscriptions() == 0) return Result.success()
        runInForeground()
        voice = VoiceDetector.open(app)
        try {
            while (true) {
                val entry = dao.nextToTranscribe() ?: break
                transcribe(entry)
            }
        } finally {
            loaded?.close()
            loaded = null
            loadedModel = null
            voice?.close()
            voice = null
        }
        return Result.success()
    }

    private suspend fun transcribe(entry: Entry) {
        val id = entry.id
        dao.setTranscriptStatus(id, TranscriptStatus.RUNNING)
        Transcription.setProgress(id, 0)
        val started = System.currentTimeMillis()
        try {
            val language = if (entry.languageByUser && entry.language != null) entry.language else detectLanguage(entry)
            dao.setLanguage(id, language)
            if (language !in Languages.TRANSCRIBABLE) {
                dao.setTranscript(id, null, TranscriptStatus.LANGUAGE_UNAVAILABLE)
                removeTextFile(id) // an earlier transcript, if the language was changed
                return
            }
            val engine = engine(WhisperEngine.ENGLISH)
            if (engine == null) {
                dao.setTranscript(id, null, TranscriptStatus.FAILED)
                return
            }

            val totalSamples = (entry.durationMs * AudioDecoder.SAMPLE_RATE / 1000).coerceAtLeast(1)
            var doneSamples = 0L
            val segments = mutableListOf<String>()
            var failed = false

            AudioDecoder(app, MurmurStorage.uri(app, entry.audioPath)).decode { chunk ->
                val speech = voice?.speech(chunk) ?: chunk
                if (speech.isEmpty()) { // nobody spoke in this stretch
                    doneSamples += chunk.size
                    return@decode true
                }
                val result = engine.transcribe(speech, language) { percent ->
                    val overall = (doneSamples + chunk.size * percent / 100) * 100 / totalSamples
                    Transcription.setProgress(id, overall.toInt().coerceIn(0, 99))
                }
                if (result == null) {
                    failed = true
                    return@decode false
                }
                segments += result
                doneSamples += chunk.size
                true
            }

            if (failed) {
                dao.setTranscript(id, null, TranscriptStatus.FAILED)
                return
            }
            val text = tidy(segments)
            Log.i(TAG, "Entry $id: ${entry.durationMs} ms of audio in ${System.currentTimeMillis() - started} ms")
            if (text.isEmpty()) {
                dao.setTranscript(id, null, TranscriptStatus.EMPTY)
            } else {
                dao.setTranscript(id, text, TranscriptStatus.DONE)
                saveBesideAudio(id, text)
            }
        } catch (e: CancellationException) {
            dao.setTranscriptStatus(id, TranscriptStatus.PENDING) // stopped by the system; try again later
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Could not transcribe entry $id", e)
            dao.setTranscript(id, null, TranscriptStatus.FAILED)
        } finally {
            Transcription.clearProgress(id)
        }
    }

    /**
     * English or Bengali, from the first 30 s of speech, using the small multilingual model.
     * Falls back to the latest murmur's language (or English) when it can't tell.
     */
    private suspend fun detectLanguage(entry: Entry): String {
        val fallback = dao.lastLanguage() ?: Languages.ENGLISH
        var opening: FloatArray? = null
        AudioDecoder(app, MurmurStorage.uri(app, entry.audioPath), chunkSeconds = DETECT_SECONDS).decode {
            opening = it
            false // the first chunk is all we need
        }
        val audio = opening ?: return fallback
        val found = voice?.speech(audio) ?: Languages.speechOnly(audio)
        val speech = found.copyOf(minOf(found.size, 30 * AudioDecoder.SAMPLE_RATE))
        val seconds = speech.size.toFloat() / AudioDecoder.SAMPLE_RATE
        if (seconds < Languages.MIN_SPEECH_SECONDS) {
            Log.i(TAG, "Entry ${entry.id}: only ${"%.1f".format(seconds)} s of speech, assuming $fallback")
            return fallback
        }
        val started = System.currentTimeMillis()
        val probabilities = engine(WhisperEngine.LANGUAGE_ID)?.detectLanguage(speech, Languages.SPOKEN)
        val language = Languages.decide(probabilities, fallback)
        Log.i(
            TAG,
            "Entry ${entry.id}: language $language from $probabilities " +
                "(${"%.1f".format(seconds)} s of speech, ${System.currentTimeMillis() - started} ms)",
        )
        return language
    }

    /** Writes the transcript as a .txt with the same name as the audio in Documents/Murmur. */
    private suspend fun saveBesideAudio(id: Long, text: String) = app.fileNames.withLock {
        val entry = dao.get(id) ?: return@withLock // deleted meanwhile
        if (MurmurStorage.isPrivate(entry.audioPath)) return@withLock
        val base = MurmurStorage.fileBaseName(app, entry.audioPath) ?: return@withLock
        entry.transcriptPath?.let { MurmurStorage.delete(app, it) } // an older copy, from a retry
        dao.setTranscriptPath(id, MurmurStorage.publishText(app, text, base))
    }

    private suspend fun removeTextFile(id: Long) = app.fileNames.withLock {
        val path = dao.get(id)?.transcriptPath ?: return@withLock
        MurmurStorage.delete(app, path)
        dao.setTranscriptPath(id, null)
    }

    /**
     * Runs as a foreground job (with a quiet notification), so the system doesn't freeze or stop
     * it when the app goes to the background or the screen locks.
     */
    private suspend fun runInForeground() {
        val manager = app.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Transcription", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Transcribing murmurs")
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setSilent(true)
            .build()
        val info = when {
            Build.VERSION.SDK_INT >= 35 ->
                ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> ForegroundInfo(NOTIFICATION_ID, notification)
        }
        // Not allowed when the app is in the background; then it runs as normal work.
        runCatching { setForeground(info) }.onFailure { Log.w(TAG, "Couldn't run in foreground", it) }
    }

    private companion object {
        const val TAG = "Transcription"
        const val CHANNEL_ID = "transcription"
        const val NOTIFICATION_ID = 2

        /** Audio decoded for language detection: 30 s of speech plus room for pauses. */
        const val DETECT_SECONDS = 45

        /** Whisper's segments joined into flowing text. */
        fun tidy(segments: List<String>): String =
            segments.joinToString(" ") { it.trim() }.replace(Regex("\\s+"), " ").trim()
    }
}
