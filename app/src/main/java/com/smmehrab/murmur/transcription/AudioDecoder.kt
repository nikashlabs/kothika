package com.smmehrab.murmur.transcription

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.ensureActive
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Decodes a recording to the 16 kHz mono float samples Whisper needs, handing them over in
 * chunks so an hour-long murmur doesn't have to fit in memory at once. Chunks are cut at the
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
        var inputDone = false

        while (true) {
            coroutineContext.ensureActive()
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(TIMEOUT_US)
                if (index >= 0) {
                    val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val out = codec.outputFormat
                    channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    resampler = Resampler(out.getInteger(MediaFormat.KEY_SAMPLE_RATE), SAMPLE_RATE)
                    floatPcm = out.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                }
                index >= 0 -> {
                    val buffer = codec.getOutputBuffer(index)!!.order(ByteOrder.nativeOrder())
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val mono = toMono(buffer, channels, floatPcm)
                    codec.releaseOutputBuffer(index, false)
                    if (!chunker.add(resampler.process(mono))) return
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        }
        chunker.finish()
    }

    private fun toMono(buffer: java.nio.ByteBuffer, channels: Int, floatPcm: Boolean): FloatArray {
        val frames: Int
        val mono: FloatArray
        if (floatPcm) {
            val f = buffer.asFloatBuffer()
            frames = f.remaining() / channels
            mono = FloatArray(frames)
            for (i in 0 until frames) {
                var sum = 0f
                for (c in 0 until channels) sum += f.get()
                mono[i] = sum / channels
            }
        } else {
            val s = buffer.asShortBuffer()
            frames = s.remaining() / channels
            mono = FloatArray(frames)
            for (i in 0 until frames) {
                var sum = 0f
                for (c in 0 until channels) sum += s.get()
                mono[i] = sum / channels / 32768f
            }
        }
        return mono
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
 * Streaming sample-rate converter (polyphase windowed-sinc low-pass), e.g. 44.1 kHz → 16 kHz.
 * The low-pass removes everything above the new Nyquist frequency so it doesn't fold back as noise.
 */
internal class Resampler(inRate: Int, outRate: Int, private val taps: Int = 64) {
    private val up: Int
    private val down: Int
    private val passthrough = inRate == outRate

    /** Coefficients for phase p are filter[p + up * k], k in 0 until taps. */
    private val filter: FloatArray
    private var history = FloatArray(taps)
    private var t: Long

    init {
        val g = gcd(inRate, outRate)
        up = outRate / g
        down = inRate / g
        val n = up * taps
        val cutoff = 0.5 / max(up, down) * 0.95 // cycles per upsampled sample
        filter = FloatArray(n) { j ->
            val x = j - (n - 1) / 2.0
            val sinc = if (x == 0.0) 1.0 else sin(2 * PI * cutoff * x) / (2 * PI * cutoff * x)
            val window = 0.5 - 0.5 * cos(2 * PI * j / (n - 1))
            (2 * cutoff * sinc * window * up).toFloat()
        }
        t = (taps - 1).toLong() * up
    }

    fun process(input: FloatArray): FloatArray {
        if (passthrough) return input
        val buf = FloatArray(history.size + input.size)
        history.copyInto(buf)
        input.copyInto(buf, history.size)

        val out = FloatArray(((buf.size.toLong() * up - t) / down + 1).coerceAtLeast(0).toInt())
        var count = 0
        while (t / up < buf.size) {
            val phase = (t % up).toInt()
            val center = (t / up).toInt()
            var sum = 0f
            var k = 0
            while (k < taps) {
                sum += filter[phase + up * k] * buf[center - k]
                k++
            }
            out[count++] = sum
            t += down
        }
        // Keep the last [taps] samples as history for the next call.
        val drop = buf.size - taps
        history = buf.copyOfRange(drop, buf.size)
        t -= drop.toLong() * up
        return if (count == out.size) out else out.copyOf(count)
    }

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
}
