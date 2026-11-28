package com.smmehrab.murmur.transcription

import kotlin.math.sqrt

/** The languages Murmur listens for, and how it decides which one a murmur is in. */
object Languages {
    const val ENGLISH = "en"
    const val BENGALI = "bn"

    /** Languages told apart by detection. */
    val SPOKEN = listOf(ENGLISH, BENGALI)

    /** Languages Murmur can transcribe today. Bengali comes with its own model later. */
    val TRANSCRIBABLE = setOf(ENGLISH)

    fun name(code: String?): String = when (code) {
        ENGLISH -> "English"
        BENGALI -> "Bengali"
        else -> code ?: "Unknown"
    }

    /** The other of the two, for "change language". */
    fun other(code: String?): String = if (code == BENGALI) ENGLISH else BENGALI

    /** Below this much speech, detection is guesswork. */
    internal const val MIN_SPEECH_SECONDS = 1.5f

    /** The winner must be at least this likely, or we fall back to the usual language. */
    internal const val MIN_CONFIDENCE = 0.65f

    /** Picks the language from detection [probabilities], or [fallback] if too unsure. */
    internal fun decide(probabilities: Map<String, Float>?, fallback: String): String {
        val best = probabilities?.maxByOrNull { it.value } ?: return fallback
        return if (best.value >= MIN_CONFIDENCE) best.key else fallback
    }

    /**
     * Keeps only the parts of [samples] (16 kHz) loud enough to be speech, up to [maxSeconds].
     * Detection looks at the first 30 s, which shouldn't be spent on silence.
     */
    internal fun speechOnly(samples: FloatArray, maxSeconds: Int = 30): FloatArray {
        val window = AudioDecoder.SAMPLE_RATE / 10 // 100 ms
        val windows = samples.size / window
        if (windows == 0) return samples
        val rms = FloatArray(windows) { w ->
            var sum = 0.0
            for (i in w * window until (w + 1) * window) sum += samples[i] * samples[i]
            sqrt(sum / window).toFloat()
        }
        // Quiet relative to the loudest part, with a floor for near-silent recordings.
        val threshold = maxOf(0.005f, (rms.maxOrNull() ?: 0f) * 0.1f)
        val limit = maxSeconds * AudioDecoder.SAMPLE_RATE
        val out = FloatArray(minOf(samples.size, limit))
        var size = 0
        for (w in 0 until windows) {
            if (rms[w] < threshold) continue
            val n = minOf(window, limit - size)
            samples.copyInto(out, size, w * window, w * window + n)
            size += n
            if (size >= limit) break
        }
        return out.copyOf(size)
    }
}
