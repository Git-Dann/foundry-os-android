package uk.co.gitwork.foundry.os.speech

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WavDecodeTest {
    private fun wav(rate: Int, channels: Int, samples: ShortArray, bits: Int = 16): ByteArray {
        val data = samples.size * 2
        return ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + data); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort()); putInt(rate)
            putInt(rate * channels * 2); putShort((channels * 2).toShort()); putShort(bits.toShort())
            put("data".toByteArray()); putInt(data); samples.forEach { putShort(it) }
        }.array()
    }

    @Test fun `stereo 16-bit is mixed to mono floats`() {
        val pcm = Wav.decode(wav(16000, 2, shortArrayOf(16384, 0, -32768, -32768)))!!
        assertEquals(16000, pcm.sampleRate)
        assertEquals(2, pcm.samples.size)
        assertEquals(0.25f, pcm.samples[0], 1e-4f)
        assertEquals(-1f, pcm.samples[1], 1e-4f)
    }

    @Test fun `non-WAV and non-16-bit are refused`() {
        assertNull(Wav.decode(ByteArray(64)))
        assertNull(Wav.decode(wav(16000, 1, shortArrayOf(1, 2), bits = 8)))
    }
}
