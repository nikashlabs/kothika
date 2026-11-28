package com.nikashlabs.kothika.recording

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.SystemClock
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteOrder
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Mic → AAC encoder → ADTS file, on its own thread.
 * Reports elapsed time and voice level (0..1) for every chunk read.
 */
class RecordingSession(
    private val output: File,
    /** Carry on a draft: new ADTS frames simply follow the ones already in [output]. */
    private val append: Boolean = false,
    alreadyRecordedMs: Long = 0,
    private val onProgress: (elapsedMs: Long, level: Float) -> Unit,
) {
    private val sampleRate = Adts.SAMPLE_RATE
    private lateinit var record: AudioRecord
    private lateinit var codec: MediaCodec
    private lateinit var thread: Thread

    @Volatile private var running = false
    @Volatile var paused = false
        private set
    @Volatile private var recordedSamples = alreadyRecordedMs * Adts.SAMPLE_RATE / 1000
    private var queuedSamples = 0L
    private val lock = ReentrantLock()
    private val resumed = lock.newCondition()

    val elapsedMs: Long get() = recordedSamples * 1000 / sampleRate

    /** Throws if the mic or encoder can't be opened. Caller must hold RECORD_AUDIO. */
    @SuppressLint("MissingPermission")
    fun start() {
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(minBuf, CHUNK * 2) * 4,
        )
        check(record.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable" }

        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, Adts.CHANNELS).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK * 2)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        running = true
        thread = Thread(::loop, "kothika-recorder").apply { start() }
    }

    /** Releases the mic until [resume]; the saved audio has no gap. */
    fun pause() {
        paused = true
    }

    fun resume() = lock.withLock {
        paused = false
        resumed.signalAll()
    }

    /** Stops, flushes the encoder and returns the recorded duration in ms. Blocks. */
    fun stop(): Long {
        lock.withLock {
            running = false
            resumed.signalAll()
        }
        thread.join()
        return elapsedMs
    }

    private fun loop() {
        val pcm = ShortArray(CHUNK)
        val info = MediaCodec.BufferInfo()
        BufferedOutputStream(FileOutputStream(output, append)).use { out ->
            try {
                record.startRecording()
                while (running) {
                    if (paused) {
                        record.stop()
                        lock.withLock { while (paused && running) resumed.await() }
                        if (!running) break
                        record.startRecording()
                        continue
                    }
                    val n = record.read(pcm, 0, CHUNK)
                    if (n < 0) break
                    if (n == 0) continue
                    feed(pcm, n, endOfStream = false, out, info)
                    recordedSamples += n
                    if (!paused) onProgress(elapsedMs, level(pcm, n))
                    drain(out, info, untilEndOfStream = false)
                }
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
                feed(pcm, 0, endOfStream = true, out, info)
                drain(out, info, untilEndOfStream = true)
            } finally {
                record.release()
                runCatching { codec.stop() }
                codec.release()
            }
        }
    }

    private fun feed(pcm: ShortArray, n: Int, endOfStream: Boolean, out: OutputStream, info: MediaCodec.BufferInfo) {
        var offset = 0
        do {
            var index = codec.dequeueInputBuffer(TIMEOUT_US)
            while (index < 0) {
                drain(out, info, untilEndOfStream = false)
                index = codec.dequeueInputBuffer(TIMEOUT_US)
            }
            val buf = codec.getInputBuffer(index)!!.apply { clear(); order(ByteOrder.nativeOrder()) }
            val count = min(n - offset, buf.remaining() / 2)
            buf.asShortBuffer().put(pcm, offset, count)
            val pts = queuedSamples * 1_000_000L / sampleRate
            queuedSamples += count
            offset += count
            val flags = if (endOfStream && offset >= n) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
            codec.queueInputBuffer(index, 0, count * 2, pts, flags)
        } while (offset < n)
    }

    private fun drain(out: OutputStream, info: MediaCodec.BufferInfo, untilEndOfStream: Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 2_000
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (untilEndOfStream) TIMEOUT_US else 0)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!untilEndOfStream || SystemClock.elapsedRealtime() > deadline) return
                continue
            }
            if (index < 0) continue // format / buffers changed
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                val buf = codec.getOutputBuffer(index)!!
                buf.position(info.offset).limit(info.offset + info.size)
                val frame = ByteArray(info.size).also { buf.get(it) }
                out.write(Adts.header(frame.size))
                out.write(frame)
            }
            codec.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    /** RMS → dBFS → 0..1, with -55 dB as silence and -10 dB as loud speech. */
    private fun level(pcm: ShortArray, n: Int): Float {
        var sum = 0.0
        for (i in 0 until n) sum += pcm[i].toDouble() * pcm[i]
        val rms = sqrt(sum / n) / 32768.0
        val db = 20 * log10(max(rms, 1e-6))
        return ((db + 55) / 45).toFloat().coerceIn(0f, 1f)
    }

    private companion object {
        const val CHUNK = 2048 // samples, ~46 ms
        const val BIT_RATE = 64_000
        const val TIMEOUT_US = 10_000L
    }
}
