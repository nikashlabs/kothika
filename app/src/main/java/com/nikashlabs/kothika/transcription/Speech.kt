package com.nikashlabs.kothika.transcription

/** A stretch of speech, in seconds from the start of the audio it was found in. */
internal data class Segment(val start: Float, val end: Float) {
    val length get() = end - start
}

/**
 * Speech grouped for language detection: up to [MAX_SECONDS] of it. Whisper looks at 30 s at a
 * time and costs the same for less, so windows are filled close to that.
 */
internal class Window(val segments: List<Segment>) {
    val start get() = segments.first().start
    val end get() = segments.last().end
    val speechSeconds get() = segments.sumOf { it.length.toDouble() }.toFloat()

    companion object {
        const val MAX_SECONDS = 30f
    }
}

internal object Speech {
    private const val RATE = AudioDecoder.SAMPLE_RATE

    /** Kept after each segment so words cut at its edge survive, and silence between segments. */
    private const val OVERLAP_SECONDS = 0.1f
    private const val GAP_SECONDS = 0.1f

    /** Groups [segments] into windows of up to 30 s of speech, splitting any longer segment. */
    fun windows(segments: List<Segment>): List<Window> {
        val pieces = segments.flatMap { s ->
            if (s.length <= Window.MAX_SECONDS) listOf(s)
            else generateSequence(s.start) { it + Window.MAX_SECONDS }
                .takeWhile { it < s.end }
                .map { Segment(it, minOf(it + Window.MAX_SECONDS, s.end)) }
                .toList()
        }
        val windows = mutableListOf<Window>()
        var current = mutableListOf<Segment>()
        var seconds = 0f
        for (piece in pieces) {
            if (current.isNotEmpty() && seconds + piece.length > Window.MAX_SECONDS) {
                windows += Window(current)
                current = mutableListOf()
                seconds = 0f
            }
            current += piece
            seconds += piece.length
        }
        if (current.isNotEmpty()) windows += Window(current)
        return windows
    }

    /** The audio of [segments] from [samples], joined with short silences (as whisper.cpp does). */
    fun stitch(samples: FloatArray, segments: List<Segment>): FloatArray {
        val gap = (GAP_SECONDS * RATE).toInt()
        val overlap = (OVERLAP_SECONDS * RATE).toInt()
        val ranges = segments.mapIndexed { i, s ->
            val from = (s.start * RATE).toInt().coerceIn(0, samples.size)
            val extra = if (i < segments.lastIndex) overlap else 0
            val to = ((s.end * RATE).toInt() + extra).coerceIn(from, samples.size)
            from until to
        }.filter { !it.isEmpty() }
        val out = FloatArray(ranges.sumOf { it.last - it.first + 1 } + gap * (ranges.size - 1).coerceAtLeast(0))
        var at = 0
        ranges.forEachIndexed { i, r ->
            if (i > 0) at += gap
            samples.copyInto(out, at, r.first, r.last + 1)
            at += r.last - r.first + 1
        }
        return out
    }
}
