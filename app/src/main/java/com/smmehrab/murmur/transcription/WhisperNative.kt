package com.smmehrab.murmur.transcription

/** Thin binding to whisper.cpp (see app/src/main/cpp/whisper_jni.cpp). Use through [WhisperEngine]. */
internal object WhisperNative {
    init {
        System.loadLibrary("murmur_whisper")
    }

    /** Loads ggml's CPU backend best suited to this phone, from the app's native library folder. */
    external fun loadBackends(nativeLibraryDir: String)

    /** Returns a context handle, or 0 if the model couldn't be loaded. */
    external fun initContext(modelPath: String): Long
    external fun freeContext(context: Long)

    external fun newJob(): Long
    external fun freeJob(job: Long)
    external fun cancel(job: Long)

    /** 0–100 for the call to [transcribe] running with [job]. */
    external fun progress(job: Long): Int

    /** 16 kHz mono samples in, text segments out. Null if it failed or was cancelled. */
    external fun transcribe(
        context: Long,
        job: Long,
        samples: FloatArray,
        threads: Int,
        language: String,
        vadModelPath: String?,
    ): Array<String>?

    /** Voice detection model (Silero); returns a handle, or 0 on failure. */
    external fun vadInit(modelPath: String): Long
    external fun vadFree(vad: Long)

    /** Only the speech in 16 kHz [samples], stitched together. Empty if none; null on failure. */
    external fun vadSpeech(vad: Long, samples: FloatArray): FloatArray?

    /**
     * How likely each of [codes] (e.g. "en", "bn") is the language in [samples] (16 kHz, first
     * 30 s used), comparing only those. Needs a multilingual model. Null on failure.
     */
    external fun detectLanguage(context: Long, samples: FloatArray, threads: Int, codes: Array<String>): FloatArray?
}
