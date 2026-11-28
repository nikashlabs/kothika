package com.nikashlabs.kothika.transcription

/** The languages Kothika listens for, and how it decides which one an entry is in. */
object Languages {
    const val ENGLISH = "en"
    const val BENGALI = "bn"

    /** Languages told apart by detection. */
    val SPOKEN = listOf(ENGLISH, BENGALI)

    /** Languages Kothika can transcribe today. Bengali comes with its own model later. */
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

    /** The language from detection [probabilities], or null if too unsure to say. */
    internal fun decide(probabilities: Map<String, Float>?): String? {
        val best = probabilities?.maxByOrNull { it.value } ?: return null
        return if (best.value >= MIN_CONFIDENCE) best.key else null
    }

    /**
     * Fills in windows whose language is unknown (null): from the window before (or [before],
     * the language just ahead of these windows), else the one after, else [fallback].
     */
    internal fun smooth(languages: List<String?>, before: String?, fallback: String): List<String> {
        val out = languages.toMutableList()
        var last = before
        for (i in out.indices) {
            if (out[i] == null) out[i] = last else last = out[i]
        }
        val next = out.firstOrNull { it != null }
        return out.map { it ?: next ?: fallback }
    }
}
