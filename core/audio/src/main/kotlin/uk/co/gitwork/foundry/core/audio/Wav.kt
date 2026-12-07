package uk.co.gitwork.foundry.core.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Minimal canonical WAV (RIFF, PCM) support. Pure JVM so it is unit-tested off-device.
 *
 * Why WAV segments (ADR-0005): a WAV file is valid up to its last whole sample once the
 * header sizes are patched, so a segment interrupted by a crash, kill or power loss can be
 * repaired by rewriting 44 bytes. Compressed containers (MP4/AAC) are unreadable without a
 * finalised index; Ogg/Opus is recoverable but needs a native encoder we have not yet chosen.
 */
object Wav {
    const val HEADER_BYTES = 44

    fun header(sampleRate: Int, channels: Int, bitsPerSample: Int, dataBytes: Long): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = dataBytes.coerceAtMost(0xFFFF_FFFFL - 36).toInt()
        return ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + dataSize); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort())
            putInt(sampleRate); putInt(byteRate); putShort(blockAlign.toShort()); putShort(bitsPerSample.toShort())
            put("data".toByteArray()); putInt(dataSize)
        }.array()
    }

    /**
     * Repairs a WAV whose header sizes are stale (written as zero at open, never patched).
     * Truncates any trailing partial sample frame. Returns the PCM data byte count.
     */
    fun repair(file: File, sampleRate: Int, channels: Int, bitsPerSample: Int): Long {
        RandomAccessFile(file, "rw").use { raf ->
            if (raf.length() < HEADER_BYTES) {
                raf.setLength(0)
                raf.write(header(sampleRate, channels, bitsPerSample, 0))
                return 0
            }
            val frame = (channels * bitsPerSample / 8).toLong()
            val data = ((raf.length() - HEADER_BYTES) / frame) * frame
            raf.setLength(HEADER_BYTES + data)
            raf.seek(0)
            raf.write(header(sampleRate, channels, bitsPerSample, data))
            return data
        }
    }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * Appends PCM to a WAV file. The header is written with zero sizes on open and patched on
 * [close]; [Wav.repair] handles the case where [close] never runs. Data is flushed to the
 * file descriptor on every write and fsync'd periodically, so at most ~[syncEveryBytes] of
 * audio is at risk on sudden power loss.
 */
class WavSegmentWriter(
    val file: File,
    private val sampleRate: Int,
    private val channels: Int,
    private val bitsPerSample: Int,
    private val syncEveryBytes: Long = 64_000,
) : AutoCloseable {
    private val raf = RandomAccessFile(file, "rw").apply {
        setLength(0)
        write(Wav.header(sampleRate, channels, bitsPerSample, 0))
    }
    var dataBytes: Long = 0
        private set
    private var unsynced = 0L
    private var closed = false

    fun write(buffer: ByteArray, length: Int) {
        check(!closed) { "Segment already closed" }
        raf.write(buffer, 0, length)
        dataBytes += length
        unsynced += length
        if (unsynced >= syncEveryBytes) {
            raf.fd.sync()
            unsynced = 0
        }
    }

    val durationMs: Long get() = dataBytes * 1000 / (sampleRate * channels * bitsPerSample / 8)

    override fun close() {
        if (closed) return
        closed = true
        raf.seek(0)
        raf.write(Wav.header(sampleRate, channels, bitsPerSample, dataBytes))
        raf.fd.sync()
        raf.close()
    }
}
