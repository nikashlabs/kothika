package com.nikashlabs.kothika.transcription

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.ensureActive
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.max

/**
 * Decodes a recording to the 16 kHz mono float samples Whisper needs, handing them over in
 * chunks so an hour-long entry doesn't have to fit in memory at once. Chunks are cut at the
 * quietest moment near the limit, to avoid splitting a word.
 */
internal class AudioDecoder(
    private val context: Context,
    private val uri: Uri,
    private val chunkSeconds: Int = CHUNK_SECONDS,
) {
    /** Calls [onChunk] with each chunk in order. Return false from it to stop early. */
    suspend fun decode(onChunk: suspend (samples: FloatArray) -> Boolean) {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)
        try {
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("No audio track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                run(extractor, codec, format, onChunk)
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    private suspend fun run(
        extractor: MediaExtractor,
        codec: MediaCodec,
        inputFormat: MediaFormat,
        onChunk: suspend (FloatArray) -> Boolean,
    ) {
        var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var resampler = Resampler(inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE), SAMPLE_RATE)
        var floatPcm = false
        val chunker = Chunker(chunkSeconds * SAMPLE_RATE, onChunk)
        val info = MediaCodec.BufferInfo()
        var stopped = false // the caller asked to stop early
        try {
            decodeLoop(extractor, codec, info, onOutput = { buffer, isLast ->
                val samples = resampler.processPcm(buffer, info.offset, info.size, channels, floatPcm)
                if (!chunker.add(samples)) stopped = true
                !stopped && !isLast
            }, onFormat = { out ->
                channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                resampler.close()
                resampler = Resampler(out.getInteger(MediaFormat.KEY_SAMPLE_RATE), SAMPLE_RATE)
                floatPcm = out.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            })
            if (!stopped) chunker.finish()
        } finally {
            resampler.close()
        }
    }

    /**
     * Feeds the extractor's samples to the codec and hands each decoded buffer to [onOutput],
     * until it returns false. Calls [onFormat] when the output format is known or changes.
     */
    private suspend fun decodeLoop(
        extractor: MediaExtractor,
        codec: MediaCodec,
        info: MediaCodec.BufferInfo,
        onOutput: suspend (buffer: java.nio.ByteBuffer, isLast: Boolean) -> Boolean,
        onFormat: (MediaFormat) -> Unit,
    ) {
        var inputDone = false
        while (true) {
            coroutineContext.ensureActive()
            // Give the codec every input it will take right now, without waiting...
            while (!inputDone) {
                val index = codec.dequeueInputBuffer(0)
                if (index < 0) break
                val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                if (size < 0) {
                    codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }

            // ...then wait for output only as long as it takes to produce some.
            val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> onFormat(codec.outputFormat)
                index >= 0 -> {
                    val buffer = codec.getOutputBuffer(index)!!.order(ByteOrder.nativeOrder())
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val isLast = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    val more = try {
                        onOutput(buffer, isLast)
                    } finally {
                        codec.releaseOutputBuffer(index, false)
                    }
                    if (!more) return
                }
            }
        }
    }

    /** Collects samples and emits chunks of about [limit] samples, split at a quiet point. */
    private class Chunker(private val limit: Int, private val onChunk: suspend (FloatArray) -> Boolean) {
        private var buffer = FloatArray(limit + SAMPLE_RATE)
        private var size = 0

        suspend fun add(samples: FloatArray): Boolean {
            if (size + samples.size > buffer.size) buffer = buffer.copyOf(max(buffer.size * 2, size + samples.size))
            samples.copyInto(buffer, size)
            size += samples.size
            while (size >= limit) {
                val cut = quietestPoint()
                if (!onChunk(buffer.copyOf(cut))) return false
                buffer.copyInto(buffer, 0, cut, size)
                size -= cut
            }
            return true
        }

        suspend fun finish() {
            if (size > 0) onChunk(buffer.copyOf(size))
        }

        /** Start of the quietest 100 ms window in the last few seconds before the limit. */
        private fun quietestPoint(): Int {
            val window = SAMPLE_RATE / 10
            val from = limit - SEARCH_SECONDS * SAMPLE_RATE
            var best = limit
            var bestEnergy = Double.MAX_VALUE
            var start = from
            while (start + window <= limit) {
                var energy = 0.0
                for (i in start until start + window) energy += buffer[i] * buffer[i]
                if (energy < bestEnergy) {
                    bestEnergy = energy
                    best = start + window / 2
                }
                start += window
            }
            return best
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHUNK_SECONDS = 600
        private const val SEARCH_SECONDS = 5
        private const val TIMEOUT_US = 10_000L
    }
}

/**
 * Streaming sample-rate converter (polyphase windowed-sinc low-pass), e.g. 44.1 kHz → 16 kHz,
 * in native code: it's a tight loop that runs far faster there. [close] when done.
 */
internal class Resampler(inRate: Int, outRate: Int, taps: Int = 64) : AutoCloseable {
    private val passthrough = inRate == outRate
    private val handle = if (passthrough) 0L else WhisperNative.resamplerNew(inRate, outRate, taps)

    fun process(input: FloatArray): FloatArray = if (passthrough) input else WhisperNative.resamplerProcess(handle, input)

    /** Decoder output (interleaved PCM in a direct buffer) to mono at the new rate, in one pass. */
    fun processPcm(buffer: java.nio.ByteBuffer, offset: Int, size: Int, channels: Int, isFloat: Boolean): FloatArray =
        WhisperNative.resamplerProcessPcm(handle, buffer, offset, size, channels, isFloat)

    override fun close() {
        if (handle != 0L) WhisperNative.resamplerFree(handle)
    }
}
