package com.nikashlabs.kothika.transcription

/** Thin binding to whisper.cpp (see app/src/main/cpp/whisper_jni.cpp). Use through [WhisperEngine]. */
internal object WhisperNative {
    init {
        System.loadLibrary("kothika_whisper")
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

    /** Sample-rate converter (see [Resampler]). */
    external fun resamplerNew(inRate: Int, outRate: Int, taps: Int): Long
    external fun resamplerFree(resampler: Long)
    external fun resamplerProcess(resampler: Long, input: FloatArray): FloatArray

    /** Mixes decoder output (direct [buffer], interleaved PCM) to mono and resamples it; 0 = no resampling. */
    external fun resamplerProcessPcm(
        resampler: Long,
        buffer: java.nio.ByteBuffer,
        offset: Int,
        size: Int,
        channels: Int,
        isFloat: Boolean,
    ): FloatArray

    /** Voice detection model (Silero); returns a handle, or 0 on failure. */
    external fun vadInit(modelPath: String): Long
    external fun vadFree(vad: Long)

    /** Speech in 16 kHz [samples] as [start0, end0, start1, end1, …] seconds. Empty if none; null on failure. */
    external fun vadSegments(vad: Long, samples: FloatArray): FloatArray?

    /**
     * How likely each of [codes] (e.g. "en", "bn") is the language in [samples] (16 kHz, first
     * 30 s used), comparing only those. Needs a multilingual model. Null on failure.
     */
    external fun detectLanguage(context: Long, samples: FloatArray, threads: Int, codes: Array<String>): FloatArray?
}
