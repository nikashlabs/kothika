package com.nikashlabs.kothika.transcription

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
import com.nikashlabs.kothika.KothikaApp
import com.nikashlabs.kothika.R
import com.nikashlabs.kothika.data.Entry
import com.nikashlabs.kothika.data.EntryDao
import com.nikashlabs.kothika.data.TranscriptSection
import com.nikashlabs.kothika.data.TranscriptStatus
import com.nikashlabs.kothika.storage.KothikaStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock

/** Turns finished entries into text, on the phone, one at a time in the background. */
object Transcription {
    private const val WORK_NAME = "transcription"

    private val _progress = MutableStateFlow<Map<Long, Int>>(emptyMap())

    /** Percent done for the entry being transcribed right now, by entry id. */
    val progress: StateFlow<Map<Long, Int>> = _progress.asStateFlow()

    /** Makes sure entries waiting for a transcript get one. Safe to call often. */
    fun enqueue(context: Context) {
        val request = OneTimeWorkRequestBuilder<TranscriptionWorker>()
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        // The worker drains the whole queue; appending guarantees a run after any in progress.
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    /** Transcribe [id] again, all as [language], or detecting it section by section if null. */
    suspend fun chooseLanguage(context: Context, dao: EntryDao, id: Long, language: String?) {
        if (language == null) dao.detectLanguageAgain(id) else dao.chooseLanguage(id, language)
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

    private val app = context.applicationContext as KothikaApp
    private val dao = app.database.entryDao()

    // Loaded once per run (the whole queue), freed when it's done.
    private var voice: VoiceDetector? = null
    private var detector: WhisperEngine? = null
    private var english: WhisperEngine? = null

    override suspend fun doWork(): Result {
        app.recovery.join() // startup clean-up first, so nothing is transcribed twice
        if (dao.pendingTranscriptions() == 0) return Result.success()
        runInForeground()
        try {
            voice = timed("voice detection model") { VoiceDetector.open(app) }
            while (true) {
                val entry = dao.nextToTranscribe() ?: break
                transcribe(entry)
            }
        } finally {
            voice?.close()
            detector?.close()
            english?.close()
            voice = null
            detector = null
            english = null
        }
        return Result.success()
    }

    private fun detector(): WhisperEngine? =
        detector ?: timed(WhisperEngine.LANGUAGE_ID) { WhisperEngine.open(app, WhisperEngine.LANGUAGE_ID) }
            .also { detector = it }

    private fun english(): WhisperEngine? =
        english ?: timed(WhisperEngine.ENGLISH) { WhisperEngine.open(app, WhisperEngine.ENGLISH) }
            .also { english = it }

    /** A section being built: times in ms from the start of the entry. */
    private class Part(val startMs: Long, var endMs: Long, val language: String, var text: String?)

    /**
     * Section by section: finds the speech, tells English from Bengali for every ~30 s of it,
     * transcribes the English parts and keeps Bengali parts as placeholders for later.
     */
    private suspend fun transcribe(entry: Entry) {
        val id = entry.id
        dao.setTranscriptStatus(id, TranscriptStatus.RUNNING)
        Transcription.setProgress(id, 0)
        val started = System.currentTimeMillis()
        val forced = entry.language.takeIf { entry.languageByUser }
        val fallback = forced ?: dao.lastLanguage() ?: Languages.ENGLISH
        val totalSamples = (entry.durationMs * AudioDecoder.SAMPLE_RATE / 1000).coerceAtLeast(1)
        val parts = mutableListOf<Part>()
        var doneSamples = 0L
        var detectMs = 0L
        var transcribeMs = 0L
        var failed = false

        fun progress(chunk: FloatArray, fraction: Float) = Transcription.setProgress(
            id, ((doneSamples + chunk.size * fraction) * 100 / totalSamples).toInt().coerceIn(0, 99),
        )

        try {
            var decodeStarted = System.currentTimeMillis()
            AudioDecoder(app, KothikaStorage.uri(app, entry.audioPath)).decode { chunk ->
                Log.i(TAG, "Entry $id: decoded ${chunk.size / AudioDecoder.SAMPLE_RATE} s of audio in ${System.currentTimeMillis() - decodeStarted} ms")
                val offsetMs = doneSamples * 1000 / AudioDecoder.SAMPLE_RATE
                val chunkSeconds = chunk.size.toFloat() / AudioDecoder.SAMPLE_RATE

                // 1. Where the speech is.
                val vadStarted = System.currentTimeMillis()
                val segments = voice?.segments(chunk) ?: listOf(Segment(0f, chunkSeconds))
                Log.i(TAG, "Entry $id: voice detection on ${chunkSeconds.toInt()} s in ${System.currentTimeMillis() - vadStarted} ms, ${segments.size} segments")
                if (segments.isEmpty()) {
                    doneSamples += chunk.size
                    return@decode true
                }

                // 2. The language of each window of up to 30 s of speech.
                val windows = Speech.windows(segments)
                val detected = windows.mapIndexed { i, window ->
                    if (forced != null || window.speechSeconds < Languages.MIN_SPEECH_SECONDS) return@mapIndexed forced
                    val t = System.currentTimeMillis()
                    val probabilities = detector()?.detectLanguage(Speech.stitch(chunk, window.segments), Languages.SPOKEN)
                    val ms = System.currentTimeMillis() - t
                    detectMs += ms
                    Languages.decide(probabilities).also {
                        Log.i(TAG, "Entry $id: window ${i + 1}/${windows.size} (${"%.1f".format(window.speechSeconds)} s of speech): $probabilities -> ${it ?: "unsure"} in $ms ms")
                    }
                }
                val languages = Languages.smooth(detected, parts.lastOrNull()?.language, fallback)
                progress(chunk, 0.2f)

                // 3. Consecutive windows in the same language form a section; transcribe the English ones.
                val groups = mutableListOf<Pair<String, MutableList<Window>>>()
                windows.forEachIndexed { i, w ->
                    if (groups.lastOrNull()?.first == languages[i]) groups.last().second += w
                    else groups += languages[i] to mutableListOf(w)
                }
                val speechTotal = windows.sumOf { it.speechSeconds.toDouble() }.toFloat()
                var speechDone = 0f
                for ((language, group) in groups) {
                    val groupSegments = group.flatMap { it.segments }
                    val groupSpeech = group.sumOf { it.speechSeconds.toDouble() }.toFloat()
                    var text: String? = null
                    if (language in Languages.TRANSCRIBABLE) {
                        val engine = english()
                        if (engine == null) {
                            failed = true
                            return@decode false
                        }
                        val t = System.currentTimeMillis()
                        val result = engine.transcribe(Speech.stitch(chunk, groupSegments), language) { percent ->
                            progress(chunk, 0.2f + 0.8f * (speechDone + groupSpeech * percent / 100) / speechTotal)
                        }
                        if (result == null) {
                            failed = true
                            return@decode false
                        }
                        val ms = System.currentTimeMillis() - t
                        transcribeMs += ms
                        text = tidy(result)
                        Log.i(TAG, "Entry $id: transcribed ${"%.1f".format(groupSpeech)} s of $language speech in $ms ms")
                    }
                    speechDone += groupSpeech
                    val startMs = offsetMs + (groupSegments.first().start * 1000).toLong()
                    val endMs = offsetMs + (groupSegments.last().end * 1000).toLong()
                    val previous = parts.lastOrNull()
                    if (previous != null && previous.language == language) { // continues across chunks
                        previous.endMs = endMs
                        previous.text = listOfNotNull(previous.text, text).joinToString(" ").ifEmpty { null }
                    } else {
                        parts += Part(startMs, endMs, language, text)
                    }
                }
                doneSamples += chunk.size
                decodeStarted = System.currentTimeMillis()
                true
            }

            if (failed) {
                dao.setTranscript(id, null, TranscriptStatus.FAILED)
                return
            }
            save(entry, parts, forced)
            Log.i(
                TAG,
                "Entry $id: ${entry.durationMs} ms of audio in ${System.currentTimeMillis() - started} ms " +
                    "(language detection $detectMs ms, transcription $transcribeMs ms)",
            )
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

    /** Stores the sections, the readable transcript and its .txt, and the entry's main language. */
    private suspend fun save(entry: Entry, parts: List<Part>, forced: String?) {
        val id = entry.id
        dao.replaceSections(id, parts.mapIndexed { i, p -> TranscriptSection(id, i, p.startMs, p.endMs, p.language, p.text) })
        val main = forced ?: parts.groupBy { it.language }
            .maxByOrNull { (_, ps) -> ps.sumOf { it.endMs - it.startMs } }?.key
        if (main != null) dao.setLanguage(id, main)

        val hasText = parts.any { !it.text.isNullOrBlank() }
        val untranscribed = parts.any { it.language !in Languages.TRANSCRIBABLE }
        when {
            hasText -> {
                val text = render(parts)
                dao.setTranscript(id, text, TranscriptStatus.DONE)
                saveBesideAudio(id, text)
            }
            untranscribed -> {
                dao.setTranscript(id, null, TranscriptStatus.LANGUAGE_UNAVAILABLE)
                removeTextFile(id)
            }
            else -> {
                dao.setTranscript(id, null, TranscriptStatus.EMPTY)
                removeTextFile(id)
            }
        }
    }

    /** Plain-text transcript: English text, with a note where a Bengali part isn't transcribed yet. */
    private fun render(parts: List<Part>): String = parts.mapNotNull { p ->
        if (p.language in Languages.TRANSCRIBABLE) p.text?.takeIf { it.isNotBlank() }
        else "[${Languages.name(p.language)}, ${clock(p.startMs)}–${clock(p.endMs)}, not transcribed yet]"
    }.joinToString("\n\n")

    private fun <T> timed(what: String, block: () -> T): T {
        val t = System.currentTimeMillis()
        return block().also { Log.i(TAG, "Loaded $what in ${System.currentTimeMillis() - t} ms") }
    }

    /** Writes the transcript as a .txt with the same name as the audio in Documents/Kothika. */
    private suspend fun saveBesideAudio(id: Long, text: String) = app.fileNames.withLock {
        val entry = dao.get(id) ?: return@withLock // deleted meanwhile
        if (KothikaStorage.isPrivate(entry.audioPath)) return@withLock
        val base = KothikaStorage.fileBaseName(app, entry.audioPath) ?: return@withLock
        entry.transcriptPath?.let { KothikaStorage.delete(app, it) } // an older copy, from a retry
        dao.setTranscriptPath(id, KothikaStorage.publishText(app, text, base))
    }

    private suspend fun removeTextFile(id: Long) = app.fileNames.withLock {
        val path = dao.get(id)?.transcriptPath ?: return@withLock
        KothikaStorage.delete(app, path)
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
            .setContentTitle("Transcribing entries")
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

        /** m:ss, or h:mm:ss for long entries. */
        fun clock(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }

        /** Whisper's segments joined into flowing text. */
        fun tidy(segments: List<String>): String =
            segments.joinToString(" ") { it.trim() }.replace(Regex("\\s+"), " ").trim()
    }
}
