package uk.co.gitwork.foundry.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun headerSizes(bytes: ByteArray): Pair<Int, Int> {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return b.getInt(4) to b.getInt(40)
    }

    @Test fun `closed segment has correct header sizes`() {
        val f = tmp.newFile("a.wav")
        WavSegmentWriter(f, 16_000, 1, 16).use { w ->
            val pcm = ByteArray(32_000) { (it % 7).toByte() }
            w.write(pcm, pcm.size)
            assertEquals(1000, w.durationMs)
        }
        val (riff, data) = headerSizes(f.readBytes())
        assertEquals(32_000, data)
        assertEquals(36 + 32_000, riff)
        assertEquals(44L + 32_000, f.length())
    }

    @Test fun `crashed segment is repaired and partial frame dropped`() {
        val f = tmp.newFile("crash.wav")
        // Simulate a process kill: header with zero sizes, then 1001 bytes of PCM (half a frame dangling).
        RandomAccessFile(f, "rw").use { it.write(Wav.header(16_000, 1, 16, 0)); it.write(ByteArray(1001) { 1 }) }
        assertEquals(0 to 0, headerSizes(f.readBytes()).let { it.first - 36 to it.second })
        val data = Wav.repair(f, 16_000, 1, 16)
        assertEquals(1000, data)
        assertEquals(44L + 1000, f.length())
        assertEquals(1000, headerSizes(f.readBytes()).second)
    }

    @Test fun `file shorter than header becomes a valid empty wav`() {
        val f = tmp.newFile("tiny.wav").apply { writeBytes(ByteArray(10)) }
        assertEquals(0, Wav.repair(f, 16_000, 1, 16))
        assertEquals(44L, f.length())
    }

    @Test fun `hash changes with content`() {
        val a = tmp.newFile("x.wav").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val b = tmp.newFile("y.wav").apply { writeBytes(byteArrayOf(1, 2, 4)) }
        assertEquals(64, Wav.sha256(a).length)
        assertNotEquals(Wav.sha256(a), Wav.sha256(b))
        assertEquals("039058c6f2c0cb492c533b0a4d14ef77cc0f78abccced5287d84a1a2011cfb81", Wav.sha256(a))
    }
}
