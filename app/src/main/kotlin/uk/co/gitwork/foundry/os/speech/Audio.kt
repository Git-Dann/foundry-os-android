package uk.co.gitwork.foundry.os.speech

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

const val SAMPLE_RATE = 16_000

/** 16-bit PCM WAV files read back as mono floats in [-1, 1]. Pure, unit-tested. */
object Wav {
    data class Pcm(val samples: FloatArray, val sampleRate: Int)

    fun read(f: File): Pcm? = runCatching { decode(f.readBytes()) }.getOrNull()

    /** Null for anything that isn't 16-bit PCM. */
    fun decode(bytes: ByteArray): Pcm? {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bytes.size < 44 || String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
        var pos = 12; var channels = 0; var rate = 0; var bits = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4); val size = b.getInt(pos + 4)
            if (size < 0) return null
            if (id == "fmt ") { channels = b.getShort(pos + 10).toInt(); rate = b.getInt(pos + 12); bits = b.getShort(pos + 22).toInt() }
            if (id == "data") {
                if (bits != 16 || channels < 1) return null
                val n = minOf(size, bytes.size - pos - 8) / 2 / channels
                val out = FloatArray(n)
                for (i in 0 until n) {
                    var sum = 0f
                    for (c in 0 until channels) sum += b.getShort(pos + 8 + (i * channels + c) * 2) / 32768f
                    out[i] = sum / channels
                }
                return Pcm(out, rate)
            }
            pos += 8 + size + (size and 1)
        }
        return null
    }
}

/**
 * A recording's audio, one segment file at a time, so an hour-long meeting never sits in memory.
 * [durationsMs] comes from the database: files before the starting point are skipped unread.
 */
class RecordingAudio(private val files: List<File>, private val durationsMs: List<Long>) {
    val totalMs: Long get() = durationsMs.sum()

    /**
     * Blocks from the segment containing [fromMs] onwards, each with its start in ms. A segment
     * that can't be read, or isn't 16 kHz, is reported rather than silently shifting every
     * later timestamp.
     */
    fun blocks(fromMs: Long = 0): Sequence<Pair<Long, FloatArray>> = sequence {
        var at = 0L
        files.forEachIndexed { i, f ->
            val end = at + durationsMs[i]
            if (end > fromMs) {
                val pcm = Wav.read(f) ?: throw SpeechException("Part ${i + 1} of the audio couldn't be read.")
                if (pcm.sampleRate != SAMPLE_RATE) throw SpeechException("Unsupported sample rate (${pcm.sampleRate} Hz).")
                val skip = ((fromMs - at).coerceAtLeast(0) * SAMPLE_RATE / 1000).toInt().coerceAtMost(pcm.samples.size)
                yield((at + skip * 1000L / SAMPLE_RATE) to if (skip == 0) pcm.samples else pcm.samples.copyOfRange(skip, pcm.samples.size))
            }
            at = end
        }
    }
}

class SpeechException(message: String) : Exception(message)
