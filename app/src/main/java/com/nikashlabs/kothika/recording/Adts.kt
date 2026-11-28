package com.nikashlabs.kothika.recording

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * AAC in ADTS framing: every frame carries its own header, so a file cut off mid-write
 * (crash, battery) is still readable up to the last whole frame. Finished recordings are
 * remuxed into M4A without re-encoding.
 */
object Adts {
    const val SAMPLE_RATE = 44_100
    const val CHANNELS = 1
    private const val SAMPLES_PER_FRAME = 1024
    private const val FREQ_INDEX = 4 // 44.1 kHz
    private const val AAC_LC = 2

    fun header(frameLength: Int): ByteArray {
        val len = frameLength + 7
        return byteArrayOf(
            0xFF.toByte(),
            0xF1.toByte(), // MPEG-4, no CRC
            (((AAC_LC - 1) shl 6) or (FREQ_INDEX shl 2) or (CHANNELS shr 2)).toByte(),
            (((CHANNELS and 3) shl 6) or (len shr 11)).toByte(),
            ((len and 0x7FF) shr 3).toByte(),
            (((len and 7) shl 5) or 0x1F).toByte(),
            0xFC.toByte(),
        )
    }

    /** Copies AAC frames from an ADTS file into an M4A container. Returns duration in ms. */
    fun remuxToM4a(src: File, dst: File): Long {
        val muxer = MediaMuxer(dst.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var frames = 0L
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, CHANNELS).apply {
                setByteBuffer("csd-0", audioSpecificConfig())
            }
            val track = muxer.addTrack(format)
            muxer.start()
            val info = MediaCodec.BufferInfo()
            val head = ByteArray(9)
            BufferedInputStream(FileInputStream(src)).use { input ->
                while (true) {
                    if (!readFully(input, head, 7)) break
                    if (head[0] != 0xFF.toByte() || (head[1].toInt() and 0xF0) != 0xF0) {
                        throw IOException("Lost ADTS sync at frame $frames")
                    }
                    val hasCrc = (head[1].toInt() and 1) == 0
                    val headerLen = if (hasCrc) 9 else 7
                    if (hasCrc && !readFully(input, head, 2)) break
                    val frameLen = ((head[3].toInt() and 3) shl 11) or
                        ((head[4].toInt() and 0xFF) shl 3) or
                        ((head[5].toInt() and 0xFF) shr 5)
                    val payload = ByteArray(frameLen - headerLen)
                    if (!readFully(input, payload, payload.size)) break // truncated tail
                    info.set(0, payload.size, frames * SAMPLES_PER_FRAME * 1_000_000L / SAMPLE_RATE, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    muxer.writeSampleData(track, ByteBuffer.wrap(payload), info)
                    frames++
                }
            }
            if (frames == 0L) throw IOException("No audio frames")
            muxer.stop()
        } finally {
            muxer.release()
        }
        return frames * SAMPLES_PER_FRAME * 1000L / SAMPLE_RATE
    }

    /**
     * Cuts a partly written last frame (left by a crash or dead battery) off the end, so new
     * frames can be appended cleanly. Returns the duration of the whole frames kept, in ms.
     */
    fun trimToWholeFrames(file: File): Long {
        var frames = 0L
        var good = 0L
        RandomAccessFile(file, "rw").use { raf ->
            val length = raf.length()
            val head = ByteArray(7)
            while (good + 7 <= length) {
                raf.seek(good)
                raf.readFully(head)
                if (head[0] != 0xFF.toByte() || (head[1].toInt() and 0xF0) != 0xF0) break
                val frameLen = ((head[3].toInt() and 3) shl 11) or
                    ((head[4].toInt() and 0xFF) shl 3) or
                    ((head[5].toInt() and 0xFF) shr 5)
                if (frameLen < 7 || good + frameLen > length) break
                good += frameLen
                frames++
            }
            if (good < length) raf.setLength(good)
        }
        return frames * SAMPLES_PER_FRAME * 1000L / SAMPLE_RATE
    }

    private fun audioSpecificConfig(): ByteBuffer {
        val asc = (AAC_LC shl 11) or (FREQ_INDEX shl 7) or (CHANNELS shl 3)
        return ByteBuffer.wrap(byteArrayOf((asc shr 8).toByte(), asc.toByte()))
    }

    private fun readFully(input: BufferedInputStream, buf: ByteArray, len: Int): Boolean {
        var read = 0
        while (read < len) {
            val n = input.read(buf, read, len - read)
            if (n < 0) return false
            read += n
        }
        return true
    }
}
