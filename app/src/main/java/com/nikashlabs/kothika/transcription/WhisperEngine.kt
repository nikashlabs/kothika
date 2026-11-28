package com.nikashlabs.kothika.transcription

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.File

/**
 * A Whisper model loaded in whisper.cpp. Kothika uses two: [ENGLISH] to transcribe, and the small
 * multilingual [LANGUAGE_ID] to tell English from Bengali. Load one at a time to save memory, and
 * [close] when done. Not thread-safe.
 */
internal class WhisperEngine private constructor(private val context: Long) {

    /**
     * Transcribes 16 kHz mono [samples] spoken in [language]; pass speech only (see [VoiceDetector]). [onProgress] gets 0–100 while it
     * runs. Throws [CancellationException] if the coroutine is cancelled; null if whisper failed.
     */
    suspend fun transcribe(samples: FloatArray, language: String, onProgress: (Int) -> Unit): List<String>? =
        coroutineScope {
            val job = WhisperNative.newJob()
            try {
                val poller = launch {
                    while (isActive) {
                        onProgress(WhisperNative.progress(job))
                        delay(PROGRESS_POLL_MS)
                    }
                }
                try {
                    runCancellable(job) {
                        WhisperNative.transcribe(context, job, samples, threads(), language, null)?.toList()
                    }
                } finally {
                    poller.cancel()
                }
            } finally {
                WhisperNative.freeJob(job)
            }
        }

    /** Probability of each of [languages] (e.g. "en", "bn") for the first 30 s of [samples]. */
    suspend fun detectLanguage(samples: FloatArray, languages: List<String>): Map<String, Float>? =
        runInterruptible {
            WhisperNative.detectLanguage(context, samples, threads(), languages.toTypedArray())
                ?.let { probs -> languages.zip(probs.toList()).toMap() }
        }

    fun close() = WhisperNative.freeContext(context)

    /** Runs [block] on this thread; if the coroutine is cancelled meanwhile, tells whisper to stop. */
    private suspend fun <T> runCancellable(job: Long, block: () -> T): T = coroutineScope {
        val watcher = launch {
            try {
                awaitCancellation()
            } finally {
                WhisperNative.cancel(job)
            }
        }
        try {
            runInterruptible { block() }
        } finally {
            watcher.cancel()
        }
    }

    companion object {
        private const val TAG = "WhisperEngine"
        private const val PROGRESS_POLL_MS = 300L

        /** English-only base model: transcribes English. */
        const val ENGLISH = "ggml-base.en-q5_1.bin"

        /** Multilingual tiny model: only used to identify the language. */
        const val LANGUAGE_ID = "ggml-tiny-q5_1.bin"

        /** Voice detection, so silence is skipped (see [VoiceDetector]). */
        const val VAD = "ggml-silero-v6.2.0.bin"

        private val ALL_MODELS = setOf(ENGLISH, LANGUAGE_ID, VAD)

        @Volatile private var backendsLoaded = false

        /** Loads [model], copying it out of the app package the first time. Null if that fails. */
        fun open(context: Context, model: String): WhisperEngine? {
            loadBackends(context)
            val modelFile = installed(context, model)
            val handle = WhisperNative.initContext(modelFile.absolutePath)
            if (handle == 0L) {
                Log.e(TAG, "Could not load $model")
                modelFile.delete() // a damaged copy is replaced next time
                return null
            }
            return WhisperEngine(handle)
        }

        /** Picks ggml's best CPU backend for this phone, once per process. */
        internal fun loadBackends(context: Context) {
            if (backendsLoaded) return
            WhisperNative.loadBackends(context.applicationInfo.nativeLibraryDir)
            backendsLoaded = true
        }

        /** The model as a file in private storage (whisper.cpp loads from a path). */
        internal fun installed(context: Context, name: String): File {
            val dir = File(context.noBackupFilesDir, "models").apply { mkdirs() }
            val file = File(dir, name)
            val expected = context.assets.openFd("models/$name").use { it.length }
            if (file.length() != expected) {
                val tmp = File(dir, "$name.part")
                context.assets.open("models/$name").use { input -> tmp.outputStream().use { input.copyTo(it) } }
                check(tmp.renameTo(file)) { "Could not install $name" }
                // Drop models older app versions used.
                dir.listFiles()?.filter { it.name !in ALL_MODELS }?.forEach { it.delete() }
            }
            return file
        }

        /** Big cores only: whisper gets slower when it spreads onto the small ones. */
        private fun threads(): Int = Runtime.getRuntime().availableProcessors().let { (it / 2).coerceIn(1, 4) }
    }
}

/** Finds the speech in a recording, so silence isn't transcribed (where Whisper invents words). */
internal class VoiceDetector private constructor(private val handle: Long) {

    /** Where the speech is in 16 kHz [samples]; empty if nobody spoke. Null on failure. */
    suspend fun segments(samples: FloatArray): List<Segment>? = runInterruptible {
        WhisperNative.vadSegments(handle, samples)?.toList()?.chunked(2) { (start, end) -> Segment(start, end) }
    }

    fun close() = WhisperNative.vadFree(handle)

    companion object {
        fun open(context: Context): VoiceDetector? {
            WhisperEngine.loadBackends(context)
            val handle = WhisperNative.vadInit(WhisperEngine.installed(context, WhisperEngine.VAD).absolutePath)
            return if (handle == 0L) null else VoiceDetector(handle)
        }
    }
}
